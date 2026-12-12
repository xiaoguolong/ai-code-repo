# 项目总览：医疗 SaaS AI Agent 平台（34 周学习项目）

> 用途：让「知识库问答 Agent」能回答"这个项目是什么/怎么实现/有哪些页面/某能力在哪一周做的"。
> 详细运行原理见 `docs/agent-internals.md`；周次规格见 `docs/specs/week-XX.md`。

## 1. 这是什么

一个从零长起来的**企业级 Java AI Agent 工程**（不是 Demo）：34 周迭代，最终形态是一个
医疗 SaaS AI Agent 平台——多租户、统一身份、RBAC、Guardrail、可观测、知识库 RAG、人工审批（HITL）、
随访任务、入库作业（PDF/OCR/向量化）。

技术栈：Spring Boot 3 + JDK 17、Spring AI Alibaba Graph、PostgreSQL 16 + pgvector、Redis、Vue 3 + Ant Design Vue、
Prometheus/Grafana、OpenTelemetry/Langfuse/SkyWalking、nginx + systemd（云上单机部署）。

## 2. 模块与端口

| 模块 | 端口 | 职责 |
|------|------|------|
| `apps/web` | nginx 80 | Vue 3 前端（平台 + 企业页），`/ent/api` 反代 enterprise |
| `apps/spring-ai-alibaba-agent`（平台） | 8084 | Agent 注册/调度、执行记录、审批、记忆、知识绑定、运营/随访/知识问答、观测 |
| `apps/enterprise-knowledge-agent`（企业） | 8081 | 知识库、文档、PDF/OCR 入库作业、切片、向量化、内部只读检索 |
| `apps/agent-gateway` | 8080 | Spring Cloud Gateway：统一入口/会话鉴权/Feign 出站 |
| `apps/patient-agent` | 8083 | 第 5–7 周历史实现，保留作回归对照（已标记 deprecated） |
| `libs/ai-core` | — | 横切能力：模型/Prompt/Embedding/向量/OCR/文件/鉴权/审计契约与适配器 |

数据库：PostgreSQL 16.15（容器 `pg16`）+ pgvector；Redis（会话/缓存）；容器化只覆盖中间件，应用用 jar + systemd。

## 3. 七个 Agent（平台注册表）

| agentKey | 类型 | 做什么 |
|----------|------|--------|
| `patient-analysis` | PATIENT_ANALYSIS | 查患者/报告/指标 → 规则风险 → 模型报告 → 长期记忆（HIGH 风险走审批） |
| `knowledge-qa` | KNOWLEDGE_QA | 检索企业知识库切片 → 平台模型生成带引用答案 |
| `operations-analysis` | OPERATIONS_ANALYSIS | 窗口执行统计 + 规则异常 + 模型日报 |
| `followup` | FOLLOW_UP | 规则随访计划 + 任务落库 + 提醒 + 审批联动 |
| `framework-react` | FRAMEWORK_REACT | Spring AI Alibaba Graph 的 `agent → tools → agent` 循环 |
| `patient-risk` | PATIENT_RISK_WORKFLOW | 固定 Workflow + HIGH 风险暂停/恢复（HITL） |
| `medical-assistant` | MEDICAL_ASSISTANT | Supervisor + 四个 Worker 多 Agent |

## 4. 一次运行怎么走（简版）

```text
HTTP（Sa-Token 登录）→ 预检（Agent RBAC / patientId 数据域 / Guardrail 入参 / Agent 启用）
→ 落 RUNNING 执行记录 + trace/span → 按 agentType 分派到运行时
→ 工具调用统一走 ToolPort 装饰器链（Observable → Authorizing → Guardrail → Registry）
→ 输出脱敏 → COMPLETED / PENDING_APPROVAL → 审计 + token/指标（+ SSE 流式则 meta→delta→final）
```

**设计原则**：模型只决定"调什么工具、写什么内容"；权限/脱敏/埋点放在工具链与编排层，换 Agent 不会漏治理；
能规则化的判断（风险分级、随访计划）不用模型；模型失败要显式降级（`degraded=true`），不静默假装成功。

## 5. 前端页面

