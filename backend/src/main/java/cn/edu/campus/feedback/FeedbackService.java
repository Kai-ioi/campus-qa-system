package cn.edu.campus.feedback;

import cn.edu.campus.qa.SessionService;
import cn.edu.campus.security.Accounts;
import cn.edu.campus.security.Accounts.Identity;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static cn.edu.campus.feedback.FeedbackModels.*;
import static org.springframework.http.HttpStatus.*;

/**
 * 反馈核心服务（T25–T29）：提交、本人查询、自动/人工分派、部门处理、会话清理联动。
 * 归属由原答复引用决定；无引用或归属不明进入待分派。所有列表均按会话存活过滤，
 * 会话删除或到期后反馈对各方不再可见（T29）。
 */
@Service
public class FeedbackService {
    private final JdbcTemplate db;
    private final SessionService sessions;
    private final Accounts accounts;
    private final ObjectMapper json;

    FeedbackService(JdbcTemplate db, SessionService sessions, Accounts accounts, ObjectMapper json) {
        this.db = db; this.sessions = sessions; this.accounts = accounts; this.json = json;
    }

    private record Row(String feedbackId, State state, String type, String note, String docCode, int versionNo,
                       long departmentId, int lockRev, String conclusion, String explanation, Long revisionVersionId,
                       String createdAt, long answerId) {}

    // ------------------------------------------------------------------
    // 学生：提交 / 本人查询
    // ------------------------------------------------------------------

    @Transactional
    public Receipt submit(Identity u, String requestId, FeedbackInput input) {
        if (input == null || blank(input.answerId())) throw new ResponseStatusException(BAD_REQUEST, "请选择要反馈的答复");
        if (input.type() == null) throw new ResponseStatusException(BAD_REQUEST, "请选择反馈原因");
        if (input.note() != null && input.note().length() > 500) throw new ResponseStatusException(BAD_REQUEST, "反馈说明最多 500 字");
        SessionService.AnswerRef ref = sessions.answerOf(input.answerId(), u.userId()); // 校验归属，非本人/不可见抛 404
        long answerId = Long.parseLong(ref.id());
        long sessionId = sessionOf(answerId);
        // 同一答复并发提交相同原因时，返回已有的工单。
        db.queryForObject("select id from qa_answer where id=? for update", Long.class, answerId);
        var prior = db.query("select feedback_id from feedback_ticket where owner_id=? and answer_id=? and type=? order by id limit 1",
                (rs, i) -> rs.getString(1), Long.valueOf(u.userId()), answerId, input.type().name());
        if (!prior.isEmpty()) return receipt(prior.getFirst());
        long dept = 0;
        for (var citation : evidence(answerId)) {
            long owner = departmentOf(citation.documentId());
            if (owner == 0 || (dept != 0 && dept != owner)) { dept = 0; break; }
            dept = owner;
        }
        String state = dept > 0 ? "ASSIGNED" : "UNASSIGNED";
        String feedbackId = UUID.randomUUID().toString();
        db.update("""
            insert into feedback_ticket(feedback_id,owner_id,session_id,answer_id,type,note,doc_code,version_no,
              department_id,state,lock_rev) values(?,?,?,?,?,?,?,?,?,?,0)
            """, feedbackId, Long.valueOf(u.userId()), sessionId, answerId, input.type().name(),
            blank(input.note()) ? null : input.note().trim(), blank(ref.code()) ? null : ref.code(), ref.version(),
            dept > 0 ? dept : null, state);
        accounts.audit(u, "FEEDBACK_SUBMIT", "OK", requestId);
        return receipt(feedbackId);
    }

    public List<Receipt> mine(Identity u) {
        List<String> ids = db.query("""
            select t.feedback_id from feedback_ticket t join qa_session s on s.id=t.session_id
            where t.owner_id=? and s.deleted_at is null and s.expires_at > current_timestamp
            order by t.created_at desc, t.id desc
            """, (rs, i) -> rs.getString("feedback_id"), Long.valueOf(u.userId()));
        List<Receipt> out = new ArrayList<>();
        for (String id : ids) out.add(receipt(id));
        return out;
    }

    // ------------------------------------------------------------------
    // 协调：待分派 / 人工分派
    // ------------------------------------------------------------------

    public List<Dispatch> unassigned() {
        return db.query("""
            select t.feedback_id, t.lock_rev, t.type, t.doc_code, t.version_no, t.note
            from feedback_ticket t join qa_session s on s.id=t.session_id
            where t.state='UNASSIGNED' and s.deleted_at is null and s.expires_at > current_timestamp
            order by t.created_at asc, t.id asc
            """, (rs, i) -> new Dispatch(rs.getString("feedback_id"), rs.getInt("lock_rev"),
                Reason.valueOf(rs.getString("type")), hints(rs.getString("doc_code"), rs.getInt("version_no"))));
    }

