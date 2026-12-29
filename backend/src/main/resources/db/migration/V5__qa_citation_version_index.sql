-- 补齐数据库设计.md 中 qa_citation 的 version_id 索引（V4 遗漏，仅新增索引）。
create index ix_citation_version on qa_citation(version_id);
