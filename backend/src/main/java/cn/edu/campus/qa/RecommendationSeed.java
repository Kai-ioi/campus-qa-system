package cn.edu.campus.qa;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 演示库启动时将 4 条推荐问题写入 qa_recommendation（T16）。
 * 仅在演示模式且 qa_recommendation 为空时执行，幂等，不覆盖维护员后续配置。
 * 监听 ApplicationReadyEvent，保证在 KnowledgeSeed（ApplicationRunner）之后、数据库已有
 * kb_document/kb_document_version/kb_document_scope 数据时执行；version_id/scope_id 按
 * doc_code 实时查询，不写死自增 ID。
 */
@Component
public class RecommendationSeed {
    private final JdbcTemplate db;
    @Value("${campus.demo}") private boolean demo;

    RecommendationSeed(JdbcTemplate db) { this.db = db; }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void seed() {
        if (!demo) return;
        Integer count = db.queryForObject("select count(*) from qa_recommendation", Integer.class);
        if (count != null && count > 0) return;

        // 标准答案推荐：关联已核对（standard=true）事实的 v1 版本与单一范围。
        seedStandard("REC-1", "2026—2027 学年寒假哪天开始？", 1L,
                "2026—2027 学年寒假为 2027 年 1 月 18 日至 2 月 19 日。", "DOC-13");
        seedStandard("REC-2", "主校区南门在哪里？", 1L,
                "主校区南大门位于校园地图南侧，图下方标注“宁波大学南大门”。", "DOC-12");
        // 纯快捷问题：无标准答案，点击走普通检索/指引。
        seedPlain("REC-3", "图书馆的书可以借多久？", 2L);
        seedPlain("REC-4", "我的成绩出来了吗？", 1L);
    }

    private void seedStandard(String rid, String question, long categoryId, String answerText, String docCode) {
        Long versionId = db.query("""
                select v.id from kb_document_version v join kb_document d on d.id = v.document_id
                where d.doc_code = ? order by v.version_no asc limit 1
                """, (rs, i) -> rs.getLong("id"), docCode).stream().findFirst().orElse(null);
        if (versionId == null) return;
        Long scopeId = db.query("select id from kb_document_scope where version_id = ? order by id asc limit 1",
                (rs, i) -> rs.getLong("id"), versionId).stream().findFirst().orElse(null);
        db.update("""
                insert into qa_recommendation(recommendation_id, question, category_id, answer_text, version_id, scope_id, review_state)
                values(?, ?, ?, ?, ?, ?, 'VERIFIED')
                """, rid, question, categoryId, answerText, versionId, scopeId);
    }

    private void seedPlain(String rid, String question, long categoryId) {
        db.update("""
                insert into qa_recommendation(recommendation_id, question, category_id, review_state)
                values(?, ?, ?, 'VERIFIED')
                """, rid, question, categoryId);
    }
}
