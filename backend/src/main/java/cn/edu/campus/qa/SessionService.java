package cn.edu.campus.qa;

import cn.edu.campus.security.Accounts.Identity;
import cn.edu.campus.qa.CandidateSearch.Fact;
import cn.edu.campus.qa.DecisionService.Reply;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Supplier;

import static org.springframework.http.HttpStatus.*;

/**
 * 统一会话与问答持久化（T13）。登记问题、调用问答引擎、保存答复与引用、
 * 幂等重放、到期与删除。问答引擎（Intent/DecisionService/CandidateSearch/AnswerComposer）
 * 只返回结果，不再自持会话状态。
 */
@Service
public class SessionService {
    private static final int SESSION_DAYS = 30;
    private static final int GUARD_HOURS = 24;

    private final JdbcTemplate db;
    private final DecisionService engine;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final RecommendationService recommendationService;

    public SessionService(JdbcTemplate db, DecisionService engine, ObjectMapper json, TransactionTemplate tx,
                          RecommendationService recommendationService) {
        this.db = db; this.engine = engine; this.json = json; this.tx = tx;
        this.recommendationService = recommendationService;
    }

    // ---- 对外 DTO（对齐 docs/design/openapi.json） ----
    public record Citation(String documentId, String versionId, String title, String publisher,
                           String scope, String locator, String url, boolean demo) {
        static Citation of(Fact f) {
            return new Citation(f.code(), "v" + f.version(), f.title(), f.publisher(), f.scope(), f.locator(),
                    f.url(), f.demo());
        }
    }

    public record Answer(String sessionId, String questionId, String answerId, String kind, String message,
                         List<Citation> citations, List<String> requiredConditions, String officialUrl,
                         boolean retryable) {}

    public record Session(String sessionId, String createdAt, String expiresAt, String title) {}

    public record HistoryTurn(String text, List<Answer> answers, List<String> supplements) {}

    public record History(Session session, List<HistoryTurn> turns) {}

    public record Suggestion(String recommendationId, String question) {}

    /** 反馈模块所需的答复定位信息（不含正文）。 */
    public record AnswerRef(String id, String owner, String code, int version) {}

    private record Question(long id, long sessionId, long userId, String kind) {}

    /** 阶段一登记、阶段二调用引擎时携带的上下文。 */
    private record Pending(long userId, long questionId, long sessionId, Intent prior, String operation,
                           String requestId, String digest) {}

    // ================= 问答接口 =================

    public Answer ask(Identity u, String requestId, String text, String sessionId, String recommendationId) {
        requireText(text);
        long userId = parseId(u.userId());
        String operation = "ask";
        // 推荐入口与自由输入走相同校验：仅已复核启用的推荐纳入幂等来源，其余（含待复核/停用/失效）按普通问题处理。
        String source = recommendationService.isVerified(recommendationId) ? recommendationId : "";
        String digest = digest(text, Objects.toString(sessionId, ""), source);

        Object first = firstStage(userId, operation, requestId, digest, () -> {
            long sid = resolveSession(userId, sessionId);
            Intent prior = restorePrior(sid);
            long qid = insert("insert into qa_question(session_id,text,state,request_id) values(?,?,?,?)",
                    sid, text, "OPEN", requestId);
            return new Pending(userId, qid, sid, prior, operation, requestId, digest);
        });

        if (first instanceof Answer a) return a;
        Pending p = (Pending) first;

        Intent intent = Intent.parse(text, p.prior());
        Reply reply = engine.decide(intent);

        return tx.execute(status -> {
            requireAlive(p.sessionId());
            writeQuestionIntent(p.questionId(), intent);
            long answerId = insertAnswer(p.questionId(), 1, p.requestId(), null, reply);
            db.update("update qa_session set last_active_at=current_timestamp where id=?", p.sessionId());
            guardDone(p, answerId);
            return loadAnswer(answerId);
        });
    }

