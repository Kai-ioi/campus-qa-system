package cn.edu.campus.knowledge;

import cn.edu.campus.qa.CandidateSearch;
import cn.edu.campus.security.Accounts;
import cn.edu.campus.security.Accounts.Identity;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.edu.campus.knowledge.DocumentModels.*;
import static org.springframework.http.HttpStatus.*;

/**
 * 资料管理核心服务：按部门与类别授权，维护资料、版本、适用范围、替代关系与维护日志，
 * 并向问答引擎暴露已发布、已核对且未被替代的可用条目（T23 访问接口）。
 */
@Service
public class KnowledgeService {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final Accounts accounts;

    KnowledgeService(JdbcTemplate db, ObjectMapper json, Accounts accounts) {
        this.db = db;
        this.json = json;
        this.accounts = accounts;
    }

    // ------------------------------------------------------------------
    // 授权
    // ------------------------------------------------------------------

    /** 当前用户对指定动作有权维护的资料编号（供反馈等模块使用）。 */
    public List<String> allowed(String uid, String action) {
        return db.queryForList("""
            select distinct d.doc_code from kb_document d
            join sys_data_permission p on d.department_id=p.department_id and d.category_id=p.category_id
            join sys_department s on p.department_id=s.id
            where p.user_id=? and p.enabled and s.enabled and p.action_code=?
            """, String.class, Long.valueOf(uid), action);
    }

    private boolean can(Identity u, String action, long deptId, long catId) {
        Integer n = db.queryForObject("""
            select count(*) from sys_data_permission p join sys_department s on p.department_id=s.id
            where p.user_id=? and p.department_id=? and p.category_id=? and p.action_code=? and p.enabled and s.enabled
            """, Integer.class, Long.valueOf(u.userId()), deptId, catId, action);
        return n != null && n > 0;
    }

    private void checkRead(Identity u, long deptId, long catId) {
        if (!can(u, "READ", deptId, catId)) throw new ResponseStatusException(FORBIDDEN);
    }

    private void checkMaintain(Identity u, String action, long deptId, long catId) {
        if (!can(u, action, deptId, catId)) throw new ResponseStatusException(FORBIDDEN);
    }

    // ------------------------------------------------------------------
    // 查询
    // ------------------------------------------------------------------

    public List<Version> listDocuments(Identity u) {
        var ids = db.queryForList("""
            select v.id from kb_document_version v
            join kb_document d on v.document_id=d.id
            join sys_data_permission p on d.department_id=p.department_id and d.category_id=p.category_id
            join sys_department s on p.department_id=s.id
            where p.user_id=? and p.enabled and s.enabled and p.action_code='READ'
              and v.version_no=(select max(v2.version_no) from kb_document_version v2 where v2.document_id=d.id)
            order by d.doc_code
            """, Long.class, Long.valueOf(u.userId()));
        var result = new ArrayList<Version>();
        for (long id : ids) result.add(getVersion(u, String.valueOf(id)));
        return result;
    }

    public Version getVersion(Identity u, String versionId) {
        var v = requireVersion(parseId(versionId));
        checkRead(u, v.docDeptId(), v.docCatId());
        return toView(v);
    }

    public List<Version> listVersions(Identity u, String docCode) {
        var doc = requireDoc(docCode);
        checkRead(u, doc.deptId(), doc.catId());
        var ids = db.queryForList("select id from kb_document_version where document_id=? order by version_no desc",
                Long.class, doc.id());
        var result = new ArrayList<Version>();
        for (long id : ids) result.add(getVersion(u, String.valueOf(id)));
        return result;
    }

    public List<LogEntry> logs(Identity u, String docCode) {
        var doc = requireDoc(docCode);
        checkRead(u, doc.deptId(), doc.catId());
        return db.query("""
            select l.action, l.change_note, l.created_at, su.login_name
            from kb_operation_log l
            join kb_document_version v on l.version_id=v.id
            left join sys_user su on l.actor_id=su.id
            where v.document_id=?
            order by l.created_at desc, l.id desc
            """, (rs, i) -> new LogEntry(rs.getString("login_name"), rs.getString("action"),
                ts(rs.getTimestamp("created_at")), rs.getString("change_note")), doc.id());
    }

