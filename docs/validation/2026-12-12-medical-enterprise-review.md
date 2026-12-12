# 医疗企业视角验收报告：医疗 SaaS AI Agent 平台

> 验收对象：`http://118.195.208.210/`（平台）与 `/ent/knowledge`（企业端）
> 验收时间：2026-12-12 20:00–20:15（Asia/Shanghai）
> 验收视角：拟采购/试点该系统的医疗企业（信息科 + 医务处 + 合规/法务）
> 验收方式：线上黑盒实测 + 前端真机走查 + 源码复核 + 既有测试报告核对
> 结论性质：甲方技术尽调意见，不构成法律意见；合规结论需由律师与等保测评机构最终确认

---

## 0. 一句话结论

**作为“教学/演示/POC”很好用，作为“医疗企业生产系统”目前不可用。**

工程完成度明显高于普通 Demo（1107 个测试、全链路 trace、RBAC、HITL、可观测、文档齐全），
但存在 5 个一票否决级问题：**默认口令公开、全站无 HTTPS、未鉴权可改 Agent 配置、跨租户越权、患者数据原样送第三方大模型**。
在这 5 项修复前，不应接入任何真实患者数据，也不应放在公网。

---

## 1. 评分卡

| 维度 | 分数 | 说明 |
|---|---:|---|
| 功能闭环 | 8.0 / 10 | 登录、患者分析、知识问答、审批、随访、入库、执行记录均有闭环 |
| 工程质量 | 8.5 / 10 | 分层清晰、测试 1107 个全绿、文档/规格/运维脚本齐全 |
| 安全（身份/授权/传输） | **3.0 / 10** | 默认口令、无 TLS、未鉴权写配置、跨租户越权 |
| 医疗合规（隐私/审计/资质） | **2.0 / 10** | 无同意管理、无去标识化、审计不全、无器械资质 |
| 易用性（医护/管理员） | 7.0 / 10 | 界面干净、路径清楚；双登录、全量列表、默认 HIGH 患者拉低体验 |
| 可靠性与运维 | 5.0 / 10 | 单机无 HA、OCR 当前 401、入库曾 2h14m、无留存/删除策略 |
| 文档与可维护性 | 9.0 / 10 | 周规格、API、运维、回滚、实现日志非常完整 |

**总评：POC 级 A-，生产级 D。** 建议定位为“院内 AI 中台原型/研发验证平台”，不要对外称“可上线的医疗 SaaS”。

---

## 2. 验证方法与范围

### 2.1 做了什么

1. **线上黑盒**：未登录/登录态、admin/operator/viewer/第二租户 `doctor_b` 四种身份，覆盖平台与企业端 API。
2. **真机走查**：Edge + Playwright，1440×900，走 `/login`、`/`、`/executions`、`/approvals`、`/knowledge`、
   `/users`、`/agents/patient-analysis`、`/how-it-works`、`/ent/knowledge`；采集截图与控制台错误。
3. **真实运行**：知识库问答 1 次、患者分析 P001 1 次，记录耗时/token/引用/步骤。
4. **源码复核**：鉴权白名单、租户过滤、审批、审计、密码哈希、PII 处理、异常映射、分页。
5. **测试核对**：统计 `apps/`、`libs/` 下 216 份 surefire 报告。

### 2.2 没有做什么

- 没有上传新 PDF、没有做 OCR（避免消耗厂商额度；且线上 OCR 当前已 401）。
- 没有批准/拒绝任何真实待办，没有停用任何用户，没有删除任何数据。
- 没有做压力测试、渗透测试、灾备演练。

### 2.3 测试副作用（如实披露）

| 时间 | 动作 | 结果 | 处置 |
|---|---|---|---|
| 20:03 | 知识库问答（kb=9） | 新增执行 `c316b7e7-40df-48e5-ab4a-9c3165caae52` | 保留（审计用途） |
| 20:03 | 患者分析 P001 | 新增执行 `51350df7-4097-4277-a657-064645ba1ce3` + 记忆 `3e1ff293-aafe-4406-b26d-2bcb63c25ec3` | 保留；可协助清理 |
| 20:03 | 一次缺参请求 | 新增 FAILED 执行 `7fee3d9f-f457-4ab5-9b4d-cbc98a6a6eff` | 保留（本身是缺陷证据） |
| 20:06 | `doctor_b` 跨租户访问 kb=9 | 新增 FAILED 执行 `ad994195-6857-4665-97ec-e7f5365b2e77` | 保留（本身是缺陷证据） |
| 20:07 | 未鉴权 PUT Agent 配置（空 body） | `patient-analysis` 被置为 `enabled=false` 约 40 秒 | **已恢复 `enabled=true` 并复核** |
| 全程 | admin/doctor_b/viewer 登录若干次 | 会话 | 已 logout 的一个会话已失效 |

