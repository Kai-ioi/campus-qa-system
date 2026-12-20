package cn.edu.campus.qa;

import java.util.*;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import cn.edu.campus.qa.CandidateSearch.Fact;

@Service
class DecisionService {
    private final CandidateSearch search;
    private final AnswerComposer composer;
    DecisionService(CandidateSearch search,AnswerComposer composer){this.search=search;this.composer=composer;}

    record Reply(String kind,String message,List<Fact> facts,List<String> missing,String mode) {
        static Reply simple(String kind,String text){return new Reply(kind,text,List.of(),List.of(),"LOCAL");}
    }
    private static final Map<String,String> prompts=Map.ofEntries(
        Map.entry("academicYear","学年（如 2026—2027 学年）"),Map.entry("zone","区域（东区还是北区）"),
        Map.entry("assessmentYear","评定年份或学年"),Map.entry("level","学生类别（本科、硕士或博士）"),
        Map.entry("term","第一或第二学期"),Map.entry("college","所属学院"),
        Map.entry("holidayType","寒假还是暑假"),Map.entry("cohort","入学年级"),
        Map.entry("stage","新生还是在学老生"),Map.entry("confirmation","要继续咨询的事项和条件，或直接输入新问题"));
    private Reply clarify(List<String> keys){
        return new Reply("CLARIFY","请补充"+keys.stream().map(prompts::get).collect(Collectors.joining("、"))+"。",
                List.of(),keys,"LOCAL");
    }
    Reply decide(Intent q){
        if(!q.missing().isEmpty())return clarify(q.missing());
        var s=q.slots();
        switch(q.topic()){
            case "live": return Reply.simple("GUIDE","本系统未接入实时馆藏、成绩或办理进度。请在图书馆检索系统、教务系统或原办理平台查询，结果以对应系统为准。请勿提供密码。");
            case "loan": return Reply.simple("GUIDE","当前资料不足以核实借阅期限、册数或续借次数，请向图书馆服务台确认。");
            case "outside": return Reply.simple("GUIDE","已超出主校区地图覆盖范围。请向目标校区咨询，暂未核实该校区的地图入口。");
            case "classes":
                if("1".equals(s.get("term"))&&!s.containsKey("stage"))return clarify(List.of("stage"));
                break;
            case "registration":
                if(!s.containsKey("level"))return clarify(List.of("level"));
                if(!s.containsKey("stage"))return clarify(List.of("stage"));
                break;
            case "card":
                if(s.containsKey("group")||s.containsKey("level")&&!"本科".equals(s.get("level")) ||
                        s.containsKey("college")&&!"人文与传媒学院".equals(s.get("college")))
                    return Reply.simple("UNKNOWN","暂未核实适用于该人群的学生证补办流程，请咨询所在学院。");
                break;
            case "": return Reply.simple("UNKNOWN","未识别到支持的校园事务，请说明要查询的事项。");
        }
        try {
            var facts=search.find(q);
            for(int attempt=0;attempt<2;attempt++){
                if(facts.isEmpty())return Reply.simple("UNKNOWN","暂未找到适用且可核实的资料，请向相关部门确认。");
                if(facts.stream().map(Fact::text).distinct().limit(2).count()>1){
                    String diff=facts.stream().map(f->f.key()+"《"+f.title()+"》："+f.text()).collect(Collectors.joining("；"));
                    return new Reply("CONFLICT","资料存在冲突，请向发布部门核实。"+diff,facts,List.of(),"LOCAL");
                }
                Fact fact=facts.getFirst();
                if(q.topic().equals("card")||q.topic().equals("award")&&(s.containsKey("award")||s.containsKey("detail"))){
                    String msg=q.topic().equals("card")?fact.text():"不能从现有资料确认该奖项或截止日期，请核对通知原文。";
                    return new Reply("GUIDE",msg,List.of(fact),List.of(),"LOCAL");
                }
                var result=composer.compose(fact);
                var current=search.find(q);
                if(!current.equals(facts)){facts=current;continue;}
                if(result.mode().equals("FAILED"))return Reply.simple("FAILED",result.text());
                return new Reply("ANSWER",result.text(),List.of(fact),List.of(),result.mode());
            }
            return Reply.simple("FAILED","资料正在更新，请稍后重试。");
        }catch(RuntimeException e){
            return Reply.simple("FAILED","检索服务暂不可用，请稍后重试。");
        }
    }
}