    public Answer supplement(Identity u, String requestId, long targetId, String text) {
        requireText(text);
        long userId = parseId(u.userId());
        String operation = "supplements:" + targetId;
        String digest = digest(text);

        Object first = firstStage(userId, operation, requestId, digest, () -> {
            Question q = loadQuestionForAction(userId, targetId, "CLARIFY");
            Intent prior = restorePrior(q.sessionId());
            return new Pending(userId, q.id(), q.sessionId(), prior, operation, requestId, digest);
        });

        if (first instanceof Answer a) return a;
        Pending p = (Pending) first;

        Intent intent = Intent.parse(text, p.prior());
        Reply reply = engine.decide(intent);
        boolean same = p.prior() != null && p.prior().topic().equals(intent.topic());

        return tx.execute(status -> {
            requireAlive(p.sessionId());
            long qid = p.questionId();
            if (same) {
                writeQuestionIntent(qid, intent);
            } else {
                qid = insert("insert into qa_question(session_id,text,state,request_id) values(?,?,?,?)",
                        p.sessionId(), text, "OPEN", requestId);
                writeQuestionIntent(qid, intent);
            }
            long answerId = insertAnswer(qid, nextTurnNo(qid), p.requestId(), text, reply);
            db.update("update qa_session set last_active_at=current_timestamp where id=?", p.sessionId());
            guardDone(p, answerId);
            return loadAnswer(answerId);
        });
    }

    public Answer cancel(Identity u, String requestId, long targetId) {
        long userId = parseId(u.userId());
        String operation = "cancel:" + targetId;
        String digest = digest("cancel");

        Object first = firstStage(userId, operation, requestId, digest, () -> {
            Question q = loadQuestionForAction(userId, targetId, "CLARIFY");
            return new Pending(userId, q.id(), q.sessionId(), null, operation, requestId, digest);
        });
        if (first instanceof Answer a) return a;
        Pending p = (Pending) first;

        Reply reply = Reply.simple("ENDED", "本次追问已结束。");
        return tx.execute(status -> {
            requireAlive(p.sessionId());
            long answerId = insertAnswer(p.questionId(), nextTurnNo(p.questionId()), p.requestId(), null, reply);
            db.update("update qa_session set last_active_at=current_timestamp where id=?", p.sessionId());
            guardDone(p, answerId);
            return loadAnswer(answerId);
        });
    }

    public Answer retry(Identity u, String requestId, long targetId) {
        long userId = parseId(u.userId());
        String operation = "retry:" + targetId;
        String digest = digest("retry");

        Object first = firstStage(userId, operation, requestId, digest, () -> {
            Question q = loadQuestionForAction(userId, targetId, "FAILED");
            Intent prior = restorePrior(q.sessionId());
            return new Pending(userId, q.id(), q.sessionId(), prior, operation, requestId, digest);
        });
        if (first instanceof Answer a) return a;
        Pending p = (Pending) first;

        Reply reply = engine.decide(p.prior());
        return tx.execute(status -> {
            requireAlive(p.sessionId());
            long answerId = insertAnswer(p.questionId(), nextTurnNo(p.questionId()), p.requestId(), null, reply);
            db.update("update qa_session set last_active_at=current_timestamp where id=?", p.sessionId());
            guardDone(p, answerId);
            return loadAnswer(answerId);
        });
    }

    // ================= 历史会话 =================

    public List<Session> sessions(Identity u) {
        long userId = parseId(u.userId());
        return db.query("""
                select s.id, s.created_at, s.expires_at,
                       (select q.text from qa_question q where q.session_id=s.id order by q.id asc limit 1) as title
                from qa_session s
                where s.user_id=? and s.deleted_at is null and s.expires_at > current_timestamp
                order by s.last_active_at desc, s.id desc
                """, (rs, i) -> toSession(rs), userId);
    }