    // ------------------------------------------------------------------
    // 维护
    // ------------------------------------------------------------------

    @Transactional
    public Version createDocument(Identity u, Draft draft, String requestId) {
        validateDraft(draft, null);
        long deptId = parseId(draft.departmentId());
        long catId = parseId(draft.categoryId());
        checkMaintain(u, "PUBLISH", deptId, catId);

        String code = nextDocCode();
        long docId = insertDoc(code, deptId, catId);
        long versionId = insertVersion(docId, 1, draft.title(), nullIfBlank(draft.summary()),
                "[]", draft.demo() ? "DEMO" : "OFFICIAL", draft.publisher(), nullIfBlank(draft.sourceUrl()),
                nullIfBlank(draft.attachmentKey()), toDate(draft.officialDate()), toDate(draft.checkedAt()),
                false, draft.demo(), "DRAFT", null, null);
        writeScopesAndFacts(versionId, draft.facts(), draft.scopes());
        log(versionId, Long.valueOf(u.userId()), "CREATE", "创建资料及首个草稿");
        audit(u, "DOCUMENT_CREATE", "OK", requestId);
        return getVersion(u, String.valueOf(versionId));
    }

    @Transactional
    public Version updateDraft(Identity u, String versionId, Edit edit, String requestId) {
        long vid = parseId(versionId);
        var v = requireVersion(vid);
        checkMaintain(u, "PUBLISH", v.docDeptId(), v.docCatId());
        if (!"DRAFT".equals(v.status())) throw conflict();
        if (v.lockRev() != edit.lockRev()) throw conflict();
        var d = edit.draft();
        validateDraft(d, v);
        int changed = db.update("""
            update kb_document_version set title=?, summary=?, publisher=?, source_uri=?, attachment_key=?,
              official_date=?, checked_at=?, is_demo=?, lock_rev=lock_rev+1 where id=? and lock_rev=?
            """, d.title(), nullIfBlank(d.summary()), d.publisher(), nullIfBlank(d.sourceUrl()),
                nullIfBlank(d.attachmentKey()), toDate(d.officialDate()), toDate(d.checkedAt()),
                d.demo(), vid, edit.lockRev());
        if (changed != 1) throw conflict();
        db.update("delete from kb_document_scope where version_id=?", vid);
        writeScopesAndFacts(vid, d.facts(), d.scopes());
        log(vid, Long.valueOf(u.userId()), "EDIT", "修改草稿");
        audit(u, "DOCUMENT_EDIT", "OK", requestId);
        return getVersion(u, versionId);
    }

    @Transactional
    public Version markPending(Identity u, String versionId, Check check, String requestId) {
        long vid = parseId(versionId);
        var v = requireVersion(vid);
        checkMaintain(u, "PUBLISH", v.docDeptId(), v.docCatId());
        if (!"PUBLISHED".equals(v.status())) throw conflict();
        if (v.lockRev() != check.lockRev()) throw conflict();
        if (blank(check.reason())) throw new ResponseStatusException(BAD_REQUEST);
        db.update("update kb_document_version set status='PENDING', verified=false, lock_rev=lock_rev+1 where id=? and lock_rev=?",
                vid, check.lockRev());
        log(vid, Long.valueOf(u.userId()), "PENDING", check.reason());
        audit(u, "DOCUMENT_PENDING", "OK", requestId);
        return getVersion(u, versionId);
    }

