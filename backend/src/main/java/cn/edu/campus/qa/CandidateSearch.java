package cn.edu.campus.qa;

import cn.edu.campus.knowledge.Catalog;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** T23 supplies one snapshot per query, including published replacement history. */
@Component
public class CandidateSearch {
    public record Fact(String topic,String code,int version,String title,String publisher,
            String scope,String locator,String url,String text,Map<String,String> conditions,
            boolean demo,boolean published,boolean verified,boolean active,boolean standard,String replaces) {
        boolean matches(Intent q) {
            if(!topic.equals(q.topic()))return false;
            if("plan".equals(topic)&&(q.slots().containsKey("group")||
                    Set.of("硕士","博士").contains(q.slots().getOrDefault("level",""))))return false;
            return conditions.entrySet().stream()
                .allMatch(e->e.getValue().equals(q.slots().get(e.getKey())));
        }
        String key(){return code+"@"+version;}
        Fact revision(int v,boolean enabled){
            return new Fact(topic,code,v,title,publisher,scope,locator,url,text,conditions,demo,
                published,verified,enabled,standard && v==version,replaces);
        }
    }
    @FunctionalInterface public interface Source { List<Fact> snapshot(); }
    private final Source source;
    CandidateSearch(Source source){this.source=source;}
    List<Fact> find(Intent q){
        var related=source.snapshot().stream().filter(f->f.published()&&f.matches(q)).toList();
        // A retired successor still supersedes the old version within its own scope.
        Set<String> replaced=new HashSet<>();
        for(var f:related)if(f.replaces()!=null)replaced.add(f.replaces());
        return related.stream().filter(f->f.active()&&f.verified()&&!replaced.contains(f.key()))
            .filter(f->!f.text().isBlank()&&!f.locator().isBlank()&&!f.title().isBlank()&&!f.publisher().isBlank())
            .filter(f->(f.demo()&&f.code().startsWith("AC04-")&&f.url().equals(
                "https://github.com/Kai-ioi/campus-qa-system/blob/55e28463b104b1b5ccb0c173c55f6c4ef00b3438/docs/design/开发准备与验收矩阵.md")) || f.url().matches("https://([a-zA-Z0-9-]+[.])*nbu[.]edu[.]cn/.*|/api/v1/evidence/DOC-1[23]"))
            .sorted(Comparator.comparing(Fact::key)).toList();
    }
}

@Component
@org.springframework.context.annotation.Profile("!external-knowledge")
class CourseSource implements CandidateSearch.Source {
    private final Catalog catalog;
    private final List<CandidateSearch.Fact> facts;
    CourseSource(Catalog catalog,ObjectMapper mapper) throws IOException {
        this.catalog=catalog;
        try(var in=new ClassPathResource("qa/course-facts.json").getInputStream()){
            facts=List.of(mapper.readValue(in,CandidateSearch.Fact[].class));
        }
    }
    public List<CandidateSearch.Fact> snapshot(){
        synchronized(catalog){
            return facts.stream().map(f->f.revision(catalog.version(f.code()),catalog.available(f.code()))).toList();
        }
    }
}
