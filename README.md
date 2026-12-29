# 系统二 · 校园事务问答系统

宁波大学软件工程课程项目。学生可以查询校历、地图和教学通知，补充条件后查看依据与原图。部门维护员可以修订资料、处理反馈。历史会话保留每次答复当时的引用版本。

[验收台账与实测结果](docs/stage4/验收台账.md) · [自动构建和演示包](https://github.com/Kai-ioi/campus-qa-system/actions/workflows/check.yml) · [任务与分工](docs/stage3/任务表.md) · [权限与审计](docs/stage4/权限与审计对照.md) · [开发指南](CONTRIBUTING.md)

## 快速体验

1. 登录 GitHub，打开上方「自动构建和演示包」，选择最新一次成功的集成检查，在 **Artifacts** 下载 **campus-qa-demo** 并完整解压。压缩包保留 30 天，也可以按下文从源码构建。
2. 使用 Java 21。Windows 双击包内的 `start-demo.cmd`，其他平台在解压目录执行 `java -jar campus-qa-0.1.0.jar`。看到 `Started CampusApplication` 后打开 <http://127.0.0.1:8080/>。端口已占用时在启动命令末尾加 `--server.port=8090`。
3. 选择演示身份。新建本机演示库的初始密码为 `CampusDemo26!`。刷新页面后重新登录。请勿输入真实校园账号、证件或密码，服务仅供本机使用。按 Ctrl+C 停止。

### 建议检查顺序

| 登录账号 | 操作 | 预期结果 |
|---|---|---|
| `student01` | 手动输入「什么时候放寒假？」再补「2026—2027 学年」 | 首轮询问学年，补充后返回 2027 年 1 月 18 日至 2 月 19 日。可查看项目组提供的校历原图并提交反馈 |
| `academic01` | 在「反馈处理」受理，在「资料管理」查看 DOC-13，另建修订草稿，保留附件和条目，核对后发布 | 版本与日志新增记录，可在反馈处理页关联修订并提交结论 |
| `student01` | 在「历史会话」继续咨询并比较新旧引用，在「我的反馈」核对结果。另问「一本书能借多久？」并反馈 | 旧答复保留原版本，新答复使用新版本。缺少借阅规则时给出咨询指引 |
| `coordinator01` → `library01` | 将无引用的借阅反馈分派给图书馆，图书馆受理，选择「暂无法核实」并填写说明 | 学生可查看结论，图书馆无权编辑教务处资料 |
| `student02`、`student03` | 查看各自的历史会话，试问「主校区南门在哪里？」 | 看不到其他学生的记录，可核对地图南侧的南大门标注 |
| `admin01` | 打开运行概览 | 仅展示账号、授权和审计统计 |

## 四人分工与合并记录

| GitHub 账号 | 工作范围 | 已合入 develop 的 PR |
|---|---|---|
| Kai-ioi | T05–T09 问答引擎、条件识别、检索、引用与异常处理 | [#29](https://github.com/Kai-ioi/campus-qa-system/pull/29)、[#30](https://github.com/Kai-ioi/campus-qa-system/pull/30)、[#31](https://github.com/Kai-ioi/campus-qa-system/pull/31)、[#32](https://github.com/Kai-ioi/campus-qa-system/pull/32)、[#33](https://github.com/Kai-ioi/campus-qa-system/pull/33) |
| gsaim | T10–T16 学生问答、历史会话、到期清理和推荐 | [#34](https://github.com/Kai-ioi/campus-qa-system/pull/34)、[#39](https://github.com/Kai-ioi/campus-qa-system/pull/39) |
| wnx66 | T17–T23 资料草稿、版本发布、范围替代和知识库访问 | [#35](https://github.com/Kai-ioi/campus-qa-system/pull/35)、[#40](https://github.com/Kai-ioi/campus-qa-system/pull/40) |
| wwwa350 | T24–T31 账号授权、审计、反馈分派和验收台账 | [#36](https://github.com/Kai-ioi/campus-qa-system/pull/36)、[#37](https://github.com/Kai-ioi/campus-qa-system/pull/37)、[#38](https://github.com/Kai-ioi/campus-qa-system/pull/38) |

T01–T04 为[公共工程基线](https://github.com/Kai-ioi/campus-qa-system/commit/b079cacfccfa63603b73d78bf749286fa825cf51)。表中按 PR 发起账号归属，保留原始提交历史。日常开发使用 `develop`，课程检查使用 `main`。验收状态逐项见台账。

## 从源码运行

准备 JDK 21、Maven 3.9、Node.js 22、npm、Python 3.10+。首次构建需要能访问 npm 和 Maven 仓库。从仓库根目录执行以下命令。

```sh
cd frontend
npm ci
npm run build
cd ../backend
mvn clean package
java -jar target/campus-qa-0.1.0.jar
```

先构建前端，Maven 再把页面和两张原图打入同一个 JAR。开发时可在 `backend` 运行 `mvn spring-boot:run`，在 `frontend` 执行 `npm ci` 和 `npm run dev`，访问 <http://127.0.0.1:5173/>。Vite 默认将 `/api` 转发到 8080。

### 一键复测

在仓库根目录运行 `python scripts/verify.py`。脚本在独立目录安装锁定依赖、执行 Vue 类型检查和构建、运行后端测试、验证打包结果，并使用临时 H2 数据库两次启动 JAR。终端输出每项结果，报告位于 `.work/verify-*/verification.json`。已准备 `.work/npm` 和 `.work/m2` 的环境可加 `--offline`。

## 实现范围

- Vue 3、TypeScript、Vite 与 Spring Boot 3、Spring Security、JDBC、Flyway、H2。默认使用工作目录下的 `data/` 保存账号、会话、资料、反馈与审计。重启保留数据。删除或到期的会话立即退出查询，后台定时清理关联记录。
- 默认按主题和适用条件检索已发布的课程条目，展示选中的原文片段和依据。校历和地图由项目组提供，同名教学楼为消歧样例。外部模型默认关闭，成绩、实时馆藏和办理进度只提供查询指引。配置见 [.env.example](.env.example) 和[问答说明](docs/stage4/问答引擎联调.md)。
- [OpenAPI](docs/design/openapi.json) 和[第二阶段交接](docs/stage2/接口及交接.md)保留设计及历史记录。当前实现以控制器和[打包检查](scripts/smoke.py)为准。工程沿用 `0.1.0` 文件名，旧标签 `v0.1.0` 对应早期框架。