    @Transactional
    public Version publish(Identity u, String versionId, Publish p, String requestId) {
        long vid = parseId(versionId);
        var v = requireVersion(vid);
        checkMaintain(u, "PUBLISH", v.docDeptId(), v.docCatId());
        if (!("DRAFT".equals(v.status()) || "PENDING".equals(v.status()))) throw conflict();
        if (v.lockRev() != p.lockRev()) throw conflict();
        if (!p.verified()) throw new ResponseStatusException(BAD_REQUEST);
        if (blank(v.title()) || blank(v.publisher())) throw new ResponseStatusException(BAD_REQUEST);
        if (blank(v.sourceUri()) && blank(v.attachmentKey())) throw new ResponseStatusException(BAD_REQUEST);

        var facts = parseFacts(v.factsJson());
        if (facts.isEmpty()) throw new ResponseStatusException(BAD_REQUEST);
        var scopes = loadScopes(vid);
        for (var fact : facts) {
            if (blank(fact.text()) || blank(fact.locator()))
                throw new ResponseStatusException(BAD_REQUEST, "请为每个关键条目填写文本和原文位置");
            var scope = scopes.stream().filter(s -> s.id() == fact.scopeId()).findFirst()
                    .orElseThrow(() -> new ResponseStatusException(BAD_REQUEST, "请为每个关键条目选择适用范围"));
            if (conditionsFor(fact, scope) == null)
                throw new ResponseStatusException(BAD_REQUEST, "适用范围与条目原有条件不一致，请核对");
        }

        // 记录范围替代关系（首次发布 replacements 为空数组）。
        var replacements = p.replacements() == null ? List.<Replacement>of() : p.replacements();
        for (var r : replacements) {
            long oldId = parseId(r.oldScopeId());
            long newId = parseId(r.newScopeId());
            if (!ownsScope(vid, newId)) throw new ResponseStatusException(BAD_REQUEST);
            Long oldDocId = docIdOfScope(oldId);
            if (oldDocId == null || oldDocId != v.docId() || ownsScope(vid, oldId)) throw new ResponseStatusException(BAD_REQUEST);
            Integer existing = db.queryForObject(
                    "select count(*) from kb_scope_override where old_scope_id=? and new_scope_id=?",
                    Integer.class, oldId, newId);
            if (existing == null || existing == 0)
                db.update("insert into kb_scope_override(old_scope_id,new_scope_id) values(?,?)", oldId, newId);
        }

        int changed = db.update("""
            update kb_document_version set status='PUBLISHED', published_at=?, verified=true,
              publisher_id=?, disable_reason=null, lock_rev=lock_rev+1 where id=? and lock_rev=?
            """, Timestamp.from(Instant.now()), Long.valueOf(u.userId()), vid, p.lockRev());
        if (changed != 1) throw conflict();
        log(vid, Long.valueOf(u.userId()), "PUBLISH", "核对并发布");
        audit(u, "DOCUMENT_PUBLISH", "OK", requestId);
        return getVersion(u, versionId);
    }

    @Transactional
    public Version revise(Identity u, String versionId, Start s, String requestId) {
        long vid = parseId(versionId);
        var v = requireVersion(vid);
        checkMaintain(u, "PUBLISH", v.docDeptId(), v.docCatId());
        if (v.lockRev() != s.lockRev()) throw conflict();
        if (!("PUBLISHED".equals(v.status()) || "DISABLED".equals(v.status()))) throw conflict();

        int newNo = db.queryForObject("select coalesce(max(version_no),0)+1 from kb_document_version where document_id=?",
                Integer.class, v.docId());
        long newVid = insertVersion(v.docId(), newNo, v.title(), v.summary(), "[]",
                v.isDemo() ? "DEMO" : "OFFICIAL", v.publisher(), v.sourceUri(), v.attachmentKey(),
                toDate(v.officialDate()), toDate(v.checkedAt()), false, v.isDemo(), "DRAFT", null, null);

        var oldScopes = loadScopes(vid);
        Map<Long, Long> remap = new java.util.LinkedHashMap<>();
        for (var sc : oldScopes) {
            remap.put(sc.id(), insertScope(newVid, sc));
        }
        var newFacts = new ArrayList<FactRow>();
        for (var f : parseFacts(v.factsJson())) {
            newFacts.add(new FactRow(f.topic(), f.scope(), f.locator(), f.text(), f.conditions(), f.standard(),
                    remap.getOrDefault(f.scopeId(), 0L)));
        }
        db.update("update kb_document_version set facts_json=? where id=?", writeJson(newFacts), newVid);
        log(newVid, Long.valueOf(u.userId()), "REVISE", "依据 v" + v.versionNo() + " 另建草稿");
        audit(u, "DOCUMENT_REVISE", "OK", requestId);
        return getVersion(u, String.valueOf(newVid));
    }

