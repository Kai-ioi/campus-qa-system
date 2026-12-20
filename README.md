# campus-qa-system · 校园事务问答系统

宁波大学软件工程课程项目。第二阶段框架基线 **v0.1.0**。本机演示服务仅监听 127.0.0.1，不要转发到公网或输入个人敏感数据。

## 小组开发入口

从 **develop** 拉取工程。先看[四个模块的任务表](docs/stage3/任务表.md)和[首次运行、分支与 PR 操作](CONTRIBUTING.md)。[查看当前 Issues](https://github.com/Kai-ioi/campus-qa-system/issues)。

## 体验系统

使用演示压缩包时，先完整解压，安装 Java 21。Windows 双击 start-demo.cmd，其他环境在解压目录执行 `java -jar campus-qa-0.1.0.jar`。看到 Started CampusApplication 后打开 <http://127.0.0.1:8080/>。保持终端运行，Ctrl+C 停止。若端口冲突，可在 PowerShell 设置 `$env:PORT='8090'` 再启动，对应访问 8090。

演示默认密码为 `CampusDemo26!`，仅适用于第一次创建的本地演示库。刷新后需重新登录。

| 账号 | 身份 | 能体验的功能 |
|---|---|---|
| student01、student02、student03 | 本科、硕士、博士的演示入口，共用学生角色 | 问答、追问、原图、个人历史、反馈 |
| academic01 | 教务处 | 查看校历及教学通知，草稿、发布、停用和反馈 |
| library01 | 图书馆 | 本部门资料与反馈，不能操作教务资料 |
| coordinator01 | 反馈协调员 | 分派无唯一归属的反馈 |
| admin01 | 管理员 | 查看账号、授权和审计计数，无隐含资料编辑权 |

### 建议走查

1. student01 选择“什么时候放寒假？”，补充 2026—2027 学年，核对 2027 年 1 月 18 日至 2 月 19 日和校历原图。提交反馈。
2. academic01 在反馈处理中受理。资料管理中新建修订草稿，先模拟发布失败，再核对发布。查看版本与日志并处理反馈。
3. student01 从历史会话查看原引用，发起新问题比较版本。另问“图书馆的书可以借多久？”并反馈。
4. coordinator01 将无引用反馈分派给图书馆，library01 受理并结案。学生查看结论，删除关联会话后各端不再展示该反馈。
5. 检查 admin01 只有运行概览。服务重启后演示会话重置，账号和审计保留。

## 从源码开发

工具参考为 JDK 21、Maven 3.9、Node 18.19.0 与 npm 10.2.3。建议使用随项目的锁文件。需要可用 Maven 和 npm 仓库或本地离线缓存。源码包不含依赖缓存。前后端分开启动时打开两个终端。

```powershell
# 终端一，从仓库根目录开始
cd backend
mvn spring-boot:run
```

```powershell
# 终端二，从仓库根目录开始
cd frontend
npm ci
npm run dev
```

浏览器访问 <http://127.0.0.1:5173/>，Vite 代理 /api 到 8080。需要自定义地址时设置 API_TARGET。合并构建先在 frontend 运行 npm run build，再在 backend 运行 mvn clean package。不要单独将未嵌入前端的后端 jar 作为演示包。

### 自动复测

在根目录运行 `python scripts/verify.py`（Python 3.10+），会将源码复制到独立目录，安装锁定前端依赖、类型检查、构建、执行后端测试并启动 JAR 两次。结果在 .work/verify-*/verification.json。已有本机 .work/npm 和 .work/m2 缓存时可用 `python scripts/verify.py --offline`。仅测试现有 JAR 可用 `python scripts/smoke.py backend/target/campus-qa-0.1.0.jar`。复测始终使用临时库。

## 框架边界

- Spring Boot 3.5.7、Spring Security、JWT、BCrypt、Spring JDBC、H2 文件库、Flyway。账号、角色、部门、权限、初始目录和操作审计落库。演示用户在首次启动时补齐，重启不重置已有授权。令牌默认一小时有效，保存在页面内存，未设置 JWT_SECRET 时启动时生成临时签名密钥。
- Vue 3、TypeScript、Vite、Vue Router、Element Plus 图标，使用 Vue ref 和 fetch 封装统一状态与请求。第一阶段建议的 MySQL、MyBatis-Plus、Pinia、Axios 尚未引入。H2 的 MySQL 模式不代表 MySQL 兼容性已验证。
- 固定规则问答、会话、版本操作和反馈在服务进程内模拟。新增资料为表单占位。未接入外部模型和学校系统，未实现永久历史、到期任务、备份清理、完整版本替代及全部业务规则。详见 [框架接口及交接](docs/stage2/接口及交接.md)。
- 本机 data 目录保存演示库。演示密码仅供课程试用。配置示例见 .env.example，Spring Boot 不会自动读取此文件，需设置对应环境变量。
