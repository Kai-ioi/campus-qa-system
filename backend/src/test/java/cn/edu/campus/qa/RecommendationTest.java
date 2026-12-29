package cn.edu.campus.qa;

import cn.edu.campus.knowledge.KnowledgeService;
import cn.edu.campus.security.Accounts;
import cn.edu.campus.security.Accounts.Identity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static cn.edu.campus.knowledge.DocumentModels.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** T16 AC-17 核心验收：推荐问题与标准答案（Plan B）。每个用例独立上下文，避免版本发布互相污染。 */
@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:recommendation;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
        "campus.demo=true","campus.demo-password=CampusDemo26!","MODEL_ENABLED=false"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class RecommendationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate db;
    @Autowired KnowledgeService knowledge;
    @Autowired Accounts accounts;

    private Identity academic() { return accounts.current("academic01"); }

    private String token(String name) throws Exception {
        var r = mvc.perform(post("/api/v1/auth/login").contentType("application/json")
                .content(mapper.writeValueAsBytes(Map.of("username", name, "password", "CampusDemo26!"))))
                .andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer " + mapper.readTree(r.getContentAsByteArray()).get("accessToken").asText();
    }

    private JsonNode ask(String token, String key, Object body, int status) throws Exception {
        var r = mvc.perform(post("/api/v1/questions").header("Authorization", token)
                .header("X-Request-Id", key).contentType("application/json").content(mapper.writeValueAsBytes(body)))
                .andExpect(status().is(status)).andReturn().getResponse();
        return mapper.readTree(r.getContentAsByteArray());
    }

    private JsonNode recs(String token) throws Exception {
        var r = mvc.perform(get("/api/v1/recommendations").header("Authorization", token))
                .andExpect(status().isOk()).andReturn().getResponse();
        return mapper.readTree(r.getContentAsByteArray());
    }

    @Test void listOnlyVerified() throws Exception {
        String a = token("student01");
        var recs = recs(a);
        assertEquals(4, recs.size());
        assertEquals("2026—2027 学年寒假哪天开始？", recs.get(0).path("question").asText());
        // 待复核/停用推荐不应出现在学生列表
        db.update("insert into qa_recommendation(recommendation_id,question,category_id,review_state) values('REC-P','待复核问题',1,'PENDING')");
        db.update("insert into qa_recommendation(recommendation_id,question,category_id,review_state) values('REC-D','已停用问题',1,'DISABLED')");
        var after = recs(a);
        assertEquals(4, after.size());
        for (var n : after) {
            String rid = n.path("recommendationId").asText();
            assertFalse(rid.equals("REC-P") || rid.equals("REC-D"), "不应出现未复核/停用推荐: " + rid);
        }
    }

    @Test void clickRecommendationReturnsV1() throws Exception {
        String a = token("student01");
        var q = ask(a, "rec-v1", Map.of("text", "2026—2027 学年寒假哪天开始？", "recommendationId", "REC-1"), 200);
        assertEquals("ANSWER", q.path("kind").asText());
        assertTrue(q.path("message").asText().contains("1 月 18 日"), "应返回 v1 寒假日期: " + q.path("message").asText());
        assertEquals("v1", q.path("citations").get(0).path("versionId").asText());
    }

    @Test void publishV2ThenClickUsesV2() throws Exception {
        long v1id = db.queryForObject("select version_id from qa_recommendation where recommendation_id='REC-1'", Long.class);
        var v1 = knowledge.getVersion(academic(), String.valueOf(v1id));
        var v2 = knowledge.revise(academic(), v1.versionId(), new Start(v1.lockRev()), "req");
        // 仅改 winter 条目文本，构造替代 v1 的 v2
        var d2 = v2.document();
        List<FactEntry> newFacts = d2.facts().stream().map(f -> "winter".equals(f.topic())
                ? new FactEntry(f.factId(), f.topic(), f.scope(), f.locator(), "寒假 1 月 20 日至 2 月 19 日。",
                        f.conditions(), f.scopeIndex(), f.scopeId())
                : f).toList();
        // 修订保留原校历附件和条目条件。
        var edited = new Draft(d2.title(), d2.categoryId(), d2.departmentId(), d2.publisher(), d2.summary(),
                d2.sourceUrl(), d2.attachmentKey(), d2.officialDate(), d2.checkedAt(), newFacts, d2.scopes(), d2.demo());
        var v2e = knowledge.updateDraft(academic(), v2.versionId(), new Edit(v2.lockRev(), edited), "req");
        String oldScope = v1.document().scopes().get(0).scopeId();
        String newScope = v2e.document().scopes().get(0).scopeId();
        knowledge.publish(academic(), v2e.versionId(),
                new Publish(v2e.lockRev(), List.of(new Replacement(oldScope, newScope)), true), "req");

        var q = ask(token("student01"), "rec-v2",
                Map.of("text", "2026—2027 学年寒假哪天开始？", "recommendationId", "REC-1"), 200);
        assertEquals("ANSWER", q.path("kind").asText());
        assertTrue(q.path("message").asText().contains("1 月 20 日"), "发布 v2 后应采用 v2 依据: " + q.path("message").asText());
        assertFalse(q.path("message").asText().contains("1 月 18 日"), "未经复核的旧标准答案(v1)不应被使用");
        assertEquals("v2", q.path("citations").get(0).path("versionId").asText());
        assertEquals("/api/v1/evidence/DOC-13", q.at("/citations/0/url").asText());
    }

    @Test void insufficientConditionsClarify() throws Exception {
        var q = ask(token("student01"), "rec-clarify", Map.of("text", "什么时候放寒假"), 200);
        assertEquals("CLARIFY", q.path("kind").asText());
    }

    @Test void disabledRecommendationNotListed() throws Exception {
        String a = token("student01");
        db.update("update qa_recommendation set review_state='DISABLED' where recommendation_id='REC-1'");
        var recs = recs(a);
        assertEquals(3, recs.size());
        for (var n : recs) assertFalse("REC-1".equals(n.path("recommendationId").asText()), "停用推荐不应再出现");
    }
}
