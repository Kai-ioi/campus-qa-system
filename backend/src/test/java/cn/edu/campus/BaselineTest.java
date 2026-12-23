package cn.edu.campus;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.transaction.annotation.Transactional;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:stage;MODE=MySQL;DATABASE_TO_LOWER=TRUE","campus.demo=true","campus.demo-password=CampusDemo26!"})
@AutoConfigureMockMvc
class BaselineTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate db;
    String token(String name) throws Exception{
        var response=mvc.perform(post("/api/v1/auth/login").contentType("application/json")
           .content("{\"username\":\""+name+"\",\"password\":\"CampusDemo26!\"}"))
           .andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer "+mapper.readTree(response.getContentAsByteArray()).get("accessToken").asText();
    }
    private String draftJson(String deptId){
        return "{\"title\":\"测试资料\",\"categoryId\":\""+deptId+"\",\"departmentId\":\""+deptId+"\","
            + "\"publisher\":\"教务处\",\"sourceUrl\":\"https://www.nbu.edu.cn/test.htm\","
            + "\"facts\":[{\"topic\":\"phone\",\"scope\":\"测试\",\"locator\":\"首行\",\"text\":\"测试条目\",\"conditions\":{}}],"
            + "\"scopes\":[{\"campus\":\"\",\"college\":\"\",\"studentType\":\"\",\"grade\":\"\",\"term\":\"\"}],\"demo\":false}";
    }
    @Test void login() throws Exception{
        mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/login").contentType("application/json")
           .content("{\"username\":\"student01\",\"password\":\"incorrect\"}")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me").header("Authorization",token("student01")))
           .andExpect(jsonPath("$.roles[0]").value("STUDENT"));
        assertEquals(7,db.queryForObject("select count(*) from sys_user",Integer.class));
    }
    @Test @Transactional void revoked() throws Exception{
        String auth=token("academic01");
        mvc.perform(get("/api/v1/documents").header("Authorization",auth)).andExpect(status().isOk());
        // 跨部门录入（图书馆部门）被拒绝
        mvc.perform(post("/api/v1/documents").header("Authorization",auth).header("X-Request-Id","r1")
            .contentType("application/json").content(draftJson("2"))).andExpect(status().isForbidden());
        // 本部门创建草稿并发布成功
        var created=mvc.perform(post("/api/v1/documents").header("Authorization",auth).header("X-Request-Id","r2")
            .contentType("application/json").content(draftJson("1"))).andExpect(status().isOk()).andReturn().getResponse();
        String versionId=mapper.readTree(created.getContentAsByteArray()).get("versionId").asText();
        mvc.perform(post("/api/v1/versions/"+versionId+"/publish").header("Authorization",auth).header("X-Request-Id","r3")
            .contentType("application/json").content("{\"lockRev\":0,\"replacements\":[],\"verified\":true}"))
            .andExpect(status().isOk());
        // 撤销发布授权后，再次发布新草稿被拒绝，草稿状态不变
        var second=mvc.perform(post("/api/v1/documents").header("Authorization",auth).header("X-Request-Id","r4")
            .contentType("application/json").content(draftJson("1"))).andExpect(status().isOk()).andReturn().getResponse();
        String v2=mapper.readTree(second.getContentAsByteArray()).get("versionId").asText();
        db.update("update sys_data_permission set enabled=false where department_id=1 and action_code='PUBLISH'");
        mvc.perform(post("/api/v1/versions/"+v2+"/publish").header("Authorization",auth).header("X-Request-Id","r5")
            .contentType("application/json").content("{\"lockRev\":0,\"replacements\":[],\"verified\":true}"))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/versions/"+v2).header("Authorization",auth)).andExpect(jsonPath("$.state").value("DRAFT"));
        // 停用账号后令牌失效
        db.update("update sys_user set enabled=false where login_name='academic01'");
        mvc.perform(get("/api/v1/auth/me").header("Authorization",auth)).andExpect(status().isUnauthorized());
    }
    @Test void draftValidationMessages() throws Exception{
        String auth=token("academic01");
        // 原文链接格式错误：服务端返回具体中文提示
        String badUrl="{\"title\":\"标题\",\"categoryId\":\"1\",\"departmentId\":\"1\","
            + "\"publisher\":\"教务处\",\"sourceUrl\":\"not-a-url\",\"facts\":[],\"scopes\":[],\"demo\":false}";
        mvc.perform(post("/api/v1/documents").header("Authorization",auth).header("X-Request-Id","d1")
            .contentType("application/json").content(badUrl))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("原文链接格式不正确，请填写以 http:// 或 https:// 开头的完整地址"));
        // 条目文本为空：服务端返回具体中文提示
        String emptyText="{\"title\":\"标题\",\"categoryId\":\"1\",\"departmentId\":\"1\","
            + "\"publisher\":\"教务处\",\"sourceUrl\":\"https://www.nbu.edu.cn/a\","
            + "\"facts\":[{\"topic\":\"phone\",\"text\":\"\",\"conditions\":{}}],\"scopes\":[],\"demo\":false}";
        mvc.perform(post("/api/v1/documents").header("Authorization",auth).header("X-Request-Id","d2")
            .contentType("application/json").content(emptyText))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.message").value("关键条目缺少条目文本"));
    }

    @Test void isolation() throws Exception{
        String student=token("student01");
        mvc.perform(get("/api/v1/documents").header("Authorization",student)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/documents").header("Authorization",token("admin01"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/feedback/work").header("Authorization",token("coordinator01"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/system/status").header("Authorization",token("admin01"))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/documents").header("Authorization",token("library01")))
           .andExpect(jsonPath("$[0].documentId").value("DOC-03"));
    }
    @Test void calendar() throws Exception{
        String student=token("student02");
        var first=mvc.perform(post("/api/v1/questions").header("Authorization",student)
            .header("X-Request-Id","cal1")
            .contentType("application/json").content("{\"text\":\"什么时候放寒假？\"}"))
            .andExpect(jsonPath("$.kind").value("CLARIFY")).andReturn().getResponse();
        String qid=mapper.readTree(first.getContentAsByteArray()).get("questionId").asText();
        mvc.perform(post("/api/v1/questions/"+qid+"/supplements").header("Authorization",student)
            .header("X-Request-Id","cal2")
            .contentType("application/json").content("{\"text\":\"2026—2027 学年\"}"))
            .andExpect(jsonPath("$.citations[0].documentId").value("DOC-13"));
        mvc.perform(post("/api/v1/questions/"+qid+"/supplements").header("Authorization",token("student03"))
            .header("X-Request-Id","cal3")
            .contentType("application/json").content("{\"text\":\"2026—2027 学年\"}"))
            .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/evidence/DOC-13").header("Authorization",student)).andExpect(status().isOk());
    }
}