> 第 5 行是本次验收最重要的证据：**一个未登录的 PUT 请求就能把患者分析 Agent 下线**。发现后立即恢复，
> 复核 `GET /api/v1/platform/agents/patient-analysis` 返回 `enabled:true`。

---

## 3. 实测通过的部分（“好用”的地方）

### 3.1 核心链路真的能跑通

| 场景 | 实测结果 | 评价 |
|---|---|---|
| 知识库问答 | `200`，3.6s，命中 4 片，1541 tokens，答案带 `[文档名 第N片段]` 引用，缺失内容写“文档未说明” | **好**，可追溯、不编造 |
| 患者分析 P001 | `200`，17.5s，5 步（查患者/报告/指标/规则风险/生成报告），1779 tokens，MEDIUM 风险 | 结构清楚，但 17.5s 偏慢 |
| viewer 只读 | 直接跑 Agent 返回 `403 agent access denied` | **好**，RBAC 生效 |
| 审批 | 5 条 P002 待办可见，批准/拒绝/超时提醒页面完整 | 闭环完整，但 41 天未处理 |
| 租户数据隔离 | `doctor_b` 看 kb 绑定为空、执行记录为空、读 default 执行返回 `403` | **好**，普通用户维度隔离有效 |
| 未登录访问 | `/api/v1/platform/auth/me`、`/executions` 均 `401` | **好** |
| 内部/运维端点 | `/ent/api/v1/internal/**`、`/admin/**` 无令牌均 `403` | **好**，fail closed |
| 登出 | logout 后旧 token 立即 `401` | **好** |
| 前端 | 8/8 smoke 通过，9 个页面 0 console error，加载 1.8–2.9s | **好** |

### 3.2 工程底子确实扎实

- **测试**：216 份 surefire 报告，**1107 tests / 0 failures / 0 errors / 0 skipped**。
- **可观测**：`X-Trace-Id`/`traceparent` 贯穿，`agent.run`、`llm.chat`、`tool.call` span，Prometheus/Grafana/Langfuse 文档齐全。
- **降级语义**：模型失败显式 `degraded=true`，不静默假装成功；0 命中不调模型。
- **审计骨架**：登录、Agent 运行、审批、记忆、随访、用户停用都有 `audit_log`。
- **文档**：34 周规格、API 变更、运维/回滚、实现日志、周索引，学习项目里属于上游水平。
- **“Agent 原理”页**：把五阶段、工具装饰器链、三种运行时、代码地图讲清楚了，是很诚实的工程展示。

---

## 4. P0：一票否决问题（接真实数据前必须全部修复）

### P0-1 默认口令公开在登录页，且无强制改密 / 无 MFA / 会话 24h

**证据**

- 线上 `/login` 页面直接印着：`演示账号：admin / admin123 ｜ operator / operator123 ｜ viewer / viewer123`
  （截图 `evidence/01-login-default-credentials.png`；源码 `apps/web/src/views/LoginView.vue:78`）。
- 实测 `admin/admin123` 可登录，拿到 `userId=1, roleKey=admin, tenantKey=default`。
- seed 默认口令来自 `PlatformRbacSeedInitializer.java:101-103`。
- 会话 `sa-token.timeout: 86400`（24 小时），无空闲超时、无二次验证（`application.yml:68`）。

**影响**：任何打开页面的人都能以管理员身份登录，读取上百条执行记录（验收时为 125 条，含患者姓名/诊断/报告）、
批准高风险审批、停用用户、改 Agent 配置。对医疗系统这是最高级别的访问控制失效。

**建议**：生产关闭演示账号并强制首登改密；密码改 BCrypt/Argon2；管理员强制 MFA；会话 30 分钟 + 空闲超时；
登录页不再展示任何真实可用口令。

---

### P0-2 全站无 HTTPS，且 8081/8084/8080 直接暴露公网

**证据**