    @Transactional
    public Assignment assign(Identity u, String feedbackId, Assign a, String requestId) {
        Row t = require(feedbackId);
        if (t.state() != State.UNASSIGNED) throw new ResponseStatusException(CONFLICT);
        if (t.lockRev() != a.lockRev()) throw new ResponseStatusException(CONFLICT);
        long dept = parseDept(a.departmentId());
        int n = db.update("""
            update feedback_ticket set department_id=?, state='ASSIGNED', lock_rev=lock_rev+1, assigned_by=?, assigned_at=?
            where feedback_id=? and state='UNASSIGNED' and lock_rev=?
            """, dept, Long.valueOf(u.userId()), Timestamp.from(Instant.now()), feedbackId, a.lockRev());
        if (n == 0) throw new ResponseStatusException(CONFLICT);
        accounts.audit(u, "FEEDBACK_ASSIGN", "OK", requestId);
        return new Assignment(feedbackId, State.ASSIGNED);
    }

    // ------------------------------------------------------------------
    // 维护：本部门工作台 / 受理 / 处理
    // ------------------------------------------------------------------

    public List<Work> work(Identity u) {
        List<String> ids = db.query("""
            select distinct t.feedback_id from feedback_ticket t
            join qa_session s on s.id=t.session_id
            join sys_data_permission p on p.department_id=t.department_id and p.user_id=? and p.enabled and p.action_code='FEEDBACK'
            join sys_department d on d.id=p.department_id and d.enabled
            where t.state <> 'UNASSIGNED' and s.deleted_at is null and s.expires_at > current_timestamp
            order by t.created_at desc, t.id desc
            """, (rs, i) -> rs.getString("feedback_id"), Long.valueOf(u.userId()));
        List<Work> out = new ArrayList<>();
        for (String id : ids) out.add(workView(id));
        return out;
    }

    @Transactional
    public Work start(Identity u, String feedbackId, Start st, String requestId) {
        Row t = require(feedbackId);
        if (t.departmentId() <= 0 || t.state() == State.UNASSIGNED) throw new ResponseStatusException(FORBIDDEN);
        checkHandle(u, t.departmentId());
        if (t.state() != State.ASSIGNED) throw new ResponseStatusException(CONFLICT);
        if (t.lockRev() != st.lockRev()) throw new ResponseStatusException(CONFLICT);
        int n = db.update("""
            update feedback_ticket set state='WORKING', lock_rev=lock_rev+1, processed_by=?, processed_at=?
            where feedback_id=? and state='ASSIGNED' and lock_rev=?
            """, Long.valueOf(u.userId()), Timestamp.from(Instant.now()), feedbackId, st.lockRev());
        if (n == 0) throw new ResponseStatusException(CONFLICT);
        accounts.audit(u, "FEEDBACK_START", "OK", requestId);
        return workView(feedbackId);
    }

    @Transactional
    public Work resolve(Identity u, String feedbackId, Resolution r, String requestId) {
        Row t = require(feedbackId);
        if (t.departmentId() <= 0 || t.state() == State.UNASSIGNED) throw new ResponseStatusException(FORBIDDEN);
        checkHandle(u, t.departmentId());
        if (t.state() != State.WORKING) throw new ResponseStatusException(CONFLICT);
        if (t.lockRev() != r.lockRev()) throw new ResponseStatusException(CONFLICT);
        if (r.conclusion() == null) throw new ResponseStatusException(BAD_REQUEST, "请选择处理结论");
        if (blank(r.explanation())) throw new ResponseStatusException(BAD_REQUEST, "请填写处理说明");
        if (r.explanation().length() > 500) throw new ResponseStatusException(BAD_REQUEST);
        Long revisionId = blank(r.revisionVersionId()) ? null : parseLongOrBad(r.revisionVersionId());
        if (revisionId != null) {
            var codes = db.query("""
                select d.doc_code from kb_document_version v join kb_document d on v.document_id=d.id
                join sys_data_permission p on p.department_id=d.department_id and p.category_id=d.category_id
                where v.id=? and d.department_id=? and v.status='PUBLISHED' and v.verified
                  and p.user_id=? and p.enabled and p.action_code='READ'
                """, (rs, i) -> rs.getString(1), revisionId, t.departmentId(), Long.valueOf(u.userId()));
            if (codes.isEmpty() || evidence(t.answerId()).stream().noneMatch(c -> codes.contains(c.documentId())))
                throw new ResponseStatusException(BAD_REQUEST, "请关联本部门已发布的原引用资料版本");
        }
        int n = db.update("""
            update feedback_ticket set state='RESOLVED', lock_rev=lock_rev+1, conclusion=?, explanation=?,
              revision_version_id=?, processed_by=?, processed_at=?
            where feedback_id=? and state='WORKING' and lock_rev=?
            """, r.conclusion().name(), r.explanation().trim(), revisionId,
            Long.valueOf(u.userId()), Timestamp.from(Instant.now()), feedbackId, r.lockRev());
        if (n == 0) throw new ResponseStatusException(CONFLICT);
        accounts.audit(u, "FEEDBACK_RESOLVE", "OK", requestId);
        return workView(feedbackId);
    }