    @Transactional
    public Version disable(Identity u, String versionId, Check check, String requestId) {
        long vid = parseId(versionId);
        var v = requireVersion(vid);
        checkMaintain(u, "PUBLISH", v.docDeptId(), v.docCatId());
        if (!"PUBLISHED".equals(v.status())) throw conflict();
        if (v.lockRev() != check.lockRev()) throw conflict();
        if (blank(check.reason())) throw new ResponseStatusException(BAD_REQUEST);
        db.update("update kb_document_version set status='DISABLED', disable_reason=?, lock_rev=lock_rev+1 where id=? and lock_rev=?",
                check.reason(), vid, check.lockRev());
        log(vid, Long.valueOf(u.userId()), "DISABLE", check.reason());
        audit(u, "DOCUMENT_DISABLE", "OK", requestId);
        return getVersion(u, versionId);
    }

    // ------------------------------------------------------------------
    // 问答引擎访问（T23）
    // ------------------------------------------------------------------

    /** 返回当前对问答引擎可见的已发布、已核对、未被替代的条目快照。 */
    public List<CandidateSearch.Fact> publishedFacts() {
        Map<Long,ScopeRow> active = new HashMap<>();
        db.query("""
            select id, campus, college, student_type, grade, term, valid_from, valid_until
            from kb_document_scope s where (valid_from is null or valid_from <= current_date)
              and (valid_until is null or valid_until >= current_date)
              and not exists (select 1 from kb_scope_override o where o.old_scope_id=s.id)
            """, rs -> { var scope = scopeRow(rs); active.put(scope.id(), scope); });
        var rows = db.query("""
            select v.version_no, v.title, v.publisher, v.source_uri, v.is_demo, v.facts_json, d.doc_code
            from kb_document_version v join kb_document d on v.document_id=d.id
            where v.status='PUBLISHED' and v.verified=true
            """, (rs, i) -> new PublishedRow(rs.getInt("version_no"), rs.getString("title"), rs.getString("publisher"),
                rs.getString("source_uri"), rs.getBoolean("is_demo"), rs.getString("facts_json"), rs.getString("doc_code")));
        var out = new ArrayList<CandidateSearch.Fact>();
        for (var r : rows) {
            for (var f : parseFacts(r.factsJson())) {
                var scope = active.get(f.scopeId());
                if (scope == null || r.sourceUri() == null) continue;
                var conditions = conditionsFor(f, scope);
                if (conditions == null) continue;
                String label = java.util.stream.Stream.of(scope.campus(), scope.college(), scope.studentType(), scope.grade(), scope.term())
                        .filter(s -> !blank(s)).collect(java.util.stream.Collectors.joining(" · "));
                if (!blank(f.scope())) label = label.isEmpty() ? f.scope() : f.scope() + " · " + label;
                out.add(new CandidateSearch.Fact(f.topic(), r.docCode(), r.versionNo(), r.title(), r.publisher(),
                        label.isEmpty() ? "未限定范围" : label, f.locator(), r.sourceUri(), f.text(), conditions, r.demo(),
                        true, true, true, f.standard(), null));
            }
        }
        return out;
    }

    // 维护端范围和条目条件同时生效。两者冲突时禁止把资料发给不适用的人群。
    private static Map<String,String> conditionsFor(FactRow f, ScopeRow s) {
        var result = new HashMap<String,String>(f.conditions());
        var fields = new HashMap<String,String>();
        if (!blank(s.college())) fields.put("college", s.college());
        if (!blank(s.campus())) fields.put("campus", s.campus());
        if (!blank(s.studentType())) fields.put("level", s.studentType().replaceFirst("生$", ""));
        if (!blank(s.grade())) fields.put("cohort", s.grade().replaceFirst("级$", ""));
        if (!blank(s.term())) {
            String term = s.term().replace('—', '-').replace(" ", "");
            if (term.matches("[0-9]{4}-[0-9]{4}学年第[一二12]学期")) {
                fields.put("academicYear", term.substring(0, 9));
                term = term.substring(11);
            }
            fields.put("term", term.replaceAll("第[一1]学期", "1").replaceAll("第[二2]学期", "2"));
        }
        for (var field : fields.entrySet()) {
            String prior = result.putIfAbsent(field.getKey(), field.getValue());
            if (prior != null && !prior.equals(field.getValue())) return null;
        }
        return result;
    }

