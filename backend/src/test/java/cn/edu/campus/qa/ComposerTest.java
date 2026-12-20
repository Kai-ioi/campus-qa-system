package cn.edu.campus.qa;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class ComposerTest {
    @Test void constrainedModel() throws Exception {
        var mapper=new ObjectMapper();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var plan=new AtomicReference<>("{\"selected\":[\"F1\"],\"style\":\"SOURCE\"}");
        var calls=new AtomicInteger();
        var input=new AtomicReference<String>();
        server.createContext("/v1/chat/completions",x->{
            calls.incrementAndGet();input.set(new String(x.getRequestBody().readAllBytes()));
            byte[] result=mapper.writeValueAsBytes(Map.of("choices",List.of(Map.of("message",Map.of("content",plan.get())))));
            x.sendResponseHeaders(200,result.length);
            try(var out=x.getResponseBody()){out.write(result);}
        });
        server.start();
        try{
            var env=new MockEnvironment().withProperty("MODEL_BASE_URL","http://127.0.0.1:"+server.getAddress().getPort()+"/v1")
                .withProperty("MODEL_ENABLED","true").withProperty("MODEL_NAME","test")
                .withProperty("MODEL_API_KEY","local-test").withProperty("MODEL_DAILY_LIMIT","3");
            var c=new AnswerComposer(env,mapper);
            var f=SearchTest.row(1,Map.of("level","private-value"),true,true,true,null);
            assertEquals("根据《资料》，日期1",c.compose(f).text());
            assertFalse(input.get().contains("private-value"));
            plan.set("{\"selected\":[\"F1\"],\"style\":\"DIRECT\",\"date\":\"wrong\"}");
            assertEquals("FAILED",c.compose(f).mode());
            plan.set("{\"selected\":[\"F2\"],\"style\":\"DIRECT\"}");
            assertEquals("FAILED",c.compose(f).mode());
            assertEquals("FAILED",c.compose(f).mode());
            assertEquals(3,calls.get());
        }finally{server.stop(0);}
    }
}
