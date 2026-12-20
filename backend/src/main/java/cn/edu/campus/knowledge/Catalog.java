package cn.edu.campus.knowledge;

import cn.edu.campus.security.Accounts;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
public class Catalog {
    private final JdbcTemplate db;
    private final Accounts accounts;
    private final Map<String,Integer> revisions=new ConcurrentHashMap<>();
    private final Map<String,String> drafts=new ConcurrentHashMap<>();
    private final Set<String> disabled=ConcurrentHashMap.newKeySet();
    private final Map<String,List<String>> logs=new ConcurrentHashMap<>();
    Catalog(JdbcTemplate db, Accounts a){this.db=db;accounts=a;}

    public int version(String code){return revisions.getOrDefault(code,1);}
    public boolean available(String code){return !disabled.contains(code);}
    public List<String> allowed(String uid,String action){
        return db.queryForList("""
            select distinct d.code from demo_catalog d join sys_data_permission p
             on d.department_id=p.department_id and d.category_id=p.category_id
             join sys_department s on p.department_id=s.id
             where p.user_id=? and p.enabled and s.enabled and p.action_code=?
            """,String.class,Long.valueOf(uid),action);
    }
    @GetMapping("/documents")
    synchronized List<Map<String,Object>> list(@AuthenticationPrincipal Accounts.Identity u){
        var allowed=allowed(u.userId(),"READ");
        var rows=db.queryForList("select code,title,scope_label from demo_catalog order by code desc");
        rows.removeIf(d->!allowed.contains(d.get("code")));
        for(var d:rows){
            var code=d.get("code").toString();
            d.put("version",version(code)); d.put("active",available(code)); d.put("draft",drafts.getOrDefault(code,""));
            d.put("logs",List.copyOf(logs.getOrDefault(code,List.of())));
        }
        return rows;
    }
    public record Edit(String action,String note,int version) {}
    @PostMapping("/documents/{code}/demo")
    synchronized Object update(@AuthenticationPrincipal Accounts.Identity u,@PathVariable String code,@RequestBody Edit edit,HttpServletRequest req){
        var reqId=req.getAttribute("trace").toString();
        if(!allowed(u.userId(),"PUBLISH").contains(code)||!allowed(u.userId(),"READ").contains(code)){
            accounts.audit(u,"DOCUMENT","DENIED",reqId);
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if(version(code)!=edit.version())throw new ResponseStatusException(HttpStatus.CONFLICT);
        String note=Objects.toString(edit.note(),"").trim();
        if(note.length()>180||edit.action()==null)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String entry;
        switch(edit.action()){
            case "draft" -> {
                if(note.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
                drafts.put(code,note); entry="保存修订草稿";
            }
            case "fail" -> throw new ResponseStatusException(HttpStatus.CONFLICT);
            case "publish" -> {
                if(drafts.remove(code)==null)throw new ResponseStatusException(HttpStatus.CONFLICT);
                revisions.put(code,version(code)+1);disabled.remove(code);entry="发布修订版";
            }
            case "disable" -> {
                if(note.isEmpty())throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
                disabled.add(code);entry="停用资料";
            }
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        logs.computeIfAbsent(code,k->new ArrayList<>()).addFirst(u.username()+" · "+entry+" · v"+version(code));
        accounts.audit(u,"DOCUMENT_"+edit.action(),"OK",reqId);
        return list(u);
    }
    @GetMapping(value="/evidence/{code}",produces=MediaType.IMAGE_JPEG_VALUE)
    ClassPathResource image(@PathVariable String code){
        return new ClassPathResource("evidence/"+switch(code){
            case "DOC-13" -> "2026-2027学年校历.jpg";
            case "DOC-12" -> "主校区校园地图.jpg";
            default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        });
    }
}
