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
    private String draftJson(String deptId){
        return "{\"title\":\"测试资料\",\"categoryId\":\""+deptId+"\",\"departmentId\":\""+deptId+"\","
            + "\"publisher\":\"教务处\",\"sourceUrl\":\"https://www.nbu.edu.cn/test.htm\","
            + "\"facts\":[{\"topic\":\"phone\",\"scope\":\"测试\",\"locator\":\"首行\",\"text\":\"测试条目\",\"conditions\":{}}],"
            + "\"scopes\":[{\"campus\":\"\",\"college\":\"\",\"studentType\":\"\",\"grade\":\"\",\"term\":\"\"}],\"demo\":false}";
    }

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
        // 教务处能看到本部门资料，但看不到图书馆 DOC-03
        mvc.perform(get("/api/v1/documents").header("Authorization",academic)).andExpect(status().isOk())
           .andExpect(jsonPath("$[0].documentId").exists())
           .andExpect(jsonPath("$[?(@.documentId=='DOC-03')]").isEmpty());
        // 越权向图书馆部门录入资料 -> 403 且审计拒绝
        int before=count("select count(*) from sys_operation_log where event='ACCESS_DENIED' and result='DENIED'");
        mvc.perform(post("/api/v1/documents").header("Authorization",academic).header("X-Request-Id","xa1")
           .contentType("application/json").content(draftJson("2")))
           .andExpect(status().isForbidden());
        assertEquals(before+1,count("select count(*) from sys_operation_log where event='ACCESS_DENIED' and result='DENIED'"));
        // 图书馆只能看到本部门 DOC-03
        mvc.perform(get("/api/v1/documents").header("Authorization",token("library01")))
           .andExpect(jsonPath("$.length()").value(1))
           .andExpect(jsonPath("$[0].documentId").value("DOC-03"));
    }

    @Test void studentMaintenanceDeniedAndAudited() throws Exception{
        String student=token("student01");
        int before=count("select count(*) from sys_operation_log where event='ACCESS_DENIED' and result='DENIED'");
        mvc.perform(get("/api/v1/documents").header("Authorization",student)).andExpect(status().isForbidden());
        assertEquals(before+1,count("select count(*) from sys_operation_log where event='ACCESS_DENIED' and result='DENIED'"));
    }

    @Test @Transactional void revokedPublishDeniedWithActiveSession() throws Exception{
        String auth=token("academic01");
        var created=mvc.perform(post("/api/v1/documents").header("Authorization",auth).header("X-Request-Id","r1")
            .contentType("application/json").content(draftJson("1")))
            .andExpect(status().isOk()).andReturn().getResponse();
        String v1=mapper.readTree(created.getContentAsByteArray()).get("versionId").asText();
        mvc.perform(post("/api/v1/versions/"+v1+"/publish").header("Authorization",auth).header("X-Request-Id","r2")
            .contentType("application/json").content("{\"lockRev\":0,\"replacements\":[],\"verified\":true}"))
            .andExpect(status().isOk());
        var second=mvc.perform(post("/api/v1/documents").header("Authorization",auth).header("X-Request-Id","r3")
            .contentType("application/json").content(draftJson("1")))
            .andExpect(status().isOk()).andReturn().getResponse();
        String v2=mapper.readTree(second.getContentAsByteArray()).get("versionId").asText();
        db.update("update sys_data_permission set enabled=false where department_id=1 and action_code='PUBLISH'");
        mvc.perform(post("/api/v1/versions/"+v2+"/publish").header("Authorization",auth).header("X-Request-Id","r4")
            .contentType("application/json").content("{\"lockRev\":0,\"replacements\":[],\"verified\":true}"))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/versions/"+v2).header("Authorization",auth))
            .andExpect(jsonPath("$.state").value("DRAFT"));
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
