package cn.edu.campus.feedback;

import cn.edu.campus.qa.SessionService;
import cn.edu.campus.knowledge.KnowledgeService;
import cn.edu.campus.security.Accounts.Identity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import java.util.*;

@RestController
@RequestMapping("/api/v1/feedback")
class DemoFeedback {
    private final SessionService questions;
    private final KnowledgeService catalog;
    private final Map<String,Ticket> tickets=new LinkedHashMap<>();
    DemoFeedback(SessionService questions,KnowledgeService catalog){this.questions=questions;this.catalog=catalog;}
    record Create(String answerId,String type){}
    record Change(String value){}
    record Ticket(String id,String owner,String answerId,String type,String source,String department,String status,String result){}
    private Ticket find(String id){
        var t=tickets.get(id);
        if(t==null||!questions.answerExists(t.answerId())) throw new ResponseStatusException(NOT_FOUND);
        return t;
    }
    private boolean canHandle(Identity u,Ticket t){
        return catalog.allowed(u.userId(),"FEEDBACK").contains(t.department().equals("1")?"DOC-13":"DOC-03") && !t.department().isEmpty();
    }
    @PostMapping
    synchronized Ticket submit(@AuthenticationPrincipal Identity u,@RequestBody Create input){
        var a=questions.answerOf(input.answerId(),u.userId());
        if(input.type()==null||!List.of("原文打不开","答案不准确","没解决问题").contains(input.type()))throw new ResponseStatusException(BAD_REQUEST);
        String dept=a.code().equals("DOC-13")?"1":"";
        var t=new Ticket(UUID.randomUUID().toString(),u.userId(),a.id(),input.type(),
            a.code().isBlank()?"无引用":a.code()+" · v"+a.version(),dept,dept.isEmpty()?"待分派":"待处理","");
        tickets.put(t.id(),t);return t;
    }
    @GetMapping("/mine")
    synchronized Object mine(@AuthenticationPrincipal Identity u){
        return tickets.values().stream().filter(t->t.owner().equals(u.userId())&&questions.answerExists(t.answerId())).toList();
    }
    @GetMapping("/unassigned")
    synchronized Object pending(){
        return tickets.values().stream().filter(t->t.department().isEmpty()&&questions.answerExists(t.answerId()))
            .map(t->Map.of("id",t.id(),"type",t.type(),"source",t.source(),"status",t.status())).toList();
    }
    @PostMapping("/{id}/assign")
    synchronized void assign(@PathVariable String id,@RequestBody Change c){
        var t=find(id);
        if(!t.department().isEmpty())throw new ResponseStatusException(CONFLICT);
        if(!"1".equals(c.value())&&!"2".equals(c.value()))throw new ResponseStatusException(BAD_REQUEST);
        tickets.put(id,new Ticket(id,t.owner(),t.answerId(),t.type(),t.source(),c.value(),"待处理",""));
    }
    @GetMapping("/work")
    synchronized Object work(@AuthenticationPrincipal Identity u){
        return tickets.values().stream().filter(t->canHandle(u,t)&&questions.answerExists(t.answerId()))
            .map(t->Map.of("id",t.id(),"type",t.type(),"source",t.source(),"status",t.status(),"result",t.result())).toList();
    }
    @PostMapping("/{id}/{action:start|resolve}")
    synchronized void process(@AuthenticationPrincipal Identity u,@PathVariable String id,@PathVariable String action,@RequestBody Change c){
        var t=find(id);
        if(!canHandle(u,t))throw new ResponseStatusException(FORBIDDEN);
        boolean start=action.equals("start");
        if(!t.status().equals(start?"待处理":"处理中"))throw new ResponseStatusException(CONFLICT);
        String result=start?"":Objects.toString(c.value(),"").trim();
        if(!start&&(result.isEmpty()||result.length()>240)) throw new ResponseStatusException(BAD_REQUEST);
        tickets.put(id,new Ticket(id,t.owner(),t.answerId(),t.type(),t.source(),t.department(),start?"处理中":"已处理",result));
    }
}
