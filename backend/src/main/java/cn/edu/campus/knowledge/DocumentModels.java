package cn.edu.campus.knowledge;

import java.util.List;
import java.util.Map;

/** 资料管理模块的对外模型与内部存储结构。 */
public final class DocumentModels {
    private DocumentModels() {}

    /** 适用范围。scopeId 由服务端生成；supersededByScopeIds 只读。 */
    public record ScopeView(String scopeId, String campus, String college, String studentType,
                            String grade, String term, String validFrom, String validUntil,
                            List<String> supersededByScopeIds) {}

    /** 关键条目。factId、scopeId 由服务端生成；scopeIndex 为录入时对 scopes 数组的下标（缺省 0）。 */
    public record FactEntry(String factId, String topic, String scope, String locator, String text,
                            Map<String, String> conditions, Integer scopeIndex, String scopeId) {}

    /** 草稿/资料内容。facts 与 scopes 可为空数组，发布前必须补齐。 */
    public record Draft(String title, String categoryId, String departmentId, String publisher,
                        String summary, String sourceUrl, String attachmentKey, String officialDate,
                        String checkedAt, List<FactEntry> facts, List<ScopeView> scopes, boolean demo) {}

    /** 版本视图。documentId 为资料编号，versionId 为版本稳定标识。 */
    public record Version(String documentId, String versionId, int versionNo, String state,
                          Draft document, int lockRev, String publishedAt, String collectedAt) {}

    public record Edit(int lockRev, Draft draft) {}
    public record Check(int lockRev, String reason) {}
    public record Replacement(String oldScopeId, String newScopeId) {}
    public record Publish(int lockRev, List<Replacement> replacements, boolean verified) {}
    public record Start(int lockRev) {}
    public record LogEntry(String actor, String action, String timestamp, String note) {}

    /** facts_json 的内部存储条目。 */
    public record FactRow(String topic, String scope, String locator, String text,
                          Map<String, String> conditions, boolean standard, long scopeId) {}
}
