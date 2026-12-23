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

/** T24 账号授权 + T30 审计越权回归测试。使用独立内存库 authz，与框架基线 BaselineTest 隔离。 */
@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:authz;MODE=MySQL;DATABASE_TO_LOWER=TRUE","campus.demo=true","campus.demo-password=CampusDemo26!"})
@AutoConfigureMockMvc
class AuthorizationAuditTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate db;

    String token(String name) throws Exception{
        var response=mvc.perform(post("/api/v1/auth/login").contentType("application/json")
           .content("{\"username\":\""+name+"\",\"password\":\"CampusDemo26!\"}"))
           .andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer "+mapper.readTree(response.getContentAsByteArray()).get("accessToken").asText();
    }
    String role(String name) throws Exception{
        var response=mvc.perform(get("/api/v1/auth/me").header("Authorization",token(name)))
           .andExpect(status().isOk()).andReturn().getResponse();
        return mapper.readTree(response.getContentAsByteArray()).get("roles").get(0).asText();
    }
    int count(String sql,Object... args){return db.queryForObject(sql,Integer.class,args);}

    @Test void allAccountsHaveExpectedRoles() throws Exception{
        assertEquals("STUDENT",role("student01"));
        assertEquals("STUDENT",role("student02"));
        assertEquals("STUDENT",role("student03"));
        assertEquals("MAINTAINER",role("academic01"));
        assertEquals("MAINTAINER",role("library01"));
        assertEquals("COORDINATOR",role("coordinator01"));
        assertEquals("ADMIN",role("admin01"));
        assertEquals(7,count("select count(*) from sys_user"));
    }

    @Test void wrongPasswordDeniedAndAudited() throws Exception{
        int before=count("select count(*) from sys_operation_log where event='LOGIN' and result='DENIED'");
        mvc.perform(post("/api/v1/auth/login").contentType("application/json")
           .content("{\"username\":\"student01\",\"password\":\"wrong\"}")).andExpect(status().isUnauthorized());
        assertEquals(before+1,count("select count(*) from sys_operation_log where event='LOGIN' and result='DENIED'"));
    }

    @Test void crossDepartmentOperationsDenied() throws Exception{
        String academic=token("academic01");
        // 教务处只能看到本部门 DOC-13、DOC-02，看不到图书馆 DOC-03
        mvc.perform(get("/api/v1/documents").header("Authorization",academic)).andExpect(status().isOk())
           .andExpect(jsonPath("$.length()").value(2))
           .andExpect(jsonPath("$[0].code").value("DOC-13"))
           .andExpect(jsonPath("$[1].code").value("DOC-02"));
        // 越权维护图书馆资料 -> 403 且审计拒绝
        int before=count("select count(*) from sys_operation_log where event='DOCUMENT' and result='DENIED'");
        mvc.perform(post("/api/v1/documents/DOC-03/demo").contentType("application/json")
           .content("{\"action\":\"draft\",\"note\":\"demo\",\"version\":1}").header("Authorization",academic))
           .andExpect(status().isForbidden());
        assertEquals(before+1,count("select count(*) from sys_operation_log where event='DOCUMENT' and result='DENIED'"));
        // 图书馆只能看到本部门 DOC-03
        mvc.perform(get("/api/v1/documents").header("Authorization",token("library01")))
           .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].code").value("DOC-03"));
    }

    @Test void studentMaintenanceDeniedAndAudited() throws Exception{
        String student=token("student01");
        int before=count("select count(*) from sys_operation_log where event='ACCESS_DENIED' and result='DENIED'");
        mvc.perform(get("/api/v1/documents").header("Authorization",student)).andExpect(status().isForbidden());
        assertEquals(before+1,count("select count(*) from sys_operation_log where event='ACCESS_DENIED' and result='DENIED'"));
    }

    @Test @Transactional void revokedPublishDeniedWithActiveSession() throws Exception{
        String auth=token("academic01");
        mvc.perform(post("/api/v1/documents/DOC-13/demo").contentType("application/json")
           .content("{\"action\":\"draft\",\"note\":\"demo\",\"version\":1}").header("Authorization",auth))
           .andExpect(status().isOk());
        db.update("update sys_data_permission set enabled=false where department_id=1 and action_code='PUBLISH'");
        mvc.perform(post("/api/v1/documents/DOC-13/demo").contentType("application/json")
           .content("{\"action\":\"publish\",\"version\":1}").header("Authorization",auth))
           .andExpect(status().isForbidden());
    }

    @Test @Transactional void disabledAccountRejected() throws Exception{
        String auth=token("student02");
        mvc.perform(get("/api/v1/auth/me").header("Authorization",auth)).andExpect(status().isOk());
        db.update("update sys_user set enabled=false where login_name='student02'");
        mvc.perform(get("/api/v1/auth/me").header("Authorization",auth)).andExpect(status().isUnauthorized());
    }

    @Test void adminSeesSummaryOnly() throws Exception{
        String admin=token("admin01");
        mvc.perform(get("/api/v1/system/status").header("Authorization",admin)).andExpect(status().isOk())
           .andExpect(jsonPath("$.users").isNumber())
           .andExpect(jsonPath("$.grants").isNumber())
           .andExpect(jsonPath("$.events").isNumber());
        mvc.perform(get("/api/v1/documents").header("Authorization",admin)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/feedback/work").header("Authorization",admin)).andExpect(status().isForbidden());
    }

    @Test void auditContainsNoCredentials() throws Exception{
        token("student01");
        mvc.perform(get("/api/v1/documents").header("Authorization",token("student01"))).andExpect(status().isForbidden());
        assertEquals(0,count("select count(*) from sys_operation_log where event like '%CampusDemo26%' or result like '%CampusDemo26%' or request_id like '%CampusDemo26%'"));
    }
}
