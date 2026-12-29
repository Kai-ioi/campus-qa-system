package cn.edu.campus.qa;

import java.util.List;
import java.util.UUID;

import cn.edu.campus.security.Accounts;
import cn.edu.campus.security.Accounts.Identity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.*;

/**
 * qa_recommendation 表的统一访问入口（T16）。
 * 学生端只读“已复核启用”的推荐；运行时标准答案仍由问答引擎按 facts_json 的 standard 事实判定，
 * 推荐表仅承载“推荐哪些问题 + 出处指针 + 复核态”，避免两套来源。
 *
 * 维护端（/api/v1/recommendations/manage/**）只对 MAINTAINER 开放，并按“部门×类别”数据权限校验：
 * qa_recommendation 仅存 category_id（1=教务资料，2=图书馆服务），故以 category_id 为轴复用
 * sys_data_permission 的 PUBLISH 动作判定可管理范围（academic01→类别1，library01→类别2）。
 */
@Service
public class RecommendationService {
    private final JdbcTemplate db;
    private final Accounts accounts;

    RecommendationService(JdbcTemplate db, Accounts accounts) {
        this.db = db;
        this.accounts = accounts;
    }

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

    // ================= 维护端 =================

    /** 维护端推荐视图。 */
    public record Manage(String recommendationId, String question, String categoryId, String reviewState,
                         String answerText) {}
    /** 新建推荐输入。 */
    public record Create(String question, String categoryId, String answerText) {}

    /** 当前维护员可管理的全部推荐（含 PENDING/DISABLED），仅限其有数据权限的类别。 */
    public List<Manage> manageList(Identity u) {
        return db.query("""
                select distinct r.recommendation_id, r.question, r.category_id, r.review_state, r.answer_text
                from qa_recommendation r
                join sys_data_permission p on p.category_id = r.category_id and p.user_id = ? and p.enabled
                  and p.action_code = 'PUBLISH'
                join sys_department d on d.id = p.department_id and d.enabled
                order by r.id
                """, (rs, i) -> toManage(rs), Long.valueOf(u.userId()));
    }

    /** 新建推荐 → PENDING。要求对所选类别有数据权限。 */
    @Transactional
    public Manage create(Identity u, Create input, String requestId) {
        if (input == null || blank(input.question())) throw new ResponseStatusException(BAD_REQUEST, "请填写推荐问题");
        long catId = parseCategory(input.categoryId());
        if (!canManage(u, catId)) throw new ResponseStatusException(FORBIDDEN);
        String question = input.question().trim();
        Integer dup = db.queryForObject("select count(*) from qa_recommendation where question = ?",
                Integer.class, question);
        if (dup != null && dup > 0) throw new ResponseStatusException(CONFLICT, "该推荐问题已存在");
        String rid = UUID.randomUUID().toString();
        db.update("""
                insert into qa_recommendation(recommendation_id, question, category_id, answer_text, review_state, created_by)
                values(?, ?, ?, ?, 'PENDING', ?)
                """, rid, question, catId, nullIfBlank(input.answerText()), Long.valueOf(u.userId()));
        accounts.audit(u, "RECOMMENDATION_CREATE", Accounts.OK, requestId);
        return require(rid);
    }

    /** 复核推荐：PENDING → VERIFIED。要求对推荐所属类别有数据权限。 */
    @Transactional
    public Manage verify(Identity u, String recommendationId, String requestId) {
        Row r = requireRow(recommendationId);
        if (!canManage(u, r.categoryId())) throw new ResponseStatusException(FORBIDDEN);
        if (!"PENDING".equals(r.reviewState())) throw new ResponseStatusException(CONFLICT);
        db.update("""
                update qa_recommendation set review_state='VERIFIED', updated_at=current_timestamp, lock_rev=lock_rev+1
                where recommendation_id=?
                """, recommendationId);
        accounts.audit(u, "RECOMMENDATION_VERIFY", Accounts.OK, requestId);
        return require(recommendationId);
    }

    /** 停用推荐：VERIFIED → DISABLED。要求对推荐所属类别有数据权限。 */
    @Transactional
    public Manage disable(Identity u, String recommendationId, String requestId) {
        Row r = requireRow(recommendationId);
        if (!canManage(u, r.categoryId())) throw new ResponseStatusException(FORBIDDEN);
        if (!"VERIFIED".equals(r.reviewState())) throw new ResponseStatusException(CONFLICT);
        db.update("""
                update qa_recommendation set review_state='DISABLED', updated_at=current_timestamp, lock_rev=lock_rev+1
                where recommendation_id=?
                """, recommendationId);
        accounts.audit(u, "RECOMMENDATION_DISABLE", Accounts.OK, requestId);
        return require(recommendationId);
    }

    // ================= 内部 =================

    private record Row(long categoryId, String reviewState) {}

    private Row requireRow(String recommendationId) {
        var rows = db.query("select category_id, review_state from qa_recommendation where recommendation_id = ?",
                (rs, i) -> new Row(rs.getLong("category_id"), rs.getString("review_state")), recommendationId);
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        return rows.get(0);
    }

    private Manage require(String recommendationId) {
        var rows = db.query("""
                select recommendation_id, question, category_id, review_state, answer_text
                from qa_recommendation where recommendation_id = ?
                """, (rs, i) -> toManage(rs), recommendationId);
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        return rows.get(0);
    }

    private Manage toManage(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Manage(rs.getString("recommendation_id"), rs.getString("question"),
                String.valueOf(rs.getLong("category_id")), rs.getString("review_state"), rs.getString("answer_text"));
    }

    /** 是否对指定类别有管理权限：复用 sys_data_permission 的 PUBLISH 动作（部门启用且权限启用）。 */
    private boolean canManage(Identity u, long categoryId) {
        Integer n = db.queryForObject("""
                select count(*) from sys_data_permission p join sys_department d on d.id = p.department_id
                where p.user_id = ? and p.category_id = ? and p.action_code = 'PUBLISH' and p.enabled and d.enabled
                """, Integer.class, Long.valueOf(u.userId()), categoryId);
        return n != null && n > 0;
    }

    private static long parseCategory(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException | NullPointerException e) {
            throw new ResponseStatusException(BAD_REQUEST, "请选择推荐所属分类");
        }
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }
    private static String nullIfBlank(String s) { return blank(s) ? null : s.trim(); }
}
