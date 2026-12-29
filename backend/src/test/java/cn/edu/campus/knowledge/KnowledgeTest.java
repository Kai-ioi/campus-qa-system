package cn.edu.campus.knowledge;

import cn.edu.campus.security.Accounts;
import cn.edu.campus.security.Accounts.Identity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static cn.edu.campus.knowledge.DocumentModels.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:knowledge;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
        "campus.demo=true","campus.demo-password=CampusDemo26!"})
class KnowledgeTest {
    @Autowired KnowledgeService service;
    @Autowired Accounts accounts;

    private Identity academic() { return accounts.current("academic01"); }
    private Identity library() { return accounts.current("library01"); }
    private Identity student() { return accounts.current("student01"); }

    private Draft draft(String title, String topic, String text, String dept, String college,
                        List<FactEntry> facts, List<ScopeView> scopes) {
        return new Draft(title, dept, dept, "教务处", null, "https://www.nbu.edu.cn/test.htm", null, null, null,
                facts, scopes, false);
    }
    private ScopeView scope(String college) {
        return new ScopeView(null, "", college, "", "", "", null, null, null);
    }
    private FactEntry fact(String topic, String text, Map<String,String> conditions, int scopeIndex) {
        return new FactEntry(null, topic, "测试范围", "首行", text, conditions, scopeIndex, null);
    }

    @Test void permissionIsolation() {
        assertFalse(service.listDocuments(academic()).isEmpty());
        // 图书馆账号只能看到本部门 DOC-03
        var lib = service.listDocuments(library());
        assertEquals(1, lib.size());
        assertEquals("DOC-03", lib.get(0).documentId());
        // 学生无 READ 权限，服务层不返回任何资料
        assertTrue(service.listDocuments(student()).isEmpty());
        // 跨部门创建被拒绝
        var d = draft("x", "phone", "x", "2", "", List.of(fact("phone","x",Map.of(),0)), List.of(scope("")));
        assertThrows(ResponseStatusException.class, () -> service.createDocument(academic(), d, "req"));
    }

    @Test void createPublishAndLockRev() {
        var d = draft("失物招领", "phone", "捡到物品可到后勤服务大厅登记。", "1", "",
                List.of(fact("phone", "捡到物品可到后勤服务大厅登记。", Map.of(), 0)), List.of(scope("")));
        var v1 = service.createDocument(academic(), d, "req");
        assertEquals("DRAFT", v1.state());
        // 发布前未进入已发布事实
        assertTrue(service.publishedFacts().stream().noneMatch(f -> f.code().equals(v1.documentId())));
        // 缺少核验勾选无法发布
        assertThrows(ResponseStatusException.class, () -> service.publish(academic(), v1.versionId(), new Publish(0, List.of(), false), "req"));
        // 错误 lockRev 返回冲突
        assertThrows(ResponseStatusException.class, () -> service.publish(academic(), v1.versionId(), new Publish(1, List.of(), true), "req"));
        // 正常发布
        var published = service.publish(academic(), v1.versionId(), new Publish(0, List.of(), true), "req");
        assertEquals("PUBLISHED", published.state());
        assertTrue(service.publishedFacts().stream().anyMatch(f -> f.code().equals(v1.documentId()) && f.text().contains("登记")));
        // 草稿不可重复发布
        assertThrows(ResponseStatusException.class, () -> service.publish(academic(), v1.versionId(), new Publish(published.lockRev(), List.of(), true), "req"));
    }

    @Test void fullReplacementKeepsHistoryThenDisable() {
        var v1 = service.createDocument(academic(), draft("校历演示", "winter", "寒假 1 月 18 日至 2 月 19 日。", "1", "",
                List.of(fact("winter", "寒假 1 月 18 日至 2 月 19 日。", Map.of("academicYear","2026-2027"), 0)), List.of(scope(""))), "req");
        var pub = service.publish(academic(), v1.versionId(), new Publish(0, List.of(), true), "req");
        var v2 = service.revise(academic(), v1.versionId(), new Start(pub.lockRev()), "req");
        var edited = service.updateDraft(academic(), v2.versionId(), new Edit(v2.lockRev(),
                draft("校历演示", "winter", "寒假 1 月 20 日至 2 月 19 日。", "1", "",
                        List.of(fact("winter", "寒假 1 月 20 日至 2 月 19 日。", Map.of("academicYear","2026-2027"), 0)), List.of(scope("")))), "req");
        String oldScope = pub.document().scopes().get(0).scopeId();
        String newScope = edited.document().scopes().get(0).scopeId();
        var pub2 = service.publish(academic(), edited.versionId(), new Publish(edited.lockRev(), List.of(new Replacement(oldScope, newScope)), true), "req");
        assertEquals(2, pub2.versionNo());
        // v2 生效，v1 被替代
        var winter = service.publishedFacts().stream().filter(f -> f.code().equals(v1.documentId())).toList();
        assertEquals(1, winter.size());
        assertTrue(winter.get(0).text().contains("1 月 20 日"));
        // 停用 v2 后不恢复 v1
        var disabled = service.disable(academic(), pub2.versionId(), new Check(pub2.lockRev(), "停用演示"), "req");
        assertEquals("DISABLED", disabled.state());
        assertTrue(service.publishedFacts().stream().noneMatch(f -> f.code().equals(v1.documentId())));
    }

