# Agent 工程原理：这个项目是怎么实现的

> 对应页面：平台「Agent 原理」`/how-it-works`（可现场跑一次并看执行记录）。
> 代码入口：`apps/spring-ai-alibaba-agent`（平台运行时）、`libs/ai-core`（模型/工具/检索契约）、
> `apps/enterprise-knowledge-agent`（企业入库）。
> 本文只讲**已经跑在线上**的实现，不讲路线图。

## 1. 一句话概括

一次 Agent 运行 = **一条 HTTP 请求**经过 **预检** → **执行编排** → **某个 Agent 运行时** → **输出治理** →
**执行记录/审计/指标**；Agent 运行时里，模型只负责"决定调什么/写什么"，**权限、脱敏、埋点都在工具链和编排层**，
所以换 Agent、加工具都不会绕过治理。

## 2. 调用链（同步端点，线上主路径）

```mermaid
flowchart TB
  U[浏览器 / Postman] -->|POST /api/v1/platform/agents/{key}/runs| C[PlatformExecutionController]
  C -->|StpUtil 登录校验| P[PlatformExecutionRunner.prepare]
  P --> R1[PlatformPermissionChecker<br/>Agent RBAC + patientId 数据域]
  P --> R2[PlatformGuardrailService<br/>入参校验]
  P --> R3[AgentRegistryPort<br/>存在且 enabled]
  R1 --> E[PlatformExecutionRunner.execute]
  R2 --> E
  R3 --> E
  E -->|落 RUNNING| DB[(execution_record)]
  E -->|trace + span agent.run| O[AgentObservabilityPort]
  E -->|PlatformSecurityContext| S[当前 Run 的用户/租户]
  E --> A[PlatformAgentRunner]
  A --> T1[FrameworkAgentGraph<br/>ReAct: agent → tools → agent]
  A --> T2[PatientAnalysisUseCase<br/>工具 + 规则风险 + 一次模型]
  A --> T3[KnowledgeQaUseCase<br/>检索 → 上下文 → 引用]
  A --> T4[Workflow / Multi-Agent / 运营 / 随访]
  T1 --> TP[ToolPort 装饰器链]
  T2 --> TP
  T3 --> TP
  TP --> TOOLS[(PatientLookup / ReportLookup<br/>HealthMetric / KnowledgeSearch)]
  E -->|输出脱敏| G[Guardrail sanitize]
  G -->|COMPLETED / PENDING_APPROVAL| DB
  E -->|审计 + 指标| L[(audit_log / Prometheus / Langfuse)]
  E -->|SSE meta→delta→final| U
```

流式端点 `POST /api/v1/platform/agents/{key}/runs/stream` 只是"结果怎么给你"不同：
预检仍在请求线程同步做（保证 401/403/404/400/429 的正确状态码），
预检通过后直接写 `text/event-stream`，事件固定为 `meta → delta* → final|error`；
断连会取消上游模型并把记录落 `CANCELLED`，不会留下 `RUNNING`。

## 3. 五个阶段各自在做什么

| 阶段 | 关键类 | 做什么 | 失败语义 |
|------|--------|--------|----------|
| ① 接入 + 预检 | `PlatformExecutionController`、`PlatformExecutionRunner.prepare`、`PlatformPermissionChecker`、`PlatformGuardrailService`、`AgentRegistryPort` | 登录、Agent RBAC、`patientId` 数据域、入参 Guardrail、Agent 存在且启用 | 直接 401/403/404/400，**不写 RUNNING、不烧 token** |
| ② 执行编排 | `PlatformExecutionRunner.execute`、`PlatformExecutionRecorder`、`AgentObservabilityPort` | 生成 `executionId`、落 RUNNING、开 trace/span、放 `PlatformSecurityContext`、按 `agentType` 分派 | 抛异常 → FAILED + 审计 + 指标 |
| ③ Agent 运行时 | `PlatformAgentRunner` + 各 Agent | 模型/工具/检索/规则/记忆 | 工具或模型异常 → FAILED（不吞错） |
| ④ 输出治理与终态 | `PlatformGuardrailService.sanitizeRunOutput`、`PlatformExecutionPendingApproval` | 输出脱敏；HIGH 风险转 `PENDING_APPROVAL`；否则 `COMPLETED` | 审批未配置时显式报错 |
| ⑤ 落库 / 审计 / 指标 | `ExecutionRecordPort`、`AuditLogPort`、`AgentObservabilityPort`、`SseRunEventSink` | inputJson/outputJson/token/耗时/tenantKey 落库；`AGENT_RUN` 审计；span/指标/成本 | 审计失败只 WARN；断连 → CANCELLED |

