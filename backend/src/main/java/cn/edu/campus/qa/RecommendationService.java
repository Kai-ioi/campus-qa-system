package cn.edu.campus.qa;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * qa_recommendation 表的统一访问入口（T16）。
 * 学生端只读“已复核启用”的推荐；运行时标准答案仍由问答引擎按 facts_json 的 standard 事实判定，
 * 推荐表仅承载“推荐哪些问题 + 出处指针 + 复核态”，避免两套来源。
 */
@Service
public class RecommendationService {
    private final JdbcTemplate db;

    RecommendationService(JdbcTemplate db) { this.db = db; }

    /** 学生端可见的推荐问题（仅 review_state=VERIFIED）。 */
    public List<SessionService.Suggestion> verified() {
        return db.query("""
                select recommendation_id, question from qa_recommendation
                where review_state = 'VERIFIED' order by id
                """, (rs, i) -> new SessionService.Suggestion(rs.getString("recommendation_id"), rs.getString("question")));
    }

    /** 推荐是否已复核启用；未命中/待复核/停用一律视为不可用（点击时忽略，走普通引擎）。 */
    public boolean isVerified(String recommendationId) {
        if (recommendationId == null || recommendationId.isBlank()) return false;
        Integer n = db.queryForObject(
                "select count(*) from qa_recommendation where recommendation_id = ? and review_state = 'VERIFIED'",
                Integer.class, recommendationId);
        return n != null && n > 0;
    }
}