    private record PublishedRow(int versionNo, String title, String publisher, String sourceUri,
                                boolean demo, String factsJson, String docCode) {}

    // ------------------------------------------------------------------
    // 视图与解析
    // ------------------------------------------------------------------

    private Version toView(DocVersion v) {
        var facts = new ArrayList<FactEntry>();
        int idx = 0;
        for (var f : parseFacts(v.factsJson())) {
            idx++;
            facts.add(new FactEntry("F" + idx, f.topic(), f.scope(), f.locator(), f.text(), f.conditions(),
                    null, String.valueOf(f.scopeId())));
        }
        var scopes = new ArrayList<ScopeView>();
        for (var s : loadScopes(v.versionId())) {
            var superseded = db.queryForList("select new_scope_id from kb_scope_override where old_scope_id=?",
                    Long.class, s.id()).stream().map(String::valueOf).toList();
            scopes.add(new ScopeView(String.valueOf(s.id()), s.campus(), s.college(), s.studentType(), s.grade(),
                    s.term(), s.validFrom(), s.validUntil(), superseded));
        }
        var draft = new Draft(v.title(), String.valueOf(v.docCatId()), String.valueOf(v.docDeptId()), v.publisher(),
                v.summary(), v.sourceUri(), v.attachmentKey(), v.officialDate(), v.checkedAt(), facts, scopes, v.isDemo());
        return new Version(v.docCode(), String.valueOf(v.versionId()), v.versionNo(), v.status(), draft,
                v.lockRev(), ts(v.publishedAt()), ts(v.docCreated()));
    }