## 4. 三种典型运行时

### 4.1 Graph ReAct（`framework-react`）

```mermaid
flowchart LR
  START --> agent[agent 节点<br/>模型 + 工具定义]
  agent -->|"有 toolCalls"| tools[tools 节点<br/>ToolPort 执行]
  tools --> agent
  agent -->|"无 toolCalls"| END[END<br/>写 answer]
```

- 图由 Spring AI Alibaba `StateGraph` 构建，状态里保存 `messages/steps/answer/iterations/usage`；
- 模型每次要工具就把 assistant(tool_calls) 消息存进状态，`tools` 节点逐个执行并以 tool 消息回填；
- 节点自检 `maxIterations`（默认取配置），超限抛 `AgentLoopExceededException`；
- `steps` 最终就是页面上的"工具轨迹"（`{stepNo, tool, arguments, observation}`）。

### 4.2 患者分析（`patient-analysis`，确定性步骤 + 一次模型）

```text
查患者（PatientLookupTool）
  → 查检查报告（ReportLookupTool）
  → 查健康指标（HealthMetricTool）
  → 规则风险评估（PatientRiskAssessor，纯 Java，可单测、不烧 token）
  → 模型生成报告（失败/空输出 → 规则模板降级，degraded=true）
  → 用例层写长期记忆（HIGH 风险先走审批，不写）
```

设计取舍：**不该让模型做能规则化的判断**。风险分级是规则的，模型只负责写报告；
"降级"是显式字段（`degraded`），不静默假装成功。

### 4.3 知识库问答（`knowledge-qa`，RAG）

```text
校验租户绑定（未绑定/禁用/已删 → 调模型前 404）
  → KnowledgeSearchTool 只读检索企业切片（企业端 pgvector）
  → RagContextAssembler 拼上下文
  → 平台模型生成带引用的答案
  → 0 命中：不调模型，直接"未检索到"
  → 模型失败：返回原文摘录 + degraded=true
```

关键安全点：**答案由平台生成**，不是把企业端的 RAG 问答整段转发；检索工具也有第二道绑名校验，
防止绕过用例直调工具。

## 5. 工具调用为什么只有一个咽喉点

```text
ObservableToolPort          埋点：tool.call span / 指标 / Langfuse
  └─ AuthorizingToolPort    安全：Tool RBAC + 参数里的 patientId 数据域
      └─ GuardrailToolPort  安全：工具入参/出参校验与脱敏
          └─ ToolRegistry   领域：按名字找 Tool、解析参数
              └─ 具体 Tool
```

所有 Agent 拿到的都是这条链（`@Primary`）。

换 Agent 时**不需要**在每个 Agent 里再写一遍权限/脱敏；新增工具自动获得同样的治理。

## 6. 记忆与 HITL

- **记忆隔离**：记录按 `tenantKey + userId + patientId` 存储与检索；`scope` 由用例从登录态推导，
  领域层拿不到 scope 就不写（避免直连 Run 写出无主数据）；
- **HITL**：患者分析规则判定 HIGH（演示患者 `P002`）→ 执行记录 `PENDING_APPROVAL` + 待审任务；
  审批页批准后才写随访记忆/任务，拒绝则不写。决策本身不调用模型；
- **可追溯**：每条执行记录有 `tenantKey`、`model`、`usage`、耗时；审计写 `AGENT_RUN`；链路有 `traceId`。

## 7. 可观测：三个层次

| 层 | 载体 | 看什么 |
|----|------|--------|
| 执行记录 | `execution_record` 表 + `/executions` 页 | 每次运行的状态/模型/token/耗时/输入输出 |
| 指标 | Prometheus（`/actuator/prometheus`） | agent 运行数、失败率、token、成本、流式首字 |
| 链路 | OTel/Langfuse/SkyWalking | `agent.run` → `llm.chat` / `tool.call` 的 span 与耗时 |

## 8. 代码地图