| 路径 | 页面 | 说明 |
|------|------|------|
| `/login` | 登录 | 平台账号（admin/operator/viewer 演示账号） |
| `/` | 工作台 | Agent 卡片、执行统计、待办 |
| `/agents/patient-analysis` | 患者分析 | 演示 P001（中风险）/P002（HIGH → 审批） |
| `/agents/operations-analysis` | 运营日报 | 窗口统计 + 异常 |
| `/agents/knowledge-qa` | 知识库问答 | 选已绑定知识库 + 问题（支持 SSE 流式） |
| `/agents/followup` | 随访计划 | 生成计划 → 任务 |
| `/executions`、`/executions/:id` | 执行记录 | 状态/模型/token/输入输出 JSON |
| `/approvals` | 审批 | HIGH 风险待审 → 批准/拒绝 |
| `/followups` | 随访任务 | 完成/取消 |
| `/knowledge` | 知识库绑定 | admin 导入绑定、手动对账、问答 |
| `/how-it-works` | Agent 原理 | 五阶段原理 + 现场跑一次 + 工具轨迹 |
| `/ent/knowledge` | 企业知识库 | 建库、文本入库、PDF/OCR 作业、分块查看 |
| `/users` | 用户管理 | 停用/启用（admin） |

## 6. 三条关键数据流

1. **知识库问答**：用户提问 → 平台校验租户绑定 → 调企业内部只读检索（pgvector 相似度）→
   `RagContextAssembler` 拼上下文 → 平台模型生成答案 + 引用；0 命中不调模型。
2. **患者分析**：三个工具（查患者/报告/指标）→ 规则风险评估 → 一次模型生成报告 →
   写长期记忆（按 tenantKey + userId + patientId 隔离）；HIGH 风险先审批。
3. **文档入库**（企业端）：上传 PDF/图片 → 分批 OCR（8 页/批）→ LLM 清洗 → 切片（500/50）→
   逐块向量化（1024 维）→ 写 `document` + `document_chunk`（pgvector）；
   额度耗尽 → `QUOTA_EXHAUSTED` → 5m/15m/1h 自动重试；批次断点支持续跑。

## 7. 治理与可观测

- **身份**：统一身份 SSO（平台 `/auth/verify`）+ 企业端本地账号回退；运维端点用 `X-Admin-Token`（fail closed）；
- **授权**：RBAC（用户→角色→Agent→Tool→数据域），按租户隔离角色副本；
- **安全**：Guardrail（注入拦截、输入校验、输出脱敏、流式脱敏、Tool 参数白名单）；
- **审计**：`audit_log`（谁/何时/对什么/结果/traceId）；入库 prompt 清理另有 `ingest_admin_audit`；
- **可观测**：traceId 全链路、`agent.run`/`llm.chat`/`tool.call` span、token/成本指标、Prometheus 告警、Grafana 面板、Langfuse/SkyWalking。

## 8. 周次索引（能力从哪来）

| 周 | 主题 |
|----|------|
| W1–4 | LLM/Prompt/Embedding 基础、RAG 知识库、企业知识库 Agent V1 |
| W5–8 | Tool Calling、Agent Memory、Spring AI Alibaba Graph |
| W9–12 | Workflow、HITL、Multi-Agent、Agent 平台 V1 |
| W13–16 | RBAC、Guardrails、Evaluation、企业规范（错误信封/审计/日志） |
| W17–20 | OpenTelemetry、Langfuse、SkyWalking、Prometheus + Grafana |
| W21–23 | 医疗 SaaS 起步：多租户 + SSO、患者分析 Agent 1、HITL 审批、记忆生命周期 |
| W24–25 | 运营分析 Agent 2、随访 Agent 4、知识库 Agent 3 |
| W26–28 | 上线收口、对账/提醒/指标、用户停用与审计 |
| W29–31 | 前端 9 页、企业页、前端 CI/冒烟、真 SSE 流式 |
| W32–34 | PDF/OCR 入库作业 + 节点视图、分批 OCR + 可观测、额度耗尽自动重试 |

## 9. 常见问题（问知识库时可对照）

- **为什么模型不直接查数据库？** 模型只输出工具调用意图，真正执行的是受权限/脱敏/埋点保护的 `ToolPort`，
  数据域（patientId）在工具层再校验一次。
- **为什么有 `degraded` 字段？** 模型不可用时返回规则模板/原文摘录并显式标记，不静默失败、不编造。
- **为什么要审批？** HIGH 风险患者报告属于必须人工确认的动作；审批通过后才写记忆/随访任务，决策不调模型。
- **知识库为什么有时答"没有检索到"？** 该问题在绑定知识库切片中相似度不足；知识问答在 0 命中时不会调模型。
- **额度耗尽怎么办？** 企业端 OCR 429 会落 `QUOTA_EXHAUSTED` 并按 5m/15m/1h 自动重试（最多 3 次）；
  预算用尽后页面提示人工"立即重试"。
