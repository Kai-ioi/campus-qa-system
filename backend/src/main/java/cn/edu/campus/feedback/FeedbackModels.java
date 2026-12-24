package cn.edu.campus.feedback;

import java.util.List;

/** 反馈模块对外模型，字段对齐 docs/design/openapi.json。 */
public final class FeedbackModels {
    private FeedbackModels() {}

    /** 反馈原因：INACCURATE 答案不准确 / BROKEN_LINK 原文打不开 / UNRESOLVED 没解决问题。 */
    public enum Reason { INACCURATE, BROKEN_LINK, UNRESOLVED }

    /** 处理结论：FIXED 已修正 / APPLICABLE 原答复适用 / UNVERIFIED 暂无法核实。 */
    public enum Result { FIXED, APPLICABLE, UNVERIFIED }

    /** 工单状态：UNASSIGNED 待分派 / ASSIGNED 待处理 / WORKING 处理中 / RESOLVED 已处理。 */
    public enum State { UNASSIGNED, ASSIGNED, WORKING, RESOLVED }

    public record Citation(String documentId, String versionId, String title, String publisher,
                           String scope, String locator, String url, boolean demo) {}

    public record FeedbackInput(String answerId, Reason type, String note) {}

    public record Receipt(String feedbackId, State state, Reason type, String createdAt,
                          Result conclusion, String explanation, String revisionVersionId) {}

    public record Dispatch(String feedbackId, int lockRev, Reason type, List<String> sourceHints) {}

    public record Assign(String departmentId, int lockRev) {}

    public record Assignment(String feedbackId, State state) {}

    public record Work(String feedbackId, State state, Reason type, String note, List<Citation> evidence,
                       int lockRev, Result conclusion, String explanation, String revisionVersionId,
                       String answerExcerpt) {}

    public record Start(int lockRev) {}

    public record Resolution(int lockRev, Result conclusion, String explanation, String revisionVersionId) {}
}