- `https://118.195.208.210/` 连接失败（443 未监听）；只有 `http://`。
- 端口扫描：**8081（enterprise）、8084（platform）、8080（gateway）均对公网 OPEN**；
  5432/6379 未暴露（这点做得对）。
- 8084 `/actuator/prometheus` 公网可读，**629,918 字节**；8081、8080 的 prometheus 同样可读。
- 8084 `/actuator/env`、`/heapdump` 返回 500（未暴露，但错误语义也不对，见 P1-7）。

**影响**：登录密码、`Authorization` token、患者报告全部明文过网；nginx 的 20MB 限制、SSE 配置可被绕过；
任何人都能抓取指标（Agent 清单、调用量、错误率），为攻击提供地图。

**建议**：上 TLS（nginx + 证书或云 LB），只开放 80/443；8080/8081/8084 绑定 `127.0.0.1` 或安全组仅内网；
Actuator 走管理端口 + 内网/鉴权；开启 HSTS。

---

### P0-3 未鉴权可写 Agent 目录与配置（实测可下线 Agent）

**证据**

- `PlatformSaTokenConfig.java:40-44` 把 `/api/v1/platform/agents`、`/agents/*`、`/agents/*/config`、
  `/tools`、`/tools/*`、`/workflows`、`/workflows/*` 全部排除在登录校验之外。
- `PlatformAgentController.java:54-63` 的 `PUT /{agentKey}/config` **只做参数校验，不做登录/角色校验**。
- `PlatformAgentUseCase.java:57-61` 的 `updateConfig` **没有任何审计**。
- 实测未带 token：

```http
PUT /api/v1/platform/agents/patient-analysis/config
{"enabled":false}
→ 200 {"enabled":false}
```

  随后 `/agents/patient-analysis` 返回 `enabled:false`；已立即恢复为 `true`。
- 同样未带 token 的 `POST /agents`、`POST /tools`、`POST /workflows` 均进入业务校验（400 参数错），
  说明**注册目录也是公开写**。

**影响**：攻击者可以一键停用全部 Agent（业务中断）、改模型/温度（行为漂移）、注册脏目录；
且这些变更**不留审计**，事后无法追责。对医疗系统属于严重完整性/可用性风险。

**建议**：白名单只保留 `GET`；写操作要求 `admin` 角色并写审计（操作人/前后值/traceId）；
配置变更做版本化与回滚；加集成测试覆盖“未登录 PUT 必须 401”。

---

### P0-4 跨租户越权：default 管理员能看/停用 hospital-b 用户，能读 hospital-b 执行记录

**证据**

- `/api/v1/platform/users`（admin）返回了 `doctor_b / hospital-b`，页面“用户管理”也直接展示
  （截图 `evidence/02-users-cross-tenant.png`）。
- `PlatformUserAdminUseCase.java:63-66` 使用 `userPort.listAll()`，无租户条件；
  `disable/enable`（78-96 行）只校验“是 admin”，不校验目标用户是否同租户 → **A 医院管理员可停用 B 医院医生**。
- `JdbcExecutionRecordAdapter.java:94-96` 的 `listAll()` 无 `tenant_key` 条件；
  `PlatformExecutionQueryUseCase.java:49-54` 对 admin 直接 `listAll()`；
  `PlatformPermissionChecker.java:58-65` 对 admin 直接放行任意执行记录。
- 实测：`doctor_b` 的失败记录 `ad994195-6857-4665-97ec-e7f5365b2e77`（`userId=104, tenantKey=hospital-b`）
  **出现在 default 管理员的 `/api/v1/platform/executions` 列表中**，且管理员可打开详情。
- 审批列表同样 `approvalPort.listAll(status, limit)`，未见租户过滤。

**影响**：多租户隔离在“管理员面”失效。若 B 医院有真实患者分析，A 医院管理员可读其报告全文，
并可停用 B 医院账号。这直接违反医疗 SaaS 的租户隔离承诺。

> 补充：如果产品本意是“admin = 平台超管”，那问题变成**角色模型缺失**——任何租户的 admin 都自动成为跨租户超管，
> 页面也没有“你正在看其他租户”的提示与二次确认。医疗 SaaS 至少需要独立的平台运维角色、显式跨租户审计与双人复核。

**建议**：所有 `listAll` 改为 `listByTenant(tenantKey)`；admin 也按租户收敛；另设“平台运维超管”角色
（跨租户但强审计/双人复核）；为每条查询加租户条件并补跨租户回归测试。

---

