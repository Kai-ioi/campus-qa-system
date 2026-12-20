package cn.edu.campus.qa;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class SearchTest {
    static CandidateSearch.Fact row(int v,Map<String,String> scope,boolean published,boolean active,boolean checked,String replaces){
        return new CandidateSearch.Fact("award","TEST",v,"资料","部门","学院","首行","https://www.nbu.edu.cn/a",
            "日期"+v,scope,true,published,checked,active,false,replaces);
    }
    @Test void scopedSupersession(){
        var a=Map.of("college","甲学院");
        var original=row(1,Map.of(),true,true,true,null);
        var retired=row(2,a,true,false,true,"TEST@1");
        var drafts=row(3,Map.of(),false,true,true,"TEST@1");
        var pending=row(4,Map.of(),true,true,false,null);
        var search=new CandidateSearch(()->List.of(original,retired,drafts,pending));
        assertTrue(search.find(new Intent("award",a,false)).isEmpty());
        assertEquals(List.of(original),search.find(new Intent("award",Map.of("college","乙学院"),false)));
        var latest=row(2,a,true,true,true,"TEST@1");
        assertEquals(List.of(latest),new CandidateSearch(()->List.of(original,latest)).find(new Intent("award",a,false)));
    }
}