    private List<FactRow> parseFacts(String s) {
        if (blank(s) || "[]".equals(s)) return List.of();
        try {
            return json.readValue(s, new TypeReference<List<FactRow>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private String writeJson(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (Exception e) {
            throw new ResponseStatusException(INTERNAL_SERVER_ERROR);
        }
    }

    private void writeScopesAndFacts(long versionId, List<FactEntry> facts, List<ScopeView> scopes) {
        var scopeList = scopes == null ? List.<ScopeView>of() : scopes;
        var factList = facts == null ? List.<FactEntry>of() : facts;
        long[] scopeIds = new long[scopeList.size()];
        for (int i = 0; i < scopeList.size(); i++) scopeIds[i] = insertScope(versionId, scopeList.get(i));
        var rows = new ArrayList<FactRow>();
        for (var f : factList) {
            int si = f.scopeIndex() == null ? 0 : f.scopeIndex();
            long scopeId = (si >= 0 && si < scopeIds.length) ? scopeIds[si] : 0L;
            rows.add(new FactRow(f.topic(), f.scope(), f.locator(), f.text(),
                    f.conditions() == null ? Map.of() : f.conditions(), false, scopeId));
        }
        db.update("update kb_document_version set facts_json=? where id=?", writeJson(rows), versionId);
    }

    // ------------------------------------------------------------------
    // 数据访问
    // ------------------------------------------------------------------

    private record DocVersion(long versionId, long docId, String docCode, long docDeptId, long docCatId,
                              int versionNo, String title, String summary, String factsJson, String publisher,
                              String sourceUri, String attachmentKey, String officialDate, String checkedAt,
                              boolean isDemo, String status, Timestamp publishedAt, Timestamp createdAt,
                              Timestamp docCreated, int lockRev, String disableReason) {}

    private record DocRow(long id, long deptId, long catId) {}

    private record ScopeRow(long id, String campus, String college, String studentType, String grade,
                            String term, String validFrom, String validUntil) {}

    private DocVersion requireVersion(long id) {
        var list = db.query("""
            select v.id vid, v.document_id, d.doc_code, d.department_id, d.category_id, v.version_no, v.title,
                   v.summary, v.facts_json, v.publisher, v.source_uri, v.attachment_key, v.official_date,
                   v.checked_at, v.is_demo, v.status, v.published_at, v.lock_rev, v.disable_reason,
                   v.created_at vcreated, d.created_at dcreated
            from kb_document_version v join kb_document d on v.document_id=d.id where v.id=?
            """, (rs, i) -> new DocVersion(rs.getLong("vid"), rs.getLong("document_id"), rs.getString("doc_code"),
                rs.getLong("department_id"), rs.getLong("category_id"), rs.getInt("version_no"),
                rs.getString("title"), rs.getString("summary"), rs.getString("facts_json"), rs.getString("publisher"),
                rs.getString("source_uri"), rs.getString("attachment_key"), dateStr(rs, "official_date"),
                dateStr(rs, "checked_at"), rs.getBoolean("is_demo"), rs.getString("status"),
                rs.getTimestamp("published_at"), rs.getTimestamp("vcreated"), rs.getTimestamp("dcreated"),
                rs.getInt("lock_rev"), rs.getString("disable_reason")), id);
        if (list.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        return list.get(0);
    }

    private DocRow requireDoc(String code) {
        var list = db.query("select id, department_id, category_id from kb_document where doc_code=?",
                (rs, i) -> new DocRow(rs.getLong("id"), rs.getLong("department_id"), rs.getLong("category_id")), code);
        if (list.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        return list.get(0);
    }

    private List<ScopeRow> loadScopes(long versionId) {
        return db.query("""
            select id, campus, college, student_type, grade, term, valid_from, valid_until
            from kb_document_scope where version_id=? order by id
            """, (rs, i) -> scopeRow(rs), versionId);
    }

    private static ScopeRow scopeRow(ResultSet rs) throws SQLException {
        return new ScopeRow(rs.getLong("id"), rs.getString("campus"), rs.getString("college"),
                rs.getString("student_type"), rs.getString("grade"), rs.getString("term"),
                dateStr(rs, "valid_from"), dateStr(rs, "valid_until"));
    }

    private boolean ownsScope(long versionId, long scopeId) {
        Integer n = db.queryForObject("select count(*) from kb_document_scope where id=? and version_id=?",
                Integer.class, scopeId, versionId);
        return n != null && n > 0;
    }

    private Long docIdOfScope(long scopeId) {
        return db.queryForObject("""
            select v.document_id from kb_document_scope s join kb_document_version v on s.version_id=v.id where s.id=?
            """, Long.class, scopeId);
    }

    private long insertDoc(String code, long deptId, long catId) {
        var holder = new GeneratedKeyHolder();
        db.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "insert into kb_document(doc_code,department_id,category_id) values(?,?,?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, code);
            ps.setLong(2, deptId);
            ps.setLong(3, catId);
            return ps;
        }, holder);
        return generatedId(holder);
    }

    private long insertVersion(long docId, int versionNo, String title, String summary, String factsJson,
                               String sourceKind, String publisher, String sourceUri, String attachmentKey,
                               java.sql.Date officialDate, java.sql.Date checkedAt, boolean verified,
                               boolean demo, String status, Timestamp publishedAt, Long publisherId) {
        var holder = new GeneratedKeyHolder();
        db.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                insert into kb_document_version(document_id,version_no,title,summary,facts_json,source_kind,publisher,
                  source_uri,attachment_key,official_date,checked_at,verified,is_demo,status,published_at,publisher_id)
                values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, docId);
            ps.setInt(2, versionNo);
            ps.setString(3, title);
            ps.setString(4, summary);
            ps.setString(5, factsJson);
            ps.setString(6, sourceKind);
            ps.setString(7, publisher);
            ps.setString(8, sourceUri);
            ps.setString(9, attachmentKey);
            ps.setDate(10, officialDate);
            ps.setDate(11, checkedAt);
            ps.setBoolean(12, verified);
            ps.setBoolean(13, demo);
            ps.setString(14, status);
            ps.setTimestamp(15, publishedAt);
            if (publisherId == null) ps.setNull(16, java.sql.Types.BIGINT); else ps.setLong(16, publisherId);
            return ps;
        }, holder);
        return generatedId(holder);
    }

