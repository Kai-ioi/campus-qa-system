package cn.edu.campus.qa;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class IntentTest {
    @Test void years(){
        assertEquals("2026-2027",Intent.parse("２６—２７ 学年寒假",null).slots().get("academicYear"));
        assertFalse(Intent.parse("2027年寒假",null).missing().isEmpty());
        assertTrue(Intent.parse("2026-2029寒假",null).ambiguous());
    }
    @Test void onBehalf(){
        var a=Intent.parse("我是本科生，替硕士问2026年奖助学金",null);
        assertEquals("硕士",a.slots().get("level"));assertTrue(a.missing().isEmpty());
        assertTrue(Intent.parse("国奖什么时候截止",null).missing().contains("assessmentYear"));
    }
    @Test void shift(){
        var a=Intent.parse("1 号教学楼在哪",null);
        assertTrue(a.missing().contains("zone"));
        var b=Intent.parse("北区",a);
        assertTrue(b.missing().isEmpty());
        var c=Intent.parse("硕士奖学金怎么申请",b);
        assertFalse(c.slots().containsKey("zone"));assertEquals(1,c.missing().size());
    }
}
