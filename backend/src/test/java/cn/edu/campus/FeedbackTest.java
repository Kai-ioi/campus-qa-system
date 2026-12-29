package cn.edu.campus;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.transaction.annotation.Transactional;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 反馈模块 T25–T29 回归测试。独立内存库 feedback。 */
@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:feedback;MODE=MySQL;DATABASE_TO_LOWER=TRUE","campus.demo=true","campus.demo-password=CampusDemo26!"})
@AutoConfigureMockMvc
@Transactional
class FeedbackTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate db;
    @Autowired cn.edu.campus.qa.SessionService sessions;

    String token(String name) throws Exception{
        var response=mvc.perform(post("/api/v1/auth/login").contentType("application/json")
           .content("{\"username\":\""+name+"\",\"password\":\"CampusDemo26!\"}"))
           .andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer "+mapper.readTree(response.getContentAsByteArray()).get("accessToken").asText();
    }
    long insert(String sql,Object... args){
        KeyHolder holder=new GeneratedKeyHolder();
        db.update(con->{PreparedStatement ps=con.prepareStatement(sql,Statement.RETURN_GENERATED_KEYS);
            for(int i=0;i<args.length;i++)ps.setObject(i+1,args[i]);return ps;},holder);
        java.util.Map<String,Object> keys=holder.getKeys();
        if(keys!=null) for(var e:keys.entrySet())
            if("id".equalsIgnoreCase(e.getKey())&&e.getValue() instanceof Number n) return n.longValue();
        throw new IllegalStateException("no generated id");
    }
    /** 直接构造一条答复（含可选引用）并返回 answerId。 */
    long insertAnswer(String loginName,String docCode){
        long uid=db.queryForObject("select id from sys_user where login_name=?",Long.class,loginName);
        long sid=insert("insert into qa_session(user_id,expires_at,last_active_at) values(?,?,current_timestamp)",
            uid,Timestamp.from(Instant.now().plus(30,ChronoUnit.DAYS)));
        long qid=insert("insert into qa_question(session_id,text,state,request_id) values(?,?,'ANSWER',?)",
            sid,"什么时候放寒假？",UUID.randomUUID().toString());
        long aid=insert("insert into qa_answer(question_id,turn_no,request_id,kind,retryable,body) values(?,1,?,'ANSWER',false,?)",
            qid,UUID.randomUUID().toString(),"寒假为 2027-01-18 至 2027-02-19。");
        if(docCode!=null){
            String snapshot="{\"documentId\":\""+docCode+"\",\"versionId\":\"v1\",\"title\":\"校历\",\"publisher\":\"教务处\","
                +"\"scope\":\"2026—2027 学年\",\"locator\":\"寒假\",\"url\":\"/api/v1/evidence/DOC-13\",\"demo\":true}";
            db.update("insert into qa_citation(answer_id,version_id,locator,display_snapshot) values(?,?,?,?)",
                aid,docCode+"@v1","寒假",snapshot);
        }
        return aid;
    }
    String submit(String auth,long aid,String type,String rid) throws Exception{
        var r=mvc.perform(post("/api/v1/feedback").header("Authorization",auth).header("X-Request-Id",rid)
            .contentType("application/json").content("{\"answerId\":\""+aid+"\",\"type\":\""+type+"\"}"))
            .andExpect(status().isOk()).andReturn().getResponse();
        return mapper.readTree(r.getContentAsByteArray()).get("feedbackId").asText();
    }

    @Test void submitAutoAssignAndList() throws Exception{
        long aid=insertAnswer("student01","DOC-13");
        String student=token("student01");
        String fid=submit(student,aid,"BROKEN_LINK","f1");
        // 有引用 -> 自动分派到教务处(dept 1)
        mvc.perform(get("/api/v1/feedback/mine").header("Authorization",student))
           .andExpect(jsonPath("$[0].feedbackId").value(fid))
           .andExpect(jsonPath("$[0].state").value("ASSIGNED"))
           .andExpect(jsonPath("$[0].type").value("BROKEN_LINK"));
        // 教务处工作台可见，证据为 DOC-13
        mvc.perform(get("/api/v1/feedback/work").header("Authorization",token("academic01")))
           .andExpect(jsonPath("$[0].feedbackId").value(fid))
           .andExpect(jsonPath("$[0].evidence[0].documentId").value("DOC-13"));
        // 图书馆工作台不可见
        mvc.perform(get("/api/v1/feedback/work").header("Authorization",token("library01")))
           .andExpect(jsonPath("$.length()").value(0));
    }

    @Test void duplicateAndMixedDepartments() throws Exception {
        long aid=insertAnswer("student01","DOC-13");
        db.update("""
            insert into qa_citation(answer_id,version_id,locator,display_snapshot)
            select answer_id,'DOC-03@v1',locator,replace(display_snapshot,'DOC-13','DOC-03')
            from qa_citation where answer_id=?
            """,aid);
        String student=token("student01");
        String id=submit(student,aid,"UNRESOLVED","mixed1");
        org.junit.jupiter.api.Assertions.assertEquals(id,submit(student,aid,"UNRESOLVED","mixed2"));
        mvc.perform(get("/api/v1/feedback/unassigned").header("Authorization",token("coordinator01")))
            .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].feedbackId").value(id));
    }

    @Test void expiredSessionPurgesFeedback() throws Exception {
        long aid=insertAnswer("student01",null);
        String student=token("student01");
        submit(student,aid,"UNRESOLVED","expired1");
        db.update("update qa_session set expires_at=current_timestamp-1 where id in (select session_id from feedback_ticket where answer_id=?)",aid);
        mvc.perform(get("/api/v1/feedback/mine").header("Authorization",student)).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/v1/feedback/unassigned").header("Authorization",token("coordinator01"))).andExpect(jsonPath("$.length()").value(0));
        sessions.cleanupExpired();
        org.junit.jupiter.api.Assertions.assertEquals(0,db.queryForObject("select count(*) from feedback_ticket where answer_id=?",Integer.class,aid));
    }

    @Test void submitNoCitationUnassigned() throws Exception{
        long aid=insertAnswer("student01",null);
        String fid=submit(token("student01"),aid,"UNRESOLVED","f2");
        mvc.perform(get("/api/v1/feedback/unassigned").header("Authorization",token("coordinator01")))
           .andExpect(jsonPath("$[0].feedbackId").value(fid))
           .andExpect(jsonPath("$[0].sourceHints[0]").value("无引用"));
    }

    @Test void cannotFeedbackOthersAnswer() throws Exception{
        long aid=insertAnswer("student01","DOC-13");
        mvc.perform(post("/api/v1/feedback").header("Authorization",token("student02")).header("X-Request-Id","f3")
           .contentType("application/json").content("{\"answerId\":\""+aid+"\",\"type\":\"BROKEN_LINK\"}"))
           .andExpect(status().isNotFound());
    }

    @Test void assignAndProcessFlow() throws Exception{
        long aid=insertAnswer("student01",null);
        String student=token("student01");
        String fid=submit(student,aid,"INACCURATE","f4");
        // 协调员分派到图书馆(dept 2)
        mvc.perform(post("/api/v1/feedback/"+fid+"/assign").header("Authorization",token("coordinator01")).header("X-Request-Id","f5")
           .contentType("application/json").content("{\"departmentId\":\"2\",\"lockRev\":0}"))
           .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("ASSIGNED"));
        // 图书馆受理
        mvc.perform(post("/api/v1/feedback/"+fid+"/start").header("Authorization",token("library01")).header("X-Request-Id","f6")
           .contentType("application/json").content("{\"lockRev\":1}"))
           .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("WORKING"));
        // 教务处不能处理图书馆的反馈
        mvc.perform(post("/api/v1/feedback/"+fid+"/resolve").header("Authorization",token("academic01")).header("X-Request-Id","f7")
           .contentType("application/json").content("{\"lockRev\":2,\"conclusion\":\"FIXED\",\"explanation\":\"已修正\"}"))
           .andExpect(status().isForbidden());
        // 图书馆结案
        mvc.perform(post("/api/v1/feedback/"+fid+"/resolve").header("Authorization",token("library01")).header("X-Request-Id","f8")
           .contentType("application/json").content("{\"lockRev\":2,\"conclusion\":\"FIXED\",\"explanation\":\"已修正\"}"))
           .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("RESOLVED"))
           .andExpect(jsonPath("$.conclusion").value("FIXED"));
        // 学生可回看结论
        mvc.perform(get("/api/v1/feedback/mine").header("Authorization",student))
           .andExpect(jsonPath("$[0].conclusion").value("FIXED"));
    }

    @Test void resolveConflictKeepsWorking() throws Exception{
        long aid=insertAnswer("student01","DOC-13"); // 自动分派 dept 1
        String fid=submit(token("student01"),aid,"BROKEN_LINK","f9");
        mvc.perform(post("/api/v1/feedback/"+fid+"/start").header("Authorization",token("academic01")).header("X-Request-Id","f10")
           .contentType("application/json").content("{\"lockRev\":0}"))
           .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("WORKING"));
        // 错误 lockRev -> 409，状态保持处理中
        mvc.perform(post("/api/v1/feedback/"+fid+"/resolve").header("Authorization",token("academic01")).header("X-Request-Id","f11")
           .contentType("application/json").content("{\"lockRev\":0,\"conclusion\":\"UNVERIFIED\",\"explanation\":\"暂无法核实\"}"))
           .andExpect(status().isConflict());
        mvc.perform(get("/api/v1/feedback/work").header("Authorization",token("academic01")))
           .andExpect(jsonPath("$[0].state").value("WORKING"));
    }

    @Test void sessionDeleteHidesFeedback() throws Exception{
        long aid=insertAnswer("student01","DOC-13");
        String student=token("student01");
        submit(student,aid,"BROKEN_LINK","f12");
        long sid=db.queryForObject("select q.session_id from qa_answer a join qa_question q on q.id=a.question_id where a.id=?",Long.class,aid);
        mvc.perform(delete("/api/v1/sessions/"+sid).header("Authorization",student).header("X-Request-Id","f13"))
           .andExpect(status().isNoContent());
        // 删除后学生端、部门端均不可见
        mvc.perform(get("/api/v1/feedback/mine").header("Authorization",student)).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/v1/feedback/work").header("Authorization",token("academic01"))).andExpect(jsonPath("$.length()").value(0));
    }
}
