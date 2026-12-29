package cn.edu.campus.session;

import com.fasterxml.jackson.databind.*;
import java.util.*;
import java.util.concurrent.*;
import cn.edu.campus.qa.SessionService;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.junit.jupiter.api.Test;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:session;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
        "campus.demo=true","campus.demo-password=CampusDemo26!","MODEL_ENABLED=false"})
@AutoConfigureMockMvc
class SessionTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired SessionService sessions;
    @Autowired JdbcTemplate db;

    private String token(String name) throws Exception{
        var r=mvc.perform(post("/api/v1/auth/login").contentType("application/json")
            .content(mapper.writeValueAsBytes(Map.of("username",name,"password","CampusDemo26!"))))
            .andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer "+mapper.readTree(r.getContentAsByteArray()).get("accessToken").asText();
    }

    private JsonNode ask(String token,String key,Object body,int status) throws Exception{
        var r=mvc.perform(post("/api/v1/questions").header("Authorization",token)
            .header("X-Request-Id",key).contentType("application/json").content(mapper.writeValueAsBytes(body)))
            .andExpect(status().is(status)).andReturn().getResponse();
        return mapper.readTree(r.getContentAsByteArray());
    }

    @Test void historyLifecycle() throws Exception{
        String a=token("student01"),b=token("student02");
        var q=ask(a,"q1",Map.of("text","什么时候放寒假"),200);
        String sid=q.path("sessionId").asText();
        assertFalse(sid.isEmpty());

        mvc.perform(get("/api/v1/sessions").header("Authorization",a))
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].sessionId").value(sid));
        mvc.perform(get("/api/v1/sessions").header("Authorization",b))
            .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/v1/sessions/"+sid).header("Authorization",a))
            .andExpect(jsonPath("$.session.sessionId").value(sid))
            .andExpect(jsonPath("$.turns.length()").value(1))
            .andExpect(jsonPath("$.turns[0].answers[0].kind").value("CLARIFY"));
        mvc.perform(get("/api/v1/sessions/"+sid).header("Authorization",b)).andExpect(status().isNotFound());

        mvc.perform(delete("/api/v1/sessions/"+sid).header("Authorization",a).header("X-Request-Id","del1")).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/sessions").header("Authorization",a)).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/v1/sessions/"+sid).header("Authorization",a)).andExpect(status().isNotFound());
        ask(a,"q1",Map.of("text","什么时候放寒假"),404);
    }

    @Test void recommendations() throws Exception{
        String a=token("student01");
        mvc.perform(get("/api/v1/recommendations").header("Authorization",a))
            .andExpect(jsonPath("$.length()").value(4))
            .andExpect(jsonPath("$[0].question").isNotEmpty());
    }

    @Test void expiredCleanup() throws Exception{
        String a=token("student01");
        var q=ask(a,"cleanup",Map.of("text","什么时候放寒假"),200);
        long sid=Long.parseLong(q.path("sessionId").asText());
        db.update("update qa_session set expires_at = current_timestamp - 1 where id=?",sid);
        sessions.cleanupExpired();
        mvc.perform(get("/api/v1/sessions").header("Authorization",a)).andExpect(jsonPath("$.length()").value(0));
    }

    @Test void concurrentSameRequestId() throws Exception{
        String a=token("student01");
        byte[] body=mapper.writeValueAsBytes(Map.of("text","什么时候放寒假"));
        int n=8;
        ExecutorService pool=Executors.newFixedThreadPool(n);
        try{
            List<Future<Integer>> futures=new ArrayList<>();
            for(int i=0;i<n;i++){
                futures.add(pool.submit(()->{
                    var r=mvc.perform(post("/api/v1/questions").header("Authorization",a)
                        .header("X-Request-Id","concurrent").contentType("application/json").content(body))
                        .andReturn().getResponse();
                    return r.getStatus();
                }));
            }
            Set<Integer> statuses=new HashSet<>();
            for(var f:futures)statuses.add(f.get(30,TimeUnit.SECONDS));
            assertTrue(statuses.contains(200),"至少一个请求应成功，实际状态: "+statuses);
            assertFalse(statuses.contains(500),"并发同 X-Request-Id 不应出现 500，实际状态: "+statuses);
            for(int s:statuses)assertTrue(s==200||s==409,"状态应为 200/409，实际: "+statuses);
        }finally{
            pool.shutdown();
        }
    }

    @Test void deleteRequiresRequestId() throws Exception{
        String a=token("student03");
        var q=ask(a,"del-req",Map.of("text","什么时候放寒假"),200);
        String sid=q.path("sessionId").asText();
        // 缺少 X-Request-Id → 400
        mvc.perform(delete("/api/v1/sessions/"+sid).header("Authorization",a)).andExpect(status().isBadRequest());
        // 携带合法 X-Request-Id → 204 删除成功
        mvc.perform(delete("/api/v1/sessions/"+sid).header("Authorization",a).header("X-Request-Id","del-ok"))
            .andExpect(status().isNoContent());
        // 删除后列表为空
        mvc.perform(get("/api/v1/sessions").header("Authorization",a)).andExpect(jsonPath("$.length()").value(0));
    }
}
