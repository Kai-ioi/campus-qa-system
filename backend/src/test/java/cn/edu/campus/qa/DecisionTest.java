package cn.edu.campus.qa;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.mock.env.MockEnvironment;
import com.fasterxml.jackson.databind.ObjectMapper;

class DecisionTest {
    private final Intent q=Intent.parse("2026年硕士奖学金",null);
    private final CandidateSearch.Fact a=SearchTest.row(1,Map.of(),true,true,true,null);
    private final CandidateSearch.Fact b=SearchTest.row(2,Map.of(),true,true,true,null);
    private final AnswerComposer local=new AnswerComposer(new MockEnvironment(),new ObjectMapper());
    private DecisionService service(CandidateSearch.Source source){return new DecisionService(new CandidateSearch(source),local);}
    @Test void conflict(){
        var r=service(()->List.of(b,a)).decide(q);
        assertEquals("CONFLICT",r.kind());assertEquals(2,r.facts().size());
        assertTrue(r.message().contains("日期1")&&r.message().contains("日期2"));
    }
    @Test void failureAndMissing(){
        assertEquals("FAILED",service(()->{throw new IllegalStateException();}).decide(q).kind());
        assertEquals("UNKNOWN",service(List::of).decide(q).kind());
        for(String x:List.of("图书馆能借多久","我的成绩","补办申请审批到哪","梅山校区南门在哪"))
            assertEquals("GUIDE",service(List::of).decide(Intent.parse(x,null)).kind());
    }
    @Test void versionRace(){
        var i=new AtomicInteger();
        assertEquals("日期2",service(()->List.of(i.getAndIncrement()==0?a:b)).decide(q).message());
        assertEquals("FAILED",service(()->List.of(i.getAndIncrement()%2==0?a:b)).decide(q).kind());
    }
    @Test void fallbackBoundToVersion(){
        var c=new AnswerComposer(new MockEnvironment().withProperty("MODEL_ENABLED","true"),new ObjectMapper());
        var f=new CandidateSearch.Fact("award","TEST",1,"奖学金","部门","范围","位置","https://www.nbu.edu.cn/a",
                "已核对",Map.of(),true,true,true,true,true,null);
        assertEquals("STANDARD",c.compose(f).mode());
        assertEquals("FAILED",c.compose(f.revision(2,true)).mode());
    }
}