### P0-5 患者身份与临床数据原样送第三方大模型，无去标识化/无 DPA/无零留存

**证据**

- `PatientAnalysisAgent.java:179-204` 的 `buildUserMessage` 把
  **患者姓名、年龄、诊断、血压/血糖/HbA1c、检查报告结论** 直接拼进 prompt。
- 实测 P001 的报告里出现“患者张三，62岁，2型糖尿病……”，模型为 `deepseek-v4-pro`。
- `PiiMasker.java:16-24` 只脱敏手机号/身份证/邮箱，**不脱敏姓名、诊断、病历号、日期**。
- 执行记录把 `inputJson/outputJson` 明文落库（含姓名/诊断/报告），且管理员可跨租户读（P0-4）。
- 未见与 DeepSeek/OCR 厂商的数据处理协议（DPA）、零留存、境内专属实例等配置或文档。

**影响**：真实上线后，患者敏感个人信息会持续出境到第三方模型服务。按《个人信息保护法》，
医疗健康属于敏感个人信息，需**单独同意 + 告知目的/方式/种类 + 最小必要**；按《数据安全法》，
医疗数据还涉及分类分级与重要数据。当前架构没有这些控制点。

**建议**：调模型前做去标识化（姓名→代号、年龄→区间、去掉病历号/日期精确值），只送“回答问题所必需”的字段；
与模型厂商签 DPA/零留存/境内处理；或改用院内私有化模型；把“送模型前的字段白名单”做成可测试的端口；
对执行记录中的 PHI 做加密/脱敏/保留期；上线前完成 DPIA（个人信息保护影响评估）。

---

## 5. P1：高风险（试点前必须处理）

### P1-1 企业端开放注册，无邀请、无租户绑定、无配额

- `SaTokenConfig.java:20` 把 `/api/v1/auth/register` 公开；`RegisterUserUseCase.java:32-45` 只校验非空/重名。
- 实测 `POST /ent/api/v1/auth/register` 空 body 返回 400（证明无需登录即进入业务逻辑）。
- 注册后可自建知识库、调用 OCR/向量化/问答模型，**成本记在公司账上**，且无租户归属。
- 建议：邀请制/管理员开通；注册绑定租户与角色；按租户配额/预算；关停公网注册。

### P1-2 未鉴权文件下载

- `SaTokenConfig.java:20` 把 `/api/v1/files/*` 公开。
- 实测 `GET /ent/api/v1/files/35cf64a1-c8d1-4f68-8777-e19999803104` **无 token 返回 200，application/pdf，225,682 字节**。
- fileId 是 UUID，猜中概率低，但会通过日志/浏览器历史/Referer 泄漏；没有签名 URL、过期、租户校验。
- 建议：文件下载要求登录 + 归属校验；改用短时效签名 URL；禁止直接暴露内部 fileId。

### P1-3 审计覆盖不足，且没有审计查询页面

- `AuditAction` 只有 LOGIN/AGENT_RUN/EXECUTION_READ/APPROVAL/MEMORY/FOLLOWUP/USER 等 16 类。
- **读取执行记录成功不审计**（只有越权 DENIED 才写）；**Agent 配置变更不审计**；知识库导入/删除、文档上传/下载、
  文件下载均未见审计。
- `/api/v1/platform/audit-logs` 只有 API，左侧菜单没有“审计”入口，也没有导出。
- 对医疗系统，“谁在何时看了哪个患者的数据”必须可查；当前做不到。
- 建议：所有 PHI 读取（列表/详情/下载/问答引用）写审计；配置/权限/租户变更写前后值；提供审计页面与 CSV 导出；
  审计日志只追加、保留 ≥6 个月（按等保要求）。

### P1-4 审批可自批，没有职责分离

- `PlatformApprovalDecisionUseCase.java:159-166` 只调用 `requireApprovalAccess`；
  `PlatformPermissionChecker.java:68-75` 允许“发起人本人或 admin”。
- 也就是说：张医生发起 HIGH 风险分析，张医生自己就能批准；admin 还能批所有租户。
- 医疗 HITL 的意义是“第二个人复核”，自批等于没有 HITL。
- 建议：禁止发起人批准自己的任务；高风险要求上级医师/双人复核；审批页展示申请人、患者上下文、规则依据；
  超时升级而不是无限挂起（当前 5 条已挂 41 天）。

### P1-5 密码哈希弱、登录限流可被用于锁号、无密码找回