    // ------------------------------------------------------------------
    // 视图与解析
    // ------------------------------------------------------------------

    private Receipt receipt(String feedbackId) {
        Row t = require(feedbackId);
        return new Receipt(t.feedbackId(), t.state(), Reason.valueOf(t.type()), t.createdAt(),
                t.conclusion() == null ? null : Result.valueOf(t.conclusion()), t.explanation(),
                t.revisionVersionId() == null ? null : String.valueOf(t.revisionVersionId()));
    }

    private Work workView(String feedbackId) {
        Row t = require(feedbackId);
        return new Work(t.feedbackId(), t.state(), Reason.valueOf(t.type()), t.note(),
                evidence(t.answerId()), t.lockRev(),
                t.conclusion() == null ? null : Result.valueOf(t.conclusion()), t.explanation(),
                t.revisionVersionId() == null ? null : String.valueOf(t.revisionVersionId()), excerpt(t.answerId()));
    }

    private List<Citation> evidence(long answerId) {
        return db.query("select display_snapshot from qa_citation where answer_id=? order by id",
                (rs, i) -> read(rs.getString("display_snapshot"), Citation.class), answerId);
    }

    private String excerpt(long answerId) {
        String body = db.query("select body from qa_answer where id=?",
                rs -> rs.next() ? rs.getString("body") : null, answerId);
        if (blank(body)) return "";
        return body.length() > 200 ? body.substring(0, 200) + "…" : body;
    }

    private Row require(String feedbackId) {
        List<Row> rows = db.query("""
            select t.feedback_id, t.state, t.type, t.note, t.doc_code, t.version_no, t.department_id, t.lock_rev,
                   t.conclusion, t.explanation, t.revision_version_id, t.created_at, t.answer_id
            from feedback_ticket t join qa_session s on s.id=t.session_id
            where t.feedback_id=? and s.deleted_at is null and s.expires_at > current_timestamp
            """, (rs, i) -> new Row(rs.getString("feedback_id"), State.valueOf(rs.getString("state")), rs.getString("type"),
                rs.getString("note"), rs.getString("doc_code"), rs.getInt("version_no"),
                rs.getObject("department_id") == null ? 0 : rs.getLong("department_id"), rs.getInt("lock_rev"),
                rs.getString("conclusion"), rs.getString("explanation"),
                rs.getObject("revision_version_id") == null ? null : rs.getLong("revision_version_id"),
                rs.getTimestamp("created_at").toInstant().toString(), rs.getLong("answer_id")), feedbackId);
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        return rows.get(0);
    }

    private long sessionOf(long answerId) {
        List<Long> rows = db.query("select q.session_id from qa_answer a join qa_question q on q.id=a.question_id where a.id=?",
                (rs, i) -> rs.getLong("session_id"), answerId);
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        return rows.get(0);
    }

    private long departmentOf(String code) {
        if (blank(code)) return 0;
        List<Long> rows = db.query("select department_id from kb_document where doc_code=?",
                (rs, i) -> rs.getLong("department_id"), code);
        return rows.isEmpty() ? 0 : rows.get(0);
    }

    private void checkHandle(Identity u, long deptId) {
        Integer n = db.queryForObject("""
            select count(*) from sys_data_permission p join sys_department d on d.id=p.department_id
            where p.user_id=? and p.department_id=? and p.action_code='FEEDBACK' and p.enabled and d.enabled
            """, Integer.class, Long.valueOf(u.userId()), deptId);
        if (n == null || n == 0) throw new ResponseStatusException(FORBIDDEN);
    }

    private long parseDept(String departmentId) {
        long dept = parseLongOrBad(departmentId);
        Integer n = db.queryForObject("select count(*) from sys_department where id=? and enabled",
                Integer.class, dept);
        if (n == null || n == 0) throw new ResponseStatusException(BAD_REQUEST, "处理部门不存在");
        return dept;
    }

    private List<String> hints(String docCode, int versionNo) {
        if (blank(docCode)) return List.of("无引用");
        return List.of(docCode + " · v" + versionNo);
    }

    private Long parseLongOrBad(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException | NullPointerException e) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private <T> T read(String s, Class<T> type) {
        try {
            return json.readValue(s, type);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