    @Test void partialReplacementKeepsUnreplacedScope() {
        // v1 覆盖甲乙两院
        var v1 = service.createDocument(academic(), draft("通知", "award", "甲学院截止 3 月 1 日。", "1", "",
                List.of(fact("award", "甲学院截止 3 月 1 日。", Map.of("college","甲学院"), 0),
                        fact("award", "乙学院截止 3 月 15 日。", Map.of("college","乙学院"), 1)),
                List.of(scope("甲学院"), scope("乙学院"))), "req");
        var pub = service.publish(academic(), v1.versionId(), new Publish(0, List.of(), true), "req");
        String oldJia = pub.document().scopes().get(0).scopeId();
        String oldYi = pub.document().scopes().get(1).scopeId();
        var v2 = service.revise(academic(), v1.versionId(), new Start(pub.lockRev()), "req");
        // v2 仅替代甲学院
        var edited = service.updateDraft(academic(), v2.versionId(), new Edit(v2.lockRev(),
                draft("通知", "award", "甲学院截止 3 月 5 日。", "1", "",
                        List.of(fact("award", "甲学院截止 3 月 5 日。", Map.of("college","甲学院"), 0)), List.of(scope("甲学院")))), "req");
        String newJia = edited.document().scopes().get(0).scopeId();
        service.publish(academic(), edited.versionId(), new Publish(edited.lockRev(), List.of(new Replacement(oldJia, newJia)), true), "req");
        // 甲引用新版，乙仍引用旧版
        var facts = service.publishedFacts().stream().filter(f -> f.code().equals(v1.documentId())).toList();
        var jia = facts.stream().filter(f -> "甲学院".equals(f.conditions().get("college"))).findFirst().orElseThrow();
        var yi = facts.stream().filter(f -> "乙学院".equals(f.conditions().get("college"))).findFirst().orElseThrow();
        assertEquals(2, jia.version());
        assertTrue(jia.text().contains("3 月 5 日"));
        assertEquals(1, yi.version());
        assertTrue(yi.text().contains("3 月 15 日"));
        // 旧甲范围未被恢复
        assertTrue(facts.stream().noneMatch(f -> "甲学院".equals(f.conditions().get("college")) && f.version() == 1));
    }

    @Test void scopeLimitsAnswersAndExpiredFactsAreExcluded() {
        var target = new ScopeView(null,"主校区","甲学院","硕士生","2026级","2026—2027学年第二学期",null,null,null);
        var expired = new ScopeView(null,null,"乙学院",null,null,null,null,"2000-01-01",null);
        var v=service.createDocument(academic(),draft("范围测试","lostFound","测试","1","",
                List.of(fact("lostFound","有效",Map.of(),0),fact("lostFound","过期",Map.of(),1)),List.of(target,expired)),"scope");
        service.publish(academic(),v.versionId(),new Publish(0,List.of(),true),"pub");
        var facts=service.publishedFacts().stream().filter(f->f.code().equals(v.documentId())).toList();
        assertEquals(1,facts.size());
        assertEquals(Map.of("campus","主校区","college","甲学院","level","硕士","cohort","2026","academicYear","2026-2027","term","2"),
                facts.getFirst().conditions());
    }

    @Test void draftValidation() {
        var u = academic();
        var scopes = List.of(scope(""));
        // 缺少标题
        var noTitle = new Draft("", "1", "1", "教务处", null, "https://www.nbu.edu.cn/a", null, null, null, List.of(), scopes, false);
        assertReason(assertThrows(ResponseStatusException.class, () -> service.createDocument(u, noTitle, "req")), "标题");
        // 缺少原发布部门
        var noPublisher = new Draft("标题", "1", "1", "", null, "https://www.nbu.edu.cn/a", null, null, null, List.of(), scopes, false);
        assertReason(assertThrows(ResponseStatusException.class, () -> service.createDocument(u, noPublisher, "req")), "发布部门");
        // 原文链接格式错误
        var badUrl = new Draft("标题", "1", "1", "教务处", null, "not-a-url", null, null, null, List.of(), scopes, false);
        assertReason(assertThrows(ResponseStatusException.class, () -> service.createDocument(u, badUrl, "req")), "链接");
        // 条目文本为空
        var emptyText = new Draft("标题", "1", "1", "教务处", null, "https://www.nbu.edu.cn/a", null, null, null,
                List.of(fact("phone", "", Map.of(), 0)), scopes, false);
        assertReason(assertThrows(ResponseStatusException.class, () -> service.createDocument(u, emptyText, "req")), "条目文本");
        // 主题为空
        var emptyTopic = new Draft("标题", "1", "1", "教务处", null, "https://www.nbu.edu.cn/a", null, null, null,
                List.of(fact("", "文本", Map.of(), 0)), scopes, false);
        assertReason(assertThrows(ResponseStatusException.class, () -> service.createDocument(u, emptyTopic, "req")), "主题");
        // 空条目数组允许保存草稿
        var emptyFacts = new Draft("标题", "1", "1", "教务处", null, "https://www.nbu.edu.cn/a", null, null, null, List.of(), scopes, false);
        assertEquals("DRAFT", service.createDocument(u, emptyFacts, "req").state());
        // 正确链接 + 中文主题不影响后端 topic 标识（后端只存英文 topic）
        var ok = new Draft("标题", "1", "1", "教务处", null, "https://www.nbu.edu.cn/ok.htm", null, null, null,
                List.of(fact("winter", "寒假安排文本", Map.of(), 0)), scopes, false);
        var created = service.createDocument(u, ok, "req");
        var published = service.publish(u, created.versionId(), new Publish(created.lockRev(), List.of(), true), "req");
        assertTrue(service.publishedFacts().stream()
                .anyMatch(f -> f.code().equals(created.documentId()) && "winter".equals(f.topic()) && f.text().contains("寒假安排文本")));
    }

    private void assertReason(ResponseStatusException e, String keyword) {
        assertEquals(HttpStatus.BAD_REQUEST, e.getStatusCode());
        assertNotNull(e.getReason());
        assertTrue(e.getReason().contains(keyword), e.getReason());
    }
}