- `SaTokenMd5PasswordHasher.java:10-11` 自述“md5 为快速哈希，仅适用于演示/学习环境”；实现是
  `md5(password, username + globalSalt)`，无每用户随机盐、无慢哈希。
- 登录限流 `5 次/300 秒`，但 nginx 后 `trust-forwarded-for=false`，`getRemoteAddr()` 是 `127.0.0.1`，
  限流 key 实际是“127.0.0.1 + 用户名” → 攻击者连续 5 次错密码即可把 admin 锁 5 分钟，反复操作=持续锁号。
- 没有忘记密码/重置流程；没有登录通知/异地提醒。
- 建议：BCrypt/Argon2 + 每用户盐；正确解析可信代理的真实 IP（proxy_protocol 或受控 XFF）；加验证码/设备指纹；
  提供管理员重置密码流程。

### P1-6 执行记录列表无分页、无上限，全量返回 PHI

- `JdbcExecutionRecordAdapter.listAll()` 无 `LIMIT`；`GET /api/v1/platform/executions` 不支持 `limit`。
- 实测：**125 条、约 46 万字节**（124 条时实测 462,846 字节），`?limit=1` 仍返回 125 条；前端 `ExecutionsView` 只是客户端分页。
- 列表项包含 `inputJson/outputJson` 全文（患者姓名、诊断、报告）。
- 随数据增长会拖垮页面/接口，并扩大 PHI 暴露面。
- 建议：服务端分页 + 默认 20 条；列表只返回摘要，详情单独取；对 `outputJson` 做权限/脱敏；
  加时间/Agent/状态过滤下推到 SQL。

### P1-7 错误语义混乱：未知路径 500；无效/越权请求仍落 FAILED 记录（与文档不符）

- `GlobalExceptionHandler.java:205-206` 的 `@ExceptionHandler(Exception.class)` 把
  `NoResourceFoundException` 也映射成 500；实测 `GET /api/v1/definitely-not-exist-xyz` → **500 系统繁忙**。
- 实测缺参的 `knowledge-qa` 请求（`knowledgeBaseId` 为空）返回 400，但**同时写入一条 FAILED 执行记录**
  `7fee3d9f-...`；`doctor_b` 的跨租户 404 也写入 `ad994195-...`。
- 这与 `docs/agent-internals.md` 第 3 节“预检失败 400/403/404，不写 RUNNING”的承诺矛盾。
- 影响：集成方无法区分 404/500；执行历史被无效请求污染；审计口径失真。
- 建议：补 `NoResourceFoundException` → 404；把“参数/绑定校验”前移到写记录之前；或明确“失败也留痕”的文档口径。

### P1-8 PDF 入库当前不可用（OCR 401），历史入库极慢

- 实测今天 09:09Z 的作业 `37a88900-aa1d-479e-8663-a2729286cc63`：
  `FAILED / OCR_FAILED / "OCR HTTP 401"`，OCR 步骤耗时 20s。说明线上 OCR 密钥当前无效/过期。
- 历史成功作业 `4c2f6e36-1a38-4618-b172-da40f5212cf8`（20 页）从 02:13:33Z 到 04:27:43Z，
  **耗时 2 小时 14 分**，对医院“传完即用”的预期差距很大。
- 建议：修复 OCR 凭据并加密钥有效性巡检/告警；把 401/403 与 429 区分展示（401 不应重试）；
  对长任务给出队列位置/预计时间；大文件分片/并发与限流策略。

### P1-9 没有免责声明与 AI 标识，且默认选中 HIGH 风险患者

- 前端全局搜索“免责/仅供参考/不构成诊断”**无命中**；患者报告页没有任何“AI 生成、需医生复核”的固定提示。
- `AgentRunView.vue:53` 默认 `patientId: 'P002'`（HIGH 风险演示患者）；用户直接点“运行”就会创建一个待审批任务。
- prompt 里只有“请结合临床判断”（知识问答）与“治疗调整需医生指导”（模型自发生成），不是产品级免责。
- 建议：所有 AI 输出固定展示“AI 辅助生成，不构成诊断/处方，需执业医师复核”；默认患者为空；
  HIGH 风险二次确认；报告页显示规则依据与模型/版本/时间。

---

## 6. P2：体验与工程质量问题

