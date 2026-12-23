package cn.edu.campus.qa;

import com.fasterxml.jackson.databind.*;
import java.util.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:qa;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
        "campus.demo=true","campus.demo-password=CampusDemo26!","MODEL_ENABLED=false"})
@AutoConfigureMockMvc
class QuestionsTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired DecisionService service;
    @Autowired JdbcTemplate jdbc;
    private String token(String name) throws Exception{
        var r=mvc.perform(post("/api/v1/auth/login").contentType("application/json")
            .content(mapper.writeValueAsBytes(Map.of("username",name,"password","CampusDemo26!"))))
            .andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer "+mapper.readTree(r.getContentAsByteArray()).get("accessToken").asText();
    }
    private JsonNode send(String token,String path,String key,Object body,int status) throws Exception{
        var r=mvc.perform(post("/api/v1/questions"+path).header("Authorization",token)
            .header("X-Request-Id",key).contentType("application/json").content(mapper.writeValueAsBytes(body)))
            .andExpect(status().is(status)).andReturn().getResponse();
        return mapper.readTree(r.getContentAsByteArray());
    }
    @Test void lifecycle() throws Exception{
        String a=token("student01"),b=token("student02");
        var ask=Map.of("text","什么时候放寒假");
        var first=send(a,"","new",ask,200);
        assertEquals("CLARIFY",first.path("kind").asText());
        assertEquals("academicYear",first.at("/requiredConditions/0").asText());
        assertEquals(first,send(a,"","new",ask,200));
        send(a,"","new",Map.of("text","教务处电话"),409);
        String id=first.path("questionId").asText(),sid=first.path("sessionId").asText(),url="/"+id+"/supplements";
        var body=Map.of("text","26—27 学年");
        send(b,url,"a",body,404);
        var ans=send(a,url,"supplement",body,200);
        assertEquals(id,ans.path("questionId").asText());
        assertNotEquals(first.path("answerId"),ans.path("answerId"));
        assertEquals("DOC-13",ans.at("/citations/0/documentId").asText());
        assertEquals(ans,send(a,url,"supplement",body,200));
        send(a,url,"late",body,409);
        send(a,"/"+id+"/retry","r",Map.of(),409);
        var next=send(a,"","next",Map.of("sessionId",sid,"text","那第二学期几号上课"),200);
        assertTrue(next.path("message").asText().contains("2 月 22 日"));
        var shifted=send(a,"","shift",Map.of("sessionId",sid,"text","硕士奖学金怎么申请"),200);
        assertEquals("assessmentYear",shifted.at("/requiredConditions/0").asText());
        var stop=send(a,"/"+shifted.path("questionId").asText()+"/cancel","end",Map.of(),200);
        assertEquals("ENDED",stop.path("kind").asText());
        mvc.perform(delete("/api/v1/sessions/"+sid).header("Authorization",a).header("X-Request-Id","del1")).andExpect(status().isNoContent());
        send(a,url,"supplement",body,404);
        send(token("academic01"),"","denied",ask,403);
    }

    @Test void supplementRestoresWinterPriorAcrossTurns() throws Exception{
        String a=token("student01");
        var q1=send(a,"","w1q",Map.of("text","什么时候放寒假"),200);
        assertEquals("CLARIFY",q1.path("kind").asText());
        String sid=q1.path("sessionId").asText();
        var q2=send(a,"","w2q",Map.of("sessionId",sid,"text","什么时候放寒假"),200);
        assertEquals("CLARIFY",q2.path("kind").asText());
        assertNotEquals(q1.path("questionId").asText(),q2.path("questionId").asText());
        var ans=send(a,"/"+q2.path("questionId").asText()+"/supplements","w1s",Map.of("text","2026—2027 学年"),200);
        assertEquals("ANSWER",ans.path("kind").asText());
        assertEquals("DOC-13",ans.at("/citations/0/documentId").asText());
        assertEquals(sid,ans.path("sessionId").asText());
    }

    @Test void supplementRestoresBuildingZoneAcrossTurns() throws Exception{
        String a=token("student01");
        var q1=send(a,"","b1q",Map.of("text","1号教学楼在哪"),200);
        assertEquals("CLARIFY",q1.path("kind").asText());
        assertEquals("zone",q1.at("/requiredConditions/0").asText());
        String sid=q1.path("sessionId").asText();
        var q2=send(a,"","b2q",Map.of("sessionId",sid,"text","1号教学楼在哪"),200);
        assertEquals("CLARIFY",q2.path("kind").asText());
        var ans=send(a,"/"+q2.path("questionId").asText()+"/supplements","b1s",Map.of("text","东区"),200);
        assertEquals("ANSWER",ans.path("kind").asText());
        assertEquals("AC04-EAST",ans.at("/citations/0/documentId").asText());
    }

    @Test void supplementDifferentTopicCreatesNewQuestion() throws Exception{
        String a=token("student01");
        var q1=send(a,"","d1q",Map.of("text","什么时候放寒假"),200);
        assertEquals("CLARIFY",q1.path("kind").asText());
        String sid=q1.path("sessionId").asText();
        var ans=send(a,"/"+q1.path("questionId").asText()+"/supplements","d1s",Map.of("text","图书馆的基本介绍"),200);
        assertNotEquals(q1.path("questionId").asText(),ans.path("questionId").asText());
        assertEquals(sid,ans.path("sessionId").asText());
        assertEquals("ANSWER",ans.path("kind").asText());
        assertEquals("DOC-03",ans.at("/citations/0/documentId").asText());
    }

    @Test void retryRestoresPriorWhenQuestionIdDiffers() throws Exception{
        String a=token("student01");
        var q1=send(a,"","r1q",Map.of("text","什么时候放寒假"),200);
        String sid=q1.path("sessionId").asText();
        var q2=send(a,"","r2q",Map.of("sessionId",sid,"text","什么时候放寒假"),200);
        assertEquals("CLARIFY",q2.path("kind").asText());
        assertNotEquals(q1.path("questionId").asLong(),q2.path("questionId").asLong());
        var sup=send(a,"/"+q2.path("questionId").asText()+"/supplements","r2s",Map.of("text","2026—2027 学年"),200);
        assertEquals("ANSWER",sup.path("kind").asText());
        // 人为把最新答复标记为 FAILED，构造失败重试场景，验证 retry 能按会话恢复上一轮意图。
        jdbc.update("update qa_answer set kind='FAILED' where id=?",sup.path("answerId").asLong());
        var retried=send(a,"/"+q2.path("questionId").asText()+"/retry","r2r",Map.of(),200);
        assertEquals("ANSWER",retried.path("kind").asText());
        assertEquals("DOC-13",retried.at("/citations/0/documentId").asText());
    }

    @Test void ambiguousBuildingRequiresEvidence(){
        var first=Intent.parse("1号教学楼在哪",null);
        assertEquals(List.of("zone"),service.decide(first).missing());
        var north=Intent.parse("北区",first);
        var answer=service.decide(north);
        assertEquals("ANSWER",answer.kind());
        assertTrue(answer.message().contains("模拟数据") && !answer.message().contains("东区"));
        assertEquals("AC04-NORTH",answer.facts().getFirst().code());
        var rows=List.of("东区","北区").stream().map(z->new CandidateSearch.Fact(
            "building",z,1,"同名楼测试","项目组",z,"演示","https://www.nbu.edu.cn/","演示"+z,
            Map.of("zone",z),true,true,true,true,false,null)).toList();
        var found=new CandidateSearch(()->rows).find(north);
        assertEquals(1,found.size());assertEquals("北区",found.getFirst().scope());
    }
    @Test void correctionsAndLimits(){
        var i=Intent.parse("2025-2026学年寒假",null);
        assertEquals("UNKNOWN",service.decide(i).kind());
        assertEquals("ANSWER",service.decide(Intent.parse("改为2026-2027学年",i)).kind());
        assertEquals("CLARIFY",service.decide(Intent.parse("那这个呢",i)).kind());
        for(String text:List.of("研究生2026-2027学年第二学期最终开课计划","硕士学生证补办","图书馆开放时间","暑假哪天开始"))
            assertEquals("UNKNOWN",service.decide(Intent.parse(text,null)).kind(),text);
    }
    @ParameterizedTest
    @CsvSource({
        "2026—2027 学年的寒假是哪几天？,DOC-13,1 月 18 日",
        "26—27 学年寒假最后一天？,DOC-13,2 月 19 日",
        "2026—2027学年第二学期几号开始上课？,DOC-13,2 月 22 日",
        "2026—2027 学年第一学期老生几号上课？,DOC-13,9 月 7 日",
        "2026 级本科新生报到日期？,DOC-13,8 月 28 日",
        "风华路校区南大门在图上哪一边？,DOC-12,南侧",
        "2026—2027学年第二学期最终开课计划何时生成？,DOC-02,10:00",
        "2026—2027学年第一学期在学硕士注册要求在哪看？,DOC-10,在学硕士",
        "想看学校图书馆的基本介绍,DOC-03,介绍",
        "教务处办公电话在哪查？,DOC-07,办公电话",
        "人文与传媒学院2025—2026学年本科奖学金看哪份通知？,DOC-06,人文与传媒学院",
        "我是本科生，替硕士问2026年奖助学金,DOC-08,硕士"
    })
    void facts(String text,String code,String snippet){
        var reply=service.decide(Intent.parse(text,null));
        assertEquals("ANSWER",reply.kind());
        assertEquals(code,reply.facts().getFirst().code());
        assertTrue(reply.message().contains(snippet));
    }
}