    public History history(Identity u, long sessionId) {
        long userId = parseId(u.userId());
        return tx.execute(status -> {
            Session session = loadVisibleSession(userId, sessionId);
            if (session == null) throw new ResponseStatusException(NOT_FOUND);
            List<HistoryTurn> turns = new ArrayList<>();
            List<Long> questionIds = db.query("select id from qa_question where session_id=? order by id asc",
                    (rs, i) -> rs.getLong("id"), sessionId);
            for (long qid : questionIds) {
                String text = db.query("select text from qa_question where id=?",
                        rs -> rs.next() ? rs.getString("text") : "", qid);
                List<Long> answerIds = db.query("select id from qa_answer where question_id=? order by id asc",
                        (rs, i) -> rs.getLong("id"), qid);
                List<Answer> answers = answerIds.stream().map(this::loadAnswer).toList();
                List<String> supplements = db.query("""
                        select input_supplement from qa_answer
                        where question_id=? and input_supplement is not null order by id asc
                        """, (rs, i) -> rs.getString("input_supplement"), qid);
                turns.add(new HistoryTurn(text, answers, supplements));
            }
            return new History(session, turns);
        });
    }

    public void delete(Identity u, long sessionId) {
        long userId = parseId(u.userId());
        tx.executeWithoutResult(status -> {
            if (loadVisibleSession(userId, sessionId) == null) throw new ResponseStatusException(NOT_FOUND);
            db.update("update qa_session set deleted_at=current_timestamp where id=? and user_id=? and deleted_at is null",
                    sessionId, userId);
        });
    }

    // ================= 推荐问题 =================

    public List<Suggestion> recommendations() {
        return recommendationService.verified();
    }

    // ================= 到期清理（T15） =================

    /** 后台定时清理：删除到期会话，以及软删超过备份保留期（15 天）的会话。失败不中断服务，下次重试。 */
    @Scheduled(fixedDelay = 3_600_000)
    public void cleanupExpired() {
        try {
            tx.executeWithoutResult(status -> {
                Timestamp cutoff = Timestamp.from(Instant.now().minus(15, ChronoUnit.DAYS));
                List<Long> ids = db.query("""
                        select id from qa_session
                        where expires_at <= current_timestamp or (deleted_at is not null and deleted_at < ?)
                        """, (rs, i) -> rs.getLong("id"), cutoff);
                for (long sid : ids) cleanupSession(sid);
                db.update("delete from sys_request_guard where expires_at < current_timestamp");
            });
        } catch (RuntimeException ignored) {
            // 后台任务失败时保持安静，等待下一轮重试。
        }
    }

    private void cleanupSession(long sessionId) {
        db.update("delete from feedback_ticket where session_id=?", sessionId);
        db.update("delete from qa_citation where answer_id in"
                + " (select a.id from qa_answer a join qa_question q on q.id=a.question_id where q.session_id=?)",
                sessionId);
        db.update("delete from qa_answer where question_id in (select id from qa_question where session_id=?)",
                sessionId);
        db.update("delete from qa_condition where question_id in (select id from qa_question where session_id=?)",
                sessionId);
        db.update("delete from qa_question where session_id=?", sessionId);
        db.update("delete from qa_session where id=?", sessionId);
    }

    // ================= 反馈模块依赖 =================

    public boolean answerExists(String answerId) {
        long id = parseId(answerId);
        Integer count = db.queryForObject("""
                select count(*) from qa_answer a join qa_question q on q.id=a.question_id
                join qa_session s on s.id=q.session_id
                where a.id=? and s.deleted_at is null and s.expires_at > current_timestamp
                """, Integer.class, id);
        return count != null && count > 0;
    }