| 编号 | 问题 | 证据 | 影响 |
|---|---|---|---|
| P2-1 | 缺安全响应头（CSP/HSTS/X-Frame-Options/X-Content-Type-Options/Referrer-Policy） | `deploy/app/nginx/aicode.conf` 无 `add_header`；响应头只有 Server/Date/Content-Type | 点击劫持、MIME 嗅探、无 HSTS |
| P2-2 | 企业页与平台页“双登录” | 已登录平台 admin 打开 `/ent/knowledge` 仍出现“企业登录”表单（截图 `evidence/04-enterprise-double-login.png`）；说明当前 admin 没有 SSO 映射，只能走本地回退 | 与“统一身份 SSO”的宣传不一致，医护会困惑 |
| P2-3 | 审批列表信息不足 | 只有审批 ID/患者编号/风险/Agent/时间；无申请人、无报告摘要、无规则依据 | 审批人难以判断，容易“盲批” |
| P2-4 | 患者分析 17.5s，缺少阶段进度 | 执行 `51350df7-...`；前端只有 loading | 医生等待焦虑，易重复点击 |
| P2-5 | 无法自助开通租户/用户 | 只有 seed 的 admin/operator/viewer/doctor_b；无租户创建、无邀请、无密码重置 | 不能作为 SaaS 交付，每家医院都要改库 |
| P2-6 | 患者数据是硬编码演示 | `PatientLookupTool` 固定返回“张三/李四”，P001/P002 | 无法接 HIS/EMR；不能证明真实数据链路 |
| P2-7 | 无数据留存/删除/导出策略 | 执行记录、记忆、审计均无 TTL；无患者级删除/导出 | 不满足个人信息删除权与最小留存 |
| P2-8 | 单机部署，无 HA/故障转移 | nginx + 3 个 jar + 单 PostgreSQL | 医院场景停机不可接受 |
| P2-9 | 审计无 UI | 菜单无“审计”；只有 `GET /audit-logs` | 合规检查时无法自证 |
| P2-10 | 默认演示数据陈旧 | 5 条 P002 审批自 2026-11-01 挂起 41 天；6 条逾期随访 | 演示观感差，也说明无超时升级 |

---

## 7. 医疗合规对照（中国场景，供合规团队复核）

| 要求 | 当前状态 | 结论 |
|---|---|---|
| PIPL：敏感个人信息单独同意、告知目的/方式/种类 | 无同意管理、无患者告知 | ❌ 不满足 |
| PIPL：最小必要、去标识化 | 姓名/年龄/诊断/检验原样送模型 | ❌ 不满足 |
| PIPL：删除权、可携带权 | 无患者级删除/导出 | ❌ 不满足 |
| 数据安全法：分类分级、重要数据 | 无数据分级、无重要数据识别 | ❌ 不满足 |
| 等保 2.0（医院核心系统通常三级）：传输加密、双因子、审计、备份 | 无 TLS、无 MFA、审计不全；有备份脚本但未见演练记录 | ❌ 不满足 |
| 医疗器械：若用于辅助诊断/治疗决策，需注册/备案与说明书 | 无注册证、无说明书、无禁忌/适用范围 | ❌ 若用于诊断则不满足 |
| 电子病历/处方：不得替代医师、不得给剂量 | prompt 有“不得给出处方剂量”，但无输出后校验 | ⚠️ 部分 |
| 供应商管理：模型/OCR 厂商 DPA、数据出境评估 | 未见 DPA/零留存/出境评估 | ❌ 不满足 |
| 可追溯：谁在何时访问了哪个患者数据 | 越权才审计，正常读取不审计；配置变更不审计 | ❌ 不满足 |

> 结论：若定位为“医生辅助、不替代诊断”，仍需完成 PIPL 合规（同意/告知/去标识化/删除）、等保整改、
> 供应商协议与数据留存策略；若对外宣称“辅助诊断”，则还要走医疗器械注册路径。当前均未准备。

---

## 8. 作为医学企业，我会怎么用 / 不会怎么用

**会用（POC 阶段）**

- 院内创新项目演示、AI 中台选型对比、研发团队学习 Agent 工程；
- 用**完全脱敏/虚构**的文档做知识库问答（这块实测最好用，引用可追溯）；
- 用 `viewer` 账号做只读演示，不给真实患者数据。

**不会用（生产阶段）**

