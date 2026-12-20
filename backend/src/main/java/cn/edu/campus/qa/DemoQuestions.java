package cn.edu.campus.qa;

import cn.edu.campus.knowledge.Catalog;
import cn.edu.campus.security.Accounts.Identity;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Fixed fixtures only. Replace with DecisionService and persistent session storage in stage four. */
@RestController
@RequestMapping("/api/v1")
public class DemoQuestions {
    private final Catalog catalog;
    private final Map<String,Turn> turns=new LinkedHashMap<>();
    public DemoQuestions(Catalog catalog){this.catalog=catalog;}
    public record Turn(String id,String owner,String sessionId,String question,String kind,String message,String code,int version){}
    record Input(String text,String sessionId,String parentId){}
    public synchronized Turn own(String id,String user){
        Turn t=turns.get(id);
        if(t==null||!t.owner().equals(user))throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return t;
    }
    public synchronized boolean exists(String id){return turns.containsKey(id);}
    @GetMapping("/questions/demo")
    synchronized List<Turn> history(@AuthenticationPrincipal Identity u){
        return turns.values().stream().filter(t->t.owner().equals(u.userId())).toList();
    }
    @DeleteMapping("/questions/demo/{sessionId}")
    synchronized void delete(@PathVariable String sessionId,@AuthenticationPrincipal Identity u){
        if(!turns.values().removeIf(t->t.owner().equals(u.userId())&&t.sessionId().equals(sessionId)))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
    @PostMapping("/questions/demo")
    synchronized Turn ask(@RequestBody Input input,@AuthenticationPrincipal Identity u){
        String text=Objects.toString(input.text(),"").strip();
        if(text.isEmpty()||text.length()>400) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String id=UUID.randomUUID().toString();
        String sid=input.sessionId()==null?id:own(input.sessionId(),u.userId()).sessionId();
        if(input.parentId()!=null){
            var parent=own(input.parentId(),u.userId());
            if(!parent.sessionId().equals(sid)||!parent.kind().equals("CLARIFY"))throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        String kind="UNKNOWN",message="演示资料暂不支持这个问题。请尝试校历、南门、借阅期限或个人成绩。",code="";
        if(text.contains("南门")||text.contains("南大门")){
            code="DOC-12";kind="ANSWER";message="主校区南大门位于校园地图南侧，可在原图下方看到“宁波大学南大门”标注。";
        }else if(text.contains("借")||text.contains("馆藏")){
            message="暂未核实具体借阅期限或实时馆藏。请通过图书馆官方服务查询。";kind="GUIDE";
        }else if(text.contains("成绩")){
            message="系统未接入个人成绩数据，请登录学校教务系统查询。";kind="GUIDE";
        }else if(text.contains("寒假")||text.contains("放假")||input.parentId()!=null){
            if(!text.matches(".*20[0-9]{2}.*")){kind="CLARIFY";message="你想查询哪个学年的寒假？";}
            else if(text.matches(".*2026[—–至 -]+2027.*")&&catalog.available("DOC-13")){
                code="DOC-13";kind="ANSWER";message="2026—2027 学年寒假为 2027 年 1 月 18 日至 2 月 19 日。";
            }else message="未找到该学年可用的校历资料，暂时无法确认。";
        }
        Turn turn=new Turn(id,u.userId(),sid,text,kind,message,code,code.isBlank()?0:catalog.version(code));
        turns.put(id,turn);return turn;
    }
}
