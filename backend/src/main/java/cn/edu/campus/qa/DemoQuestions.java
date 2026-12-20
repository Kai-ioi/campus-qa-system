package cn.edu.campus.qa;

import cn.edu.campus.security.Accounts;
import cn.edu.campus.security.Accounts.Identity;
import cn.edu.campus.qa.DecisionService.Reply;
import cn.edu.campus.qa.CandidateSearch.Fact;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

/** Compatibility endpoints share a temporary conversation store until T13. */
@RestController
@RequestMapping("/api/v1/questions")
public class DemoQuestions {
    private final DecisionService service;
    private final Accounts accounts;
    private final Map<String,Stored> turns=new LinkedHashMap<>();
    private final Map<Key,String> requests=new HashMap<>();
    private final Set<Key> inFlight=new HashSet<>();
    DemoQuestions(DecisionService service,Accounts accounts){this.service=service;this.accounts=accounts;}

    public record Citation(String documentId,String versionId,String title,String publisher,String scope,
                           String locator,String url,boolean demo) {
        static Citation of(Fact f){
            return new Citation(f.code(),"v"+f.version(),f.title(),f.publisher(),f.scope(),f.locator(),f.url(),f.demo());
        }
    }
    public record Turn(String id,String owner,String sessionId,String question,String kind,String message,
                       String code,int version,String questionId,String answerId,List<Citation> citations,
                       List<String> requiredConditions,boolean retryable,String mode){}
    record Input(String text,String sessionId,String parentId,String recommendationId){}
    private record Key(String owner,String action,String target,String requestId){}
    private record Stored(Turn turn,Intent intent,Key key,Input input){}
    private static ResponseStatusException conflict(){return new ResponseStatusException(CONFLICT);}
    private static String uuid(){return UUID.randomUUID().toString();}
    public synchronized Turn own(String id,String user){
        var x=turns.get(id);
        if(x==null||!x.turn.owner.equals(user))throw new ResponseStatusException(NOT_FOUND);
        return x.turn;
    }
    public synchronized boolean exists(String id){return turns.containsKey(id);}
    @GetMapping("/demo")
    synchronized List<Turn> history(@AuthenticationPrincipal Identity u){
        return turns.values().stream().map(Stored::turn).filter(t->t.owner.equals(u.userId())).toList();
    }
    @DeleteMapping("/demo/{sessionId}")
    synchronized void delete(@PathVariable String sessionId,@AuthenticationPrincipal Identity u){
        boolean removed=turns.values().removeIf(x->{
            if(!x.turn.owner.equals(u.userId())||!x.turn.sessionId.equals(sessionId))return false;
            requests.remove(x.key);
            return true;
        });
        if(!removed)throw new ResponseStatusException(NOT_FOUND);
    }

    @PostMapping("/demo")
    Turn demo(@RequestBody Input input,@AuthenticationPrincipal Identity u,
              @RequestHeader(value="X-Request-Id",required=false) String requestId){
        return run(u,new Key(u.userId(),"demo","",requestId==null?uuid():requestId),input);
    }
    @PostMapping
    Turn ask(@RequestBody Input input,@AuthenticationPrincipal Identity u,@RequestHeader("X-Request-Id") String requestId){
        if(input.parentId!=null)throw new ResponseStatusException(BAD_REQUEST);
        return run(u,new Key(u.userId(),"ask","",requestId),input);
    }
    @PostMapping("/{id}/{action:supplements|cancel|retry}")
    Turn change(@PathVariable String id,@PathVariable String action,@RequestBody(required=false) Input body,
                @AuthenticationPrincipal Identity u,@RequestHeader("X-Request-Id") String requestId){
        if(action.equals("supplements")&&(body==null||body.sessionId!=null||body.parentId!=null))
            throw new ResponseStatusException(BAD_REQUEST);
        return run(u,new Key(u.userId(),action,id,requestId),action.equals("supplements")?body:
            new Input(action.equals("cancel")?"结束追问":"重试",null,null,null));
    }
    private Stored latest(String sid){
        Stored last=null;
        for(var x:turns.values())if(x.turn.sessionId.equals(sid))last=x;
        return last;
    }
    private Turn replay(Key key,Input input){
        var old=turns.get(requests.get(key));
        if(old==null)return null;
        if(!old.input.equals(input))throw conflict();
        return old.turn;
    }
    private Turn run(Identity u,Key key,Input input){
        synchronized(this){
            if(!inFlight.add(key))throw conflict();
        }
        try{return execute(u,key,input);}
        finally{synchronized(this){inFlight.remove(key);}}
    }
    private Turn execute(Identity u,Key key,Input input){
        String text=Objects.toString(input.text,"").strip();
        if(!key.requestId.matches("[A-Za-z0-9_-]{1,64}")||text.isBlank()||text.length()>400)
            throw new ResponseStatusException(BAD_REQUEST);
        String aid=uuid(),sid;
        Stored previous;
        boolean retry=key.action.equals("retry"),cancel=key.action.equals("cancel");
        synchronized(this){
            Turn replay=replay(key,input);
            if(replay!=null)return replay;
            if(!key.target.isEmpty()){
                var first=own(key.target,u.userId());
                sid=first.sessionId;
                previous=latest(sid);
                if(!previous.turn.questionId.equals(key.target)||
                    !previous.turn.kind.equals(retry?"FAILED":"CLARIFY"))throw conflict();
            }else{
                sid=input.sessionId==null?aid:own(input.sessionId,u.userId()).sessionId;
                if(input.sessionId!=null&&!sid.equals(input.sessionId))throw conflict();
                previous=latest(sid);
                if(input.parentId!=null){
                    var parent=own(input.parentId,u.userId());
                    if(previous==null||previous.turn!=parent||!parent.kind.equals("CLARIFY"))throw conflict();
                }
            }
        }
        // No lock held during retrieval or model I/O.
        Intent prior=previous==null?null:previous.intent;
        Intent intent=cancel?null:retry?prior:Intent.parse(text,prior);
        boolean same=retry||cancel||((input.parentId!=null||key.action.equals("supplements"))
            &&prior!=null&&prior.topic().equals(intent.topic()));
        String qid=same?previous.turn.questionId:aid;
        Reply reply=cancel?Reply.simple("ENDED","本次追问已结束。"):service.decide(intent);
        Fact first=reply.facts().size()==1?reply.facts().getFirst():null;
        Turn turn=new Turn(aid,u.userId(),sid,text,reply.kind(),reply.message(),first==null?"":first.code(),
            first==null?0:first.version(),qid,aid,reply.facts().stream().map(Citation::of).toList(),
            reply.missing(),reply.kind().equals("FAILED"),reply.mode());
        var current=accounts.current(u.username());
        if(current==null||!current.userId().equals(u.userId())||!current.roles().contains("STUDENT"))
            throw new ResponseStatusException(FORBIDDEN);
        synchronized(this){
            Turn replay=replay(key,input);
            if(replay!=null)return replay;
            if(latest(sid)!=previous)throw conflict();
            turns.put(aid,new Stored(turn,intent,key,input));
            requests.put(key,aid);
            return turn;
        }
    }
}
