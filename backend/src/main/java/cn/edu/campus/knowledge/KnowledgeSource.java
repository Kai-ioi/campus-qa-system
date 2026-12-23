package cn.edu.campus.knowledge;

import cn.edu.campus.qa.CandidateSearch;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 向问答引擎提供已发布、已核对、未被替代的资料条目（T23）。
 * 取代原先从 course-facts.json 直接读取的 CourseSource，改为从正式版本表检索。
 */
@Component
@Profile("!external-knowledge")
public class KnowledgeSource implements CandidateSearch.Source {
    private final KnowledgeService knowledge;

    KnowledgeSource(KnowledgeService knowledge) {
        this.knowledge = knowledge;
    }

    @Override
    public List<CandidateSearch.Fact> snapshot() {
        return knowledge.publishedFacts();
    }
}