    public AnswerRef answerOf(String answerId, String userId) {
        long id = parseId(answerId);
        List<Map<String, Object>> rows = db.query("""
                select a.id, s.user_id, c.display_snapshot
                from qa_answer a join qa_question q on q.id=a.question_id
                join qa_session s on s.id=q.session_id
                left join qa_citation c on c.answer_id=a.id
                where a.id=? and s.deleted_at is null and s.expires_at > current_timestamp
                order by c.id asc limit 1
                """, (rs, i) -> {
            Map<String, Object> m = new HashMap<>();
            m.put("id", rs.getLong("id"));
            m.put("user_id", rs.getLong("user_id"));
            m.put("snapshot", rs.getString("display_snapshot"));
            return m;
        }, id);
        if (rows.isEmpty() || !String.valueOf(rows.get(0).get("user_id")).equals(userId))
            throw new ResponseStatusException(NOT_FOUND);
        String code = "";
        int version = 0;
        String snapshot = (String) rows.get(0).get("snapshot");
        if (snapshot != null) {
            Citation c = read(snapshot, Citation.class);
            code = c.documentId();
            try {
                version = Integer.parseInt(c.versionId().substring(1));
            } catch (RuntimeException ignored) {
                version = 0;
            }
        }
        return new AnswerRef(String.valueOf(rows.get(0).get("id")), userId, code, version);
    }

    // ================= 内部实现 =================

    private void requireText(String text) {
        String t = Objects.toString(text, "").strip();
        if (t.isBlank() || t.length() > 400) throw new ResponseStatusException(BAD_REQUEST);
    }

    /**
     * 阶段一：幂等检查 + 登记。同一 (user, operation, requestId) 并发时，
     * 主键冲突（DuplicateKeyException）说明另一请求已登记，改读已有结果，
     * 由 guardReplay 决定重放（DONE）或 409（IN_FLIGHT / 不同载荷）。
     */
    private Object firstStage(long userId, String operation, String requestId, String digest,
                              Supplier<Object> register) {
        try {
            return tx.execute(status -> {
                Answer replay = guardReplay(userId, operation, requestId, digest);
                if (replay != null) return replay;
                Object result = register.get();
                insertGuard(userId, operation, requestId, digest);
                return result;
            });
        } catch (DuplicateKeyException e) {
            return tx.execute(status -> guardReplay(userId, operation, requestId, digest));
        }
    }

    private long parseId(String id) {
        try {
            return Long.parseLong(id);
        } catch (NumberFormatException | NullPointerException e) {
            throw new ResponseStatusException(NOT_FOUND);
        }
    }

    private String digest(String... parts) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (String p : parts) md.update(p.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void insertGuard(long userId, String operation, String requestId, String digest) {
        db.update("insert into sys_request_guard(user_id,operation,request_id,payload_digest,state,expires_at)"
                + " values(?,?,?,?,?,?)", userId, operation, requestId, digest, "IN_FLIGHT",
                Timestamp.from(Instant.now().plus(GUARD_HOURS, ChronoUnit.HOURS)));
    }

    private Answer guardReplay(long userId, String operation, String requestId, String digest) {
        List<Map<String, Object>> rows = db.query("""
                select payload_digest, state, resource_id from sys_request_guard
                where user_id=? and operation=? and request_id=?
                """, (rs, i) -> {
            Map<String, Object> m = new HashMap<>();
            m.put("digest", rs.getString("payload_digest"));
            m.put("state", rs.getString("state"));
            m.put("resource_id", rs.getObject("resource_id"));
            return m;
        }, userId, operation, requestId);
        if (rows.isEmpty()) return null;
        if (!rows.get(0).get("digest").equals(digest)) throw new ResponseStatusException(CONFLICT);
        if ("DONE".equals(rows.get(0).get("state")) && rows.get(0).get("resource_id") != null) {
            long answerId = ((Number) rows.get(0).get("resource_id")).longValue();
            // Retrying a request must respect deletion and expiry just like opening history.
            if (!answerExists(String.valueOf(answerId))) throw new ResponseStatusException(NOT_FOUND);
            return loadAnswer(answerId);
        }
        throw new ResponseStatusException(CONFLICT);
    }

    private void guardDone(Pending p, long answerId) {
        int n = db.update("""
                update sys_request_guard set state='DONE', resource_id=?
                where user_id=? and operation=? and request_id=? and state='IN_FLIGHT'
                """, answerId, p.userId(), p.operation(), p.requestId());
        if (n == 0) throw new ResponseStatusException(CONFLICT);
    }

    private void requireAlive(long sessionId) {
        Integer found = db.query("select 1 from qa_session where id=? and deleted_at is null"
                        + " and expires_at > current_timestamp",
                rs -> rs.next() ? 1 : null, sessionId);
        if (found == null) throw new ResponseStatusException(CONFLICT);
    }

    private long resolveSession(long userId, String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return insert("insert into qa_session(user_id,created_at,expires_at,last_active_at)"
                    + " values(?,current_timestamp,?,current_timestamp)", userId,
                    Timestamp.from(Instant.now().plus(SESSION_DAYS, ChronoUnit.DAYS)));
        }
        long sid = parseId(sessionId);
        Integer found = db.query("select 1 from qa_session where id=? and user_id=? and deleted_at is null"
                        + " and expires_at > current_timestamp",
                rs -> rs.next() ? 1 : null, sid, userId);
        if (found == null) throw new ResponseStatusException(NOT_FOUND);
        return sid;
    }

