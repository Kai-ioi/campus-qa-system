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
        mvc.perform(get("/api/v1/documents").header("Authorization",auth)).andExpect(status().isOk())
           .andExpect(jsonPath("$.length()").value(2));
        String draft="{\"action\":\"draft\",\"note\":\"demo\",\"version\":1}";
        mvc.perform(post("/api/v1/documents/DOC-03/demo").contentType("application/json").content(draft).header("Authorization",auth))
           .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/documents/DOC-13/demo").contentType("application/json").content(draft).header("Authorization",auth))
           .andExpect(status().isOk());
        db.update("update sys_data_permission set enabled=false where department_id=1 and action_code='PUBLISH'");
        mvc.perform(post("/api/v1/documents/DOC-13/demo").contentType("application/json")
           .content("{\"action\":\"publish\",\"version\":1}").header("Authorization",auth)).andExpect(status().isForbidden());
        db.update("update sys_user set enabled=false where login_name='academic01'");
        mvc.perform(get("/api/v1/auth/me").header("Authorization",auth)).andExpect(status().isUnauthorized());
    }
    @Test void isolation() throws Exception{
        String student=token("student01");
        mvc.perform(get("/api/v1/documents").header("Authorization",student)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/documents").header("Authorization",token("admin01"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/feedback/work").header("Authorization",token("coordinator01"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/system/status").header("Authorization",token("admin01"))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/documents").header("Authorization",token("library01"))).andExpect(jsonPath("$[0].code").value("DOC-03"));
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