| 能力 | 类 / 文件 |
|------|-----------|
| HTTP 入口（同步/流式） | `framework/platform/controller/PlatformExecutionController.java`、`PlatformExecutionStreamController.java` |
| 预检 + 执行编排 | `framework/platform/application/PlatformExecutionRunner.java` |
| 权限 / 数据域 | `framework/platform/domain/service/PlatformPermissionChecker.java` |
| Guardrail | `framework/platform/application/PlatformGuardrailService.java`（+ ai-core `GuardrailPort`） |
| Agent 分派 | `framework/platform/domain/service/PlatformAgentRunner.java` |
| Graph ReAct | `framework/domain/FrameworkAgentGraph.java` |
| 患者分析 | `framework/analysis/application/PatientAnalysisUseCase.java`、`framework/analysis/domain/PatientAnalysisAgent.java` |
| 知识库 RAG | `framework/knowledge/application/KnowledgeQaUseCase.java`、`framework/knowledge/domain/KnowledgeQaAgent.java` |
| 工具链装配 | `framework/infrastructure/config/AppConfiguration.java` |
| 工具实现 | `framework/infrastructure/tool/*Tool.java` |
| 记忆 / 审批 | `framework/platform/application/PlatformMemoryUseCase.java`、`PlatformApprovalUseCase.java` |
| 执行记录 | `framework/platform/infrastructure/persistence/JdbcExecutionRecordAdapter.java` |
| 模型/工具/检索契约 | `libs/ai-core/src/main/java/com/aicode/core/domain/port/` |
| 企业入库（RAG 数据侧） | `apps/enterprise-knowledge-agent/.../IngestPipeline.java` |

## 9. 演示数据与观察方式

| Agent | 入参 | 预期 |
|-------|------|------|
| `patient-analysis` | `{"patientId":"P001"}` | COMPLETED，5 个步骤，写记忆，`riskLevel=MEDIUM` 左右 |
| `patient-analysis` | `{"patientId":"P002"}` | **PENDING_APPROVAL**（HIGH 风险），审批后写记忆 |
| `knowledge-qa` | `{"knowledgeBaseId":<已绑定>,"question":"…"}` | COMPLETED，`hitCount>0`、`citations>0`；0 命中不调模型 |
| `operations-analysis` | `{"windowDays":7}` | COMPLETED，summary/anomalies |
| `followup` | `{"patientId":"P001"}` | COMPLETED，计划 + 任务落库（需平台 Run 范围） |
| `framework-react` | `{"task":"查一下 P001 的血糖并给建议"}` | COMPLETED，steps 为工具调用轨迹 |

最直观的观察顺序：**Agent 原理页跑一次** → 看阶段/步骤/字段 → 点进「执行记录」看同一 `executionId` 的原始 JSON →
去「审批」页处理 P002 → 回来对比"批准前/批准后"的记忆与状态。

## 10. 把原理文档录进知识库，直接提问

原理文档已经录入企业知识库，并绑定到平台租户，可以直接问它：

| 项 | 值 |
|----|----|
| 知识库 | `项目原理与文档`（企业端 `kb id=9`） |
| 文档 | 项目总览、Agent 运行原理、W32/W33/W34 规格、W34 接口、W34 运维（7 篇、97 个切片、1024 维） |
| 平台绑定 | `syncStatus=ACTIVE`、`enabled=true` |
| 提问入口 | 平台「知识库问答」页（`/agents/knowledge-qa`）选「项目原理与文档」；或「知识库」页 `/knowledge` 的问答框 |

示例问题（实测）：
- 「这个项目的 Agent 运行分为哪几个阶段？各自做什么？」
- 「这个项目有哪些前端页面？」
- 「知识库问答为什么要先检索再生成？」
- 「额度耗尽后系统怎么处理？」

> 回答质量的两个前提（Week 34 追加修复）：
> 1. 知识库问答使用**非推理模型** `PLATFORM_KNOWLEDGE_MODEL=deepseek-chat`——推理模型会把思考过程写进正文，
>    答案会变成"我们需要回答用户问题…"；
> 2. 即使模型混入思考，`KnowledgeAnswerSanitizer` 会剥掉思考段；整篇都是思考时降级为原文摘录（`degraded=true`）。

录入/复现脚本：`deploy/app/cloud-week34-seed-agent-docs.sh`（幂等，已存在同名文档会跳过；`FORCE=1` 重录）、
`deploy/app/cloud-week34-ask.sh`（只读提问验证）。