    private void writeQuestionIntent(long questionId, Intent intent) {
        if (intent == null) return;
        db.update("update qa_question set topic=? where id=?", Objects.toString(intent.topic(), ""), questionId);
        db.update("delete from qa_condition where question_id=?", questionId);
        for (var e : intent.slots().entrySet())
            db.update("insert into qa_condition(question_id,field_name,field_value,confidence_state,confirmed_by)"
                    + " values(?,?,?,?,?)", questionId, e.getKey(), e.getValue(), "CONFIRMED", null);
    }

    private long insertAnswer(long questionId, int turnNo, String requestId, String supplement, Reply reply) {
        long answerId = insert("insert into qa_answer(question_id,turn_no,request_id,input_supplement,kind,"
                        + "required_conditions,official_url,retryable,body) values(?,?,?,?,?,?,?,?,?)",
                questionId, turnNo, requestId, supplement, reply.kind(), write(reply.missing()), null,
                reply.kind().equals("FAILED"), reply.message());
        for (Fact f : reply.facts())
            db.update("insert into qa_citation(answer_id,version_id,locator,display_snapshot) values(?,?,?,?)",
                    answerId, f.code() + "@v" + f.version(), f.locator(), write(Citation.of(f)));
        db.update("update qa_question set state=? where id=?", reply.kind(), questionId);
        return answerId;
    }

    private int nextTurnNo(long questionId) {
        Integer n = db.query("select max(turn_no) from qa_answer where question_id=?",
                rs -> rs.next() ? rs.getInt(1) : 0, questionId);
        return (n == null ? 0 : n) + 1;
    }

    private Question loadQuestionForAction(long userId, long targetId, String requiredKind) {
        List<Question> rows = db.query("""
                select q.id, q.session_id, s.user_id, a.kind
                from qa_question q join qa_session s on s.id=q.session_id
                left join qa_answer a on a.id=(select max(a2.id) from qa_answer a2 where a2.question_id=q.id)
                where q.id=? and s.deleted_at is null and s.expires_at > current_timestamp
                """, (rs, i) -> new Question(rs.getLong("id"), rs.getLong("session_id"),
                rs.getLong("user_id"), rs.getString("kind")), targetId);
        if (rows.isEmpty() || rows.get(0).userId() != userId)
            throw new ResponseStatusException(NOT_FOUND);
        Question q = rows.get(0);
        Long latest = db.query("select max(id) from qa_question where session_id=?",
                rs -> rs.next() ? rs.getLong(1) : null, q.sessionId());
        if (latest == null || latest.longValue() != q.id() || !requiredKind.equals(q.kind()))
            throw new ResponseStatusException(CONFLICT);
        return q;
    }

