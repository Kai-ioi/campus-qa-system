package cn.edu.campus.qa;

import com.fasterxml.jackson.databind.*;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.LongAdder;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
class AnswerComposer {
    private final Environment env;
    private final ObjectMapper json;
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
        .followRedirects(HttpClient.Redirect.NEVER).build();
    private LocalDate date;
    private int count;
    private final LongAdder failures=new LongAdder();

    AnswerComposer(Environment env,ObjectMapper json){this.env=env;this.json=json;}

    private synchronized boolean reserve(){
        var now=LocalDate.now(ZoneId.of("Asia/Shanghai"));
        if(!now.equals(date)){date=now;count=0;}
        if(count>=env.getProperty("MODEL_DAILY_LIMIT",Integer.class,0))return false;
        count++;return true;
    }

    record Result(String text,String mode){}
    Result compose(CandidateSearch.Fact fact){
        if(!env.getProperty("MODEL_ENABLED",Boolean.class,false))return new Result(fact.text(),"LOCAL");
        try {
            URI base=URI.create(env.getRequiredProperty("MODEL_BASE_URL"));
            boolean local="http".equals(base.getScheme())&&"127.0.0.1".equals(base.getHost());
            if((!local&&!"https".equals(base.getScheme()))||base.getHost()==null||base.getUserInfo()!=null
                    ||base.getQuery()!=null||base.getFragment()!=null)throw new IllegalArgumentException();
            String key=env.getRequiredProperty("MODEL_API_KEY");
            String model=env.getRequiredProperty("MODEL_NAME");
            int ms=env.getProperty("MODEL_TIMEOUT_MS",Integer.class,15000);
            if(key.isBlank()||model.isBlank()||ms<1||ms>30000||!reserve())throw new IllegalStateException();
            // No student input, account, history, or attachment is sent.
            String body=json.writeValueAsString(Map.of("model",model,"temperature",0,"messages",List.of(
                Map.of("role","system","content","只可选用给定事实。仅返回 JSON {\"selected\":[\"F1\"],\"style\":\"DIRECT\"}。style 也可为 SOURCE。"),
                Map.of("role","user","content",json.writeValueAsString(Map.of("topic",fact.topic(),"F1",fact.text()))))));
            var req=HttpRequest.newBuilder(URI.create(base.toString().replaceFirst("/+$","")+"/chat/completions"))
                .header("Authorization","Bearer "+key).header("Content-Type","application/json")
                .timeout(Duration.ofMillis(ms)).POST(HttpRequest.BodyPublishers.ofString(body)).build();
            var response=client.send(req,HttpResponse.BodyHandlers.ofString());
            if(response.statusCode()!=200)throw new IllegalStateException();
            String content=json.readTree(response.body()).at("/choices/0/message/content").asText();
            var plan=json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).readTree(content);
            if(plan.size()!=2||!json.createArrayNode().add("F1").equals(plan.path("selected")))
                throw new IllegalArgumentException();
            String prefix=switch(plan.path("style").asText()){
                case "DIRECT" -> "";
                case "SOURCE" -> "根据《"+fact.title()+"》，";
                default -> throw new IllegalArgumentException();
            };
            return new Result(prefix+fact.text(),"MODEL");
        }catch(Exception failure){
            if(failure instanceof InterruptedException)Thread.currentThread().interrupt();
            failures.increment();
            if(fact.standard())return new Result(fact.text(),"STANDARD");
            return new Result("答复服务暂不可用，请稍后重试。","FAILED");
        }
    }
}
