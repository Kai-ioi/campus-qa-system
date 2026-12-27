package cn.edu.campus.qa;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** T16 步骤 5：维护端推荐接口（新建→复核→停用）与部门×类别数据权限隔离。 */
@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:recommendationmanage;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
        "campus.demo=true","campus.demo-password=CampusDemo26!","MODEL_ENABLED=false"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class RecommendationManageTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    private String token(String name) throws Exception {
        var r = mvc.perform(post("/api/v1/auth/login").contentType("application/json")
                .content(mapper.writeValueAsBytes(Map.of("username", name, "password", "CampusDemo26!"))))
                .andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer " + mapper.readTree(r.getContentAsByteArray()).get("accessToken").asText();
    }

    private JsonNode send(String method, String path, String token, Object body, int status) throws Exception {
        var builder = switch (method) {
            case "GET" -> get(path);
            case "POST" -> post(path);
            default -> throw new IllegalArgumentException("method");
        };
        var req = builder.header("Authorization", token);
        if (body != null) req = req.contentType("application/json").content(mapper.writeValueAsBytes(body));
        var resp = mvc.perform(req).andExpect(status().is(status)).andReturn().getResponse();
        byte[] bytes = resp.getContentAsByteArray();
        return bytes.length == 0 ? mapper.createObjectNode() : mapper.readTree(bytes);
    }

    private JsonNode studentRecs(String token) throws Exception {
        return send("GET", "/api/v1/recommendations", token, null, 200);
    }

    private boolean hasRecommendation(JsonNode recs, String rid) {
        for (var n : recs) if (rid.equals(n.path("recommendationId").asText())) return true;
        return false;
    }

    @Test void academicLifecycleCreateVerifyDisable() throws Exception {
        String academic = token("academic01");
        String student = token("student01");
        // 新建 -> PENDING
        var created = send("POST", "/api/v1/recommendations/manage", academic,
                Map.of("question", "测试：教务类推荐问题", "categoryId", "1", "answerText", "测试答案"), 200);
        assertEquals("PENDING", created.path("reviewState").asText());
        assertEquals("1", created.path("categoryId").asText());
        String rid = created.path("recommendationId").asText();
        assertFalse(rid.isBlank());
        // 学生列表不可见
        assertFalse(hasRecommendation(studentRecs(student), rid));
        // 复核 -> 学生可见
        var verified = send("POST", "/api/v1/recommendations/manage/" + rid + "/verify", academic, null, 200);
        assertEquals("VERIFIED", verified.path("reviewState").asText());
        assertTrue(hasRecommendation(studentRecs(student), rid));
        // 停用 -> 学生消失
        var disabled = send("POST", "/api/v1/recommendations/manage/" + rid + "/disable", academic, null, 200);
        assertEquals("DISABLED", disabled.path("reviewState").asText());
        assertFalse(hasRecommendation(studentRecs(student), rid));
    }

    @Test void libraryCannotManageAcademicRecommendation() throws Exception {
        String library = token("library01");
        // 操作教务类(category=1)推荐 -> 403
        send("POST", "/api/v1/recommendations/manage/REC-1/verify", library, null, 403);
        send("POST", "/api/v1/recommendations/manage", library,
                Map.of("question", "图书馆越权教务类问题", "categoryId", "1"), 403);
        // 管理列表只含图书馆类(category=2)
        var list = send("GET", "/api/v1/recommendations/manage", library, null, 200);
        assertTrue(hasRecommendation(list, "REC-3"));
        assertFalse(hasRecommendation(list, "REC-1"));
        assertFalse(hasRecommendation(list, "REC-2"));
        assertFalse(hasRecommendation(list, "REC-4"));
    }

    @Test void libraryCanManageLibraryRecommendation() throws Exception {
        String library = token("library01");
        // 新建图书馆类 -> PENDING
        var created = send("POST", "/api/v1/recommendations/manage", library,
                Map.of("question", "测试：图书馆类推荐问题", "categoryId", "2"), 200);
        assertEquals("PENDING", created.path("reviewState").asText());
        assertEquals("2", created.path("categoryId").asText());
        // 停用已复核的图书馆类 REC-3 -> DISABLED
        var disabled = send("POST", "/api/v1/recommendations/manage/REC-3/disable", library, null, 200);
        assertEquals("DISABLED", disabled.path("reviewState").asText());
        // 学生端 REC-3 消失
        assertFalse(hasRecommendation(studentRecs(token("student01")), "REC-3"));
    }

    @Test void studentCannotAccessManage() throws Exception {
        String student = token("student01");
        send("GET", "/api/v1/recommendations/manage", student, null, 403);
        send("POST", "/api/v1/recommendations/manage", student,
                Map.of("question", "学生越权问题", "categoryId", "1"), 403);
    }
}