    private long insertScope(long versionId, ScopeView sc) {
        var holder = new GeneratedKeyHolder();
        db.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                insert into kb_document_scope(version_id,campus,college,student_type,grade,term,valid_from,valid_until)
                values(?,?,?,?,?,?,?,?)
                """, Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, versionId);
            ps.setString(2, nullIfBlank(sc.campus()));
            ps.setString(3, nullIfBlank(sc.college()));
            ps.setString(4, nullIfBlank(sc.studentType()));
            ps.setString(5, nullIfBlank(sc.grade()));
            ps.setString(6, nullIfBlank(sc.term()));
            ps.setDate(7, toDate(sc.validFrom()));
            ps.setDate(8, toDate(sc.validUntil()));
            return ps;
        }, holder);
        return generatedId(holder);
    }

    private long insertScope(long versionId, ScopeRow sc) {
        var holder = new GeneratedKeyHolder();
        db.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                insert into kb_document_scope(version_id,campus,college,student_type,grade,term,valid_from,valid_until)
                values(?,?,?,?,?,?,?,?)
                """, Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, versionId);
            ps.setString(2, sc.campus());
            ps.setString(3, sc.college());
            ps.setString(4, sc.studentType());
            ps.setString(5, sc.grade());
            ps.setString(6, sc.term());
            ps.setDate(7, toDate(sc.validFrom()));
            ps.setDate(8, toDate(sc.validUntil()));
            return ps;
        }, holder);
        return generatedId(holder);
    }

    private String nextDocCode() {
        Integer max = db.queryForObject(
                "select coalesce(max(cast(substring(doc_code,5) as int)),0) from kb_document where doc_code like 'DOC-%'",
                Integer.class);
        return "DOC-" + (max == null ? 1 : max + 1);
    }

    private void log(long versionId, Long actorId, String action, String note) {
        db.update("insert into kb_operation_log(version_id,actor_id,action,change_note) values(?,?,?,?)",
                versionId, actorId, action, note);
    }

    private void audit(Identity u, String action, String result, String requestId) {
        accounts.audit(u, action, result, requestId);
    }

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------

    private static ResponseStatusException conflict() {
        return new ResponseStatusException(CONFLICT);
    }

    private static long parseId(String s) {
        if (s == null) throw new ResponseStatusException(NOT_FOUND);
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(NOT_FOUND);
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static void validateDraft(Draft d, DocVersion original) {
        if (d == null) throw new ResponseStatusException(BAD_REQUEST, "请填写资料内容");
        if (blank(d.title())) throw new ResponseStatusException(BAD_REQUEST, "请填写资料标题");
        if (blank(d.publisher())) throw new ResponseStatusException(BAD_REQUEST, "请填写原发布部门");
        if (blank(d.categoryId()) || blank(d.departmentId()))
            throw new ResponseStatusException(BAD_REQUEST, "请选择所属部门和资料分类");
        boolean attachment = original != null && Set.of("DOC-12", "DOC-13").contains(original.docCode())
                && original.docCode().equals(d.attachmentKey())
                && ("/api/v1/evidence/" + original.docCode()).equals(d.sourceUrl());
        if (!blank(d.sourceUrl()) && !attachment && !isValidUrl(d.sourceUrl()))
            throw new ResponseStatusException(BAD_REQUEST, "原文链接格式不正确，请填写以 http:// 或 https:// 开头的完整地址");
        if (d.facts() != null) {
            for (var f : d.facts()) {
                if (blank(f.topic())) throw new ResponseStatusException(BAD_REQUEST, "关键条目缺少主题");
                if (blank(f.text())) throw new ResponseStatusException(BAD_REQUEST, "关键条目缺少条目文本");
            }
        }
    }

    private static boolean isValidUrl(String s) {
        try {
            URI uri = URI.create(s.trim());
            return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && !uri.getHost().isBlank();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String nullIfBlank(String s) {
        return blank(s) ? null : s.trim();
    }

    private static String ts(Timestamp t) {
        return t == null ? null : t.toInstant().toString();
    }

    private static String dateStr(ResultSet rs, String col) throws SQLException {
        java.sql.Date d = rs.getDate(col);
        return d == null ? null : d.toLocalDate().toString();
    }

    private static java.sql.Date toDate(String s) {
        if (blank(s)) return null;
        try {
            return java.sql.Date.valueOf(s.length() > 10 ? s.substring(0, 10) : s);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
    }

    private static long generatedId(GeneratedKeyHolder holder) {
        var keys = holder.getKeyList();
        if (keys == null || keys.isEmpty()) throw new IllegalStateException("no generated key");
        Object id = keys.get(0).get("id");
        if (id instanceof Number n) return n.longValue();
        throw new IllegalStateException("missing id in generated keys");
    }
}
