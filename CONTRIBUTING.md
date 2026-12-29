# 开发协作指南

[任务表](docs/stage3/任务表.md) · [全部 Issues](https://github.com/Kai-ioi/campus-qa-system/issues) · [接口现状](docs/stage2/接口及交接.md) · [验收矩阵](docs/design/开发准备与验收矩阵.md)

## 第一次开发

```bash
git clone -b develop https://github.com/Kai-ioi/campus-qa-system.git
cd campus-qa-system
python scripts/verify.py
```

需要 JDK 21、Maven 3.9、Node 22、Python 3.10+ 和联网依赖源。开发启动见 README。核对 .work/verify-*/verification.json，若失败查看同一目录最后一个日志。不要上传整个工作目录。

## 一个任务一次 PR

先在 Issue 确认负责人、前置接口和复核人。下面以 T10 为例，已有仓库先确认工作区干净。

```bash
git switch develop
git pull --ff-only origin develop
git switch -c feature/t10
# 修改完成后
python scripts/verify.py
git add frontend/src/views/chat
git diff --cached --check
git diff --cached
git commit -m "feat(chat): 完成 T10 消息交互"
git push -u origin feature/t10
```

按实际修改精确暂存。无写权限的成员可先在个人 fork 的 develop 基础上开发，向小组仓库 develop 发 PR。机密配置、数据目录、个人信息、模型密钥和完整对话留在本机。

## 交接顺序

| 模块 | 首项 | 先交给谁 | 复核重点 |
|---|---|---|---|
| 问答 | T05 | 给学生端追问字段和返回示例，与资料端约定检索条件 | 学生端核对多轮切题、资料端核对适用性 |
| 学生端 | T10 | 给反馈端约定会话、答复 ID 与删除事件 | 问答端核对返回类型，反馈端核对清理 |
| 资料 | T17，同时先约定 T23 | 给问答端资料编号、版本、适用范围与引用接口 | 问答端核对版本替代和历史引用 |
| 反馈与系统 | T24，同时准备 T31 | 给全组账号权限样例与验收记录格式 | 资料端核对权限，学生端核对本人数据 |

公共路径、接口、权限与迁移变更在 Issue 先协调。保留旧迁移，新增迁移先约定唯一序号。业务 PR 目标为 develop，正式验收后由组长将 develop 合入 main。PR 写 Refs #实际编号，核对 CI 与其他成员的复核意见，通过后合并。因目标分支为 develop，合并后回到 Issue 手动核对并关闭。失败重新打开并关联修复分支。以上为协作约定，是否强制执行以仓库设置为准。
