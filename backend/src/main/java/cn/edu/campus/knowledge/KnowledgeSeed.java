package cn.edu.campus.knowledge;

import cn.edu.campus.qa.CandidateSearch;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static cn.edu.campus.knowledge.DocumentModels.FactRow;

/**
 * 演示库首次启动时，将 course-facts.json 的已核对资料写入正式资料表。
 * 仅当 kb_document 为空时执行，幂等；不覆盖维护员后续录入与修订。
 */
@Component
public class KnowledgeSeed implements ApplicationRunner {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    @Value("${campus.demo}") private boolean demo;

    KnowledgeSeed(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) throws Exception {
        if (!demo) return;
        Integer count = db.queryForObject("select count(*) from kb_document", Integer.class);
        if (count != null && count > 0) return;

        CandidateSearch.Fact[] facts;
        try (var in = new ClassPathResource("qa/course-facts.json").getInputStream()) {
            facts = json.readValue(in, CandidateSearch.Fact[].class);
        }
        Map<String, List<CandidateSearch.Fact>> byCode = new LinkedHashMap<>();
        for (var f : facts) byCode.computeIfAbsent(f.code(), k -> new ArrayList<>()).add(f);

        Timestamp now = Timestamp.from(Instant.now());
        for (var e : byCode.entrySet()) {
            String code = e.getKey();
            List<CandidateSearch.Fact> fs = e.getValue();
            long dept = "DOC-03".equals(code) ? 2L : 1L;
            long docId = insertDoc(code, dept, dept);
            var head = fs.get(0);
            String attachment = head.url() != null && head.url().startsWith("/api/v1/evidence/") ? code : null;
            long versionId = insertVersion(docId, 1, head.title(), head.publisher(), head.url(), attachment,
                    head.demo(), now);
            long scopeId = insertScope(versionId);
            List<FactRow> rows = new ArrayList<>();
            for (var f : fs) {
                rows.add(new FactRow(f.topic(), f.scope(), f.locator(), f.text(), f.conditions(), f.standard(), scopeId));
            }
            db.update("update kb_document_version set facts_json=? where id=?", json.writeValueAsString(rows), versionId);
        }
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

    private long insertVersion(long docId, int versionNo, String title, String publisher, String sourceUri,
                               String attachment, boolean demo, Timestamp publishedAt) {
        var holder = new GeneratedKeyHolder();
        db.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                insert into kb_document_version(document_id,version_no,title,summary,facts_json,source_kind,publisher,
                  source_uri,attachment_key,verified,is_demo,status,published_at)
                values(?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, docId);
            ps.setInt(2, versionNo);
            ps.setString(3, title);
            ps.setNull(4, java.sql.Types.VARCHAR);
            ps.setString(5, "[]");
            ps.setString(6, "DEMO");
            ps.setString(7, publisher);
            ps.setString(8, sourceUri);
            ps.setString(9, attachment);
            ps.setBoolean(10, true);
            ps.setBoolean(11, demo);
            ps.setString(12, "PUBLISHED");
            ps.setTimestamp(13, publishedAt);
            return ps;
        }, holder);
        return generatedId(holder);
    }

    private long insertScope(long versionId) {
        var holder = new GeneratedKeyHolder();
        db.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "insert into kb_document_scope(version_id) values(?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, versionId);
            return ps;
        }, holder);
        return generatedId(holder);
    }

    private long generatedId(GeneratedKeyHolder holder) {
        var keys = holder.getKeyList();
        if (keys == null || keys.isEmpty()) throw new IllegalStateException("no generated key");
        Object id = keys.get(0).get("id");
        if (id instanceof Number n) return n.longValue();
        throw new IllegalStateException("missing id in generated keys");
    }
}