    private Intent restorePrior(long sessionId) {
        List<Long> questions = db.query("select id from qa_question where session_id=? order by id desc limit 1",
                (rs, i) -> rs.getLong("id"), sessionId);
        if (questions.isEmpty()) return null;
        long qid = questions.get(0);
        List<String> answers = db.query("select kind from qa_answer where question_id=? order by id desc limit 1",
                (rs, i) -> rs.getString("kind"), qid);
        if (!answers.isEmpty() && "ENDED".equals(answers.get(0))) return null;
        String topic = db.query("select topic from qa_question where id=?",
                rs -> rs.next() ? rs.getString("topic") : "", qid);
        Map<String, String> slots = new HashMap<>();
        db.query("select field_name, field_value from qa_condition where question_id=?",
                (rs, i) -> slots.put(rs.getString("field_name"), rs.getString("field_value")), qid);
        return new Intent(Objects.toString(topic, ""), slots, false);
    }

    private Answer loadAnswer(long answerId) {
        List<Map<String, Object>> rows = db.query("""
                select a.id, a.question_id, q.session_id, a.kind, a.body, a.required_conditions, a.official_url, a.retryable
                from qa_answer a join qa_question q on q.id=a.question_id
                join qa_session s on s.id=q.session_id
                where a.id=? and s.deleted_at is null and s.expires_at > current_timestamp
                """, (rs, i) -> {
            Map<String, Object> m = new HashMap<>();
            m.put("answerId", rs.getLong("id"));
            m.put("questionId", rs.getLong("question_id"));
            m.put("sessionId", rs.getLong("session_id"));
            m.put("kind", rs.getString("kind"));
            m.put("body", rs.getString("body"));
            m.put("required", rs.getString("required_conditions"));
            m.put("official", rs.getString("official_url"));
            m.put("retryable", rs.getBoolean("retryable"));
            return m;
        }, answerId);
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        Map<String, Object> r = rows.get(0);
        List<Citation> citations = db.query("select display_snapshot from qa_citation where answer_id=? order by id",
                (rs, i) -> read(rs.getString("display_snapshot"), Citation.class), answerId);
        List<String> required = r.get("required") == null ? List.of()
                : read((String) r.get("required"), new TypeReference<List<String>>() {});
        return new Answer(String.valueOf(r.get("sessionId")), String.valueOf(r.get("questionId")),
                String.valueOf(r.get("answerId")), (String) r.get("kind"), (String) r.get("body"),
                citations, required, (String) r.get("official"), (boolean) r.get("retryable"));
    }

    private Session loadVisibleSession(long userId, long sessionId) {
        List<Session> rows = db.query("""
                select s.id, s.created_at, s.expires_at,
                       (select q.text from qa_question q where q.session_id=s.id order by q.id asc limit 1) as title
                from qa_session s
                where s.id=? and s.user_id=? and s.deleted_at is null and s.expires_at > current_timestamp
                """, (rs, i) -> toSession(rs), sessionId, userId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private Session toSession(ResultSet rs) throws java.sql.SQLException {
        return new Session(String.valueOf(rs.getLong("id")),
                rs.getTimestamp("created_at").toInstant().toString(),
                rs.getTimestamp("expires_at").toInstant().toString(),
                rs.getString("title"));
    }

    private long insert(String sql, Object... args) {
        KeyHolder holder = new GeneratedKeyHolder();
        db.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            return ps;
        }, holder);
        Map<String, Object> keys = holder.getKeys();
        if (keys != null) {
            for (var e : keys.entrySet())
                if ("id".equalsIgnoreCase(e.getKey()) && e.getValue() instanceof Number n) return n.longValue();
        }
        throw new IllegalStateException("no generated key returned for: " + sql);
    }

    private String write(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private <T> T read(String s, Class<T> type) {
        try {
            return json.readValue(s, type);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private <T> T read(String s, TypeReference<T> type) {
        try {
            return json.readValue(s, type);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