- 不会接 HIS/EMR、不会放真实姓名/病历号/检验结果；
- 不会把 admin 口令交给任何人，更不会放公网；
- 不会把“审批”当作医疗质量控制的唯一闸门（可自批）；
- 不会在没有审计、留存、删除、DPA 的情况下让模型厂商处理患者数据；
- 不会把当前单机部署作为医院生产系统（无 HA、无 SLA）。

---

## 9. 整改路线图（建议）

### 24 小时内（止血）

1. 关闭公网 8081/8084/8080（安全组只留 80/443 或内网）；
2. 下线登录页演示口令；改 admin 密码；禁用 operator/viewer 演示账号或改随机口令；
3. 上 HTTPS（证书 + 强制跳转 + HSTS）；
4. 关闭未鉴权的 Agent/Tool/Workflow 写接口（白名单只留 GET）；
5. 修复跨租户 `listAll`（用户/执行/审批/随访全部加 `tenant_key`）；
6. 修复 OCR 401（换 key + 加有效性巡检）。

### 1 周内（可试点脱敏数据）

7. 审计补齐：PHI 读取、配置变更、文件下载、知识库导入/删除；加审计页面与导出；
8. 审批职责分离：禁止自批；审批页补申请人/报告摘要/规则依据；
9. 文件下载鉴权 + 签名 URL；关闭或邀请制化企业端注册；
10. 执行记录服务端分页；列表只返回摘要；
11. 密码 BCrypt/Argon2 + 管理员 MFA + 30 分钟会话 + 真实 IP 限流；
12. 修 404→500、预检写 FAILED 记录的问题，统一错误契约。

### 1 个月内（可小范围试点）

13. 模型调用前去标识化（字段白名单 + 姓名代号化 + 年龄区间）；供应商 DPA/零留存；
14. 执行记录/记忆中的 PHI 加密或脱敏；数据留存 TTL 与患者级删除/导出；
15. 固定 AI 免责声明 + AI 标识 + HIGH 风险二次确认；
16. 入库性能优化（分片并发、队列可见、ETA）；OCR 失败分类展示；
17. 备份恢复演练、监控告警、单机→双机/托管数据库。

### 试点前（合规）

18. PIPL 个人信息保护影响评估（DPIA）、隐私政策与患者告知/同意；
19. 等保 2.0 差距测评与整改；
20. 若涉及辅助诊断，启动医疗器械注册/备案评估；
21. 与医院信息科做接口/网络/数据分级评审。

---

## 10. 结论

这套系统的**工程骨架是可信的**：分层、测试、trace、降级、HITL、文档都做得比一般 Demo 好，
知识库问答的实际回答质量也过关。它证明了作者具备把 Agent 工程“做完整”的能力。

但**医疗企业的采购标准不是“能跑”，而是“敢把患者数据交给它”**。当前版本在这条线上差距很大：
默认口令、无 TLS、未鉴权改配置、跨租户越权、PHI 出境，任何一条都足以让信息科/法务否决。

**建议**：把它定位为“医疗 AI 中台 POC”，先完成 24 小时止血清单与 1 周整改清单，
再用**脱敏数据**做小范围试点；真实患者数据要等到合规评估通过之后。

---

## 附录 A：证据索引

### A.1 线上实测

| 证据 | 值 |
|---|---|
| 登录页默认口令 | `admin / admin123` 等，见 `evidence/01-login-default-credentials.png` |
| 跨租户用户列表 | `doctor_b / hospital-b` 出现在 default admin 的 `/users`，见 `evidence/02-users-cross-tenant.png` |
| 跨租户执行记录 | `ad994195-6857-4665-97ec-e7f5365b2e77`，`userId=104, tenantKey=hospital-b`，default admin 可读 |
| 未鉴权改配置 | `PUT /api/v1/platform/agents/patient-analysis/config {"enabled":false}` → 200 |
| 执行列表体积 | 125 条、约 46 万字节（124 条时 462,846 字节）；`?limit=1` 仍 125 条 |
| 未知路径 | `/api/v1/definitely-not-exist-xyz` → 500 `INTERNAL_ERROR` |
| 缺参落库 | `7fee3d9f-f457-4ab5-9b4d-cbc98a6a6eff`（400 但写 FAILED） |
| OCR 失败 | `37a88900-aa1d-479e-8663-a2729286cc63`，`OCR HTTP 401`，2026-12-12T09:09:41Z |
| 慢入库 | `4c2f6e36-1a38-4618-b172-da40f5212cf8`，02:13:33Z → 04:27:43Z（2h14m） |
| 知识问答 | `c316b7e7-40df-48e5-ab4a-9c3165caae52`，3.6s，4 hits，1541 tokens |
| 患者分析 | `51350df7-4097-4277-a657-064645ba1ce3`，17.5s，5 steps，1779 tokens |
| 公网端口 | 8080/8081/8084 OPEN；5432/6379 closed；443 closed |
| 公网指标 | `:8084/actuator/prometheus` 200，629,918 bytes；`:8081` 26,152 bytes；`:8080` 326,169 bytes |
| 文件未鉴权 | `GET /ent/api/v1/files/35cf64a1-c8d1-4f68-8777-e19999803104` → 200，PDF 225,682 bytes |
| 开放注册 | `POST /ent/api/v1/auth/register {}` → 400（无需登录进入业务逻辑） |
| 登录限流 | 5 次/300s，`trust-forwarded-for=false`，nginx 后 IP 为 127.0.0.1 |

### A.2 源码位置

| 问题 | 位置 |
|---|---|
| Agent 目录白名单 | `apps/spring-ai-alibaba-agent/.../PlatformSaTokenConfig.java:40-44` |
| 配置写无鉴权 | `.../PlatformAgentController.java:54-63` |
| 配置写无审计 | `.../PlatformAgentUseCase.java:57-61` |
| 用户列表全租户 | `.../PlatformUserAdminUseCase.java:63-66` |
| 停用用户无租户校验 | `.../PlatformUserAdminUseCase.java:78-96` |
| 执行列表全租户 | `.../JdbcExecutionRecordAdapter.java:94-96` |
| admin 绕过归属 | `.../PlatformPermissionChecker.java:58-65` |
| 审批自批 | `.../PlatformApprovalDecisionUseCase.java:159-166` |
| 患者数据入 prompt | `.../PatientAnalysisAgent.java:179-204` |
| PII 只遮手机/证件/邮箱 | `libs/ai-core/.../PiiMasker.java:16-24` |
| MD5 哈希 | `libs/ai-core/.../SaTokenMd5PasswordHasher.java:10-11, 26` |
| 24h 会话 | `apps/spring-ai-alibaba-agent/src/main/resources/application.yml:68` |
| 404→500 | `.../GlobalExceptionHandler.java:205-206` |
| 企业端开放注册/文件 | `apps/enterprise-knowledge-agent/.../SaTokenConfig.java:20` |
| 默认 P002 | `apps/web/src/views/AgentRunView.vue:53` |
| 登录页演示口令 | `apps/web/src/views/LoginView.vue:78` |
| 无安全响应头 | `deploy/app/nginx/aicode.conf` |

### A.3 截图

- `evidence/01-login-default-credentials.png`
- `evidence/02-users-cross-tenant.png`
- `evidence/03-executions-unbounded.png`
- `evidence/04-enterprise-double-login.png`
- `evidence/05-patient-default-p002.png`

---

## 附录 B：复现命令（只读，供复核）

```bash
BASE=http://118.195.208.210

# 1) 未登录应为 401
curl -s -o /dev/null -w '%{http_code}\n' $BASE/api/v1/platform/auth/me

# 2) 未知路径应为 404，实际 500
curl -s -o /dev/null -w '%{http_code}\n' $BASE/api/v1/definitely-not-exist-xyz

# 3) 公网端口/指标（只读）
curl -s $BASE:8084/actuator/prometheus | head -n 3

# 4) 登录后：执行列表无分页
TOKEN=$(curl -s -X POST $BASE/api/v1/platform/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"admin123"}' | jq -r .data.token)
curl -s -H "Authorization: Bearer $TOKEN" "$BASE/api/v1/platform/executions?limit=1" | jq '.data|length'

# 5) 跨租户：admin 能看到 doctor_b 的记录
curl -s -H "Authorization: Bearer $TOKEN" $BASE/api/v1/platform/users | jq '.data.items[]|select(.tenantKey=="hospital-b")'

# 6) 未鉴权文件下载（只读，勿传播内容）
curl -s -o /dev/null -w '%{http_code} %{size_download}\n' \
  $BASE/ent/api/v1/files/35cf64a1-c8d1-4f68-8777-e19999803104
```

> 注意：不要在验收环境执行 `PUT /agents/*/config` 的写操作（本次已实测并恢复），
> 也不要用错误口令反复试 admin（会触发 5 次/5 分钟锁号）。
