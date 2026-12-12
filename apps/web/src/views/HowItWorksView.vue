<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { message } from 'ant-design-vue';
import { listAgents, listKnowledgeBindings, runAgent } from '@/api/platform';
import type { AgentDefinition, ExecutionRecord, KnowledgeBinding } from '@/api/types';
import { ApiError } from '@/api/http';
import { useAuthStore } from '@/stores/auth';
import { canRunAgents, runDeniedReason } from '@/utils/permissions';
import {
  executionDurationMs,
  executionStages,
  summarizeOutput,
  type StageState
} from '@/utils/agentTrace';
import { formatTime, parseJson } from '@/utils/format';
import PageHeader from '@/components/PageHeader.vue';

/* ---------- 静态原理内容（与后端类一一对应，改代码时同步改这里） ---------- */

interface StageDoc {
  no: string;
  title: string;
  desc: string;
  code: string;
  fail: string;
}

const STAGES: StageDoc[] = [
  {
    no: '①',
    title: '接入 + 预检',
    desc: '登录态校验（Sa-Token）→ Agent RBAC → patientId 数据域 → Guardrail 入参 → Agent 注册/启用。预检在请求线程同步完成，失败直接 401/403/404/400，不消耗 token。',
    code: 'PlatformExecutionController\nPlatformExecutionRunner.prepare\nPlatformPermissionChecker / PlatformGuardrailService',
    fail: '任何一项不过 → 直接返回错误信封，不写 RUNNING、不调模型'
  },
  {
    no: '②',
    title: '执行编排',
    desc: '生成 executionId，落 RUNNING 记录，开 trace/span（agent.run），把用户上下文放进 PlatformSecurityContext，再按 agentType 分派。',
    code: 'PlatformExecutionRunner.execute\nPlatformExecutionRecorder / AgentObservabilityPort\nPlatformSecurityContext.beginPlatformRun',
    fail: '落库失败 → 500；span 建不起来不影响主流程（observe 装饰器降级）'
  },
  {
    no: '③',
    title: 'Agent 运行时',
    desc: '按类型走不同运行时：Graph ReAct 循环、固定 Workflow、多 Agent 路由、患者分析（工具+规则+一次模型）、知识库 RAG、运营统计、随访计划。所有工具调用都经过同一条装饰器链。',
    code: 'PlatformAgentRunner → FrameworkAgentGraph / PatientAnalysisAgent / KnowledgeQaAgent …\nToolPort 链：Observable → Authorizing → Guardrail → ToolRegistry',
    fail: '工具/模型异常 → 记录 FAILED + errorMessage + 审计 + 指标，并原样抛出'
  },
  {
    no: '④',
    title: '输出治理与终态',
    desc: '输出 Map 脱敏（Guardrail sanitize）；需要人工审批的（HIGH 风险患者分析）落 PENDING_APPROVAL 而不是 COMPLETED；其余落 COMPLETED。',
    code: 'PlatformGuardrailService.sanitizeRunOutput\nPlatformExecutionPendingApproval / recorder.completed',
    fail: '脱敏失败按异常处理；审批未配置时显式报错而不是静默通过'
  },
  {
    no: '⑤',
    title: '落库 / 审计 / 指标',
    desc: '执行记录（inputJson/outputJson/model/usage/耗时/tenantKey）落库；写 AGENT_RUN 审计；记录 token、耗时、LLM span 与成本；流式端点把 meta→delta→final 写给浏览器。',
    code: 'ExecutionRecordPort / AuditLogPort / AgentObservabilityPort\nSseRunEventSink（仅 /runs/stream）',
    fail: '审计写失败只 WARN（不影响结果）；流式断连 → 取消上游、记录 CANCELLED'
  }
];

const TOOL_CHAIN = [
  { name: 'ObservableToolPort', note: '打 tool.call span / 指标 / Langfuse', layer: '观测' },
  { name: 'AuthorizingToolPort', note: 'Tool RBAC + 参数里的 patientId 数据域', layer: '安全' },
  { name: 'GuardrailToolPort', note: '工具入参/出参校验与脱敏', layer: '安全' },
  { name: 'ToolRegistry', note: '按名字找 Tool 并解析参数', layer: '领域' },
  { name: '具体 Tool', note: 'PatientLookup / ReportLookup / HealthMetric / KnowledgeSearch', layer: '数据' }
];

const MECHANISMS = [
  {
    title: 'ReAct 循环（Graph）',
    body: 'START → agent（模型带工具定义）→ 有 toolCalls 就到 tools 节点执行 → 结果作为 tool 消息回填 → 再进 agent；模型不再要工具就 END。节点自检 maxIterations，超限抛 AgentLoopExceededException。',
    code: 'FrameworkAgentGraph'
  },
  {
    title: '工具调用只有一个咽喉点',
    body: '所有 Agent 都通过 ToolPort 执行工具；权限、脱敏、埋点都挂在这条装饰器链上，换 Agent 也不会绕过。',
    code: 'AppConfiguration#observableToolPort'
  },
  {
    title: 'RAG：先检索，再生成，带引用',
    body: '知识库问答先校验租户绑定（未绑定/禁用/已删 → 调模型前就 404）→ KnowledgeSearchTool 只读检索企业切片 → RagContextAssembler 拼上下文 → 平台模型生成答案。0 命中不调模型；模型失败降级为原文摘录并标 degraded。',
    code: 'KnowledgeQaUseCase / KnowledgeQaAgent'
  },
  {
    title: '长期记忆：范围由服务端推导',
    body: '记忆按 tenantKey + userId + patientId 隔离；scope 从登录态推导后传给用例，领域层拿不到 scope 就不写。HIGH 风险先审批，批准后才写随访记忆。',
    code: 'PlatformMemoryUseCase / PlatformExecutionPendingApproval'
  },
  {
    title: 'HITL：HIGH 风险必须人工确认',
    body: '患者分析规则判定 HIGH（演示患者 P002）→ 执行记录落 PENDING_APPROVAL + 待审任务；批准后写记忆/随访任务，拒绝则不写。决策在审批页完成，不调用模型。',
    code: 'PlatformApprovalUseCase / ApprovalsView'
  },
  {
    title: '可观测：一次执行一条链路',
    body: '每个请求有 traceId；agent.run / llm.chat / tool.call 三类 span；token 与成本进指标与 Langfuse。执行记录里的 model/usage 是账单口径。',
    code: 'ObservabilityConfiguration / LangfuseGenerationSupport'
  }
];

const CODE_MAP = [
  { ability: 'HTTP 入口', code: 'PlatformExecutionController / PlatformExecutionStreamController', note: '同步 + SSE' },
  { ability: '执行编排', code: 'PlatformExecutionRunner', note: '预检 → RUNNING → 执行 → 终态' },
  { ability: '权限 / 数据域', code: 'PlatformPermissionChecker', note: 'Agent、Tool、patientId、记录归属' },
  { ability: 'Guardrail', code: 'PlatformGuardrailService + GuardrailPort', note: '入参校验、输出脱敏' },
  { ability: 'Agent 分派', code: 'PlatformAgentRunner', note: '7 种 agentType 路由' },
  { ability: 'Graph ReAct', code: 'FrameworkAgentGraph', note: 'agent → tools → agent' },
  { ability: '患者分析', code: 'PatientAnalysisUseCase + PatientAnalysisAgent', note: '工具 + 规则风险 + 模型' },
  { ability: '知识库 RAG', code: 'KnowledgeQaUseCase + KnowledgeQaAgent', note: '检索 → 上下文 → 引用' },
  { ability: '记忆 / 审批', code: 'PlatformMemoryUseCase / PlatformApprovalUseCase', note: '隔离与 HITL' },
  { ability: '执行记录', code: 'ExecutionRecordPort（Jdbc/InMemory）', note: 'tenantKey + token + 耗时' },
  { ability: '模型适配器', code: 'ai-core ChatModelPort（OpenAI 兼容 / Spring AI）', note: '换厂商只换适配器' }
];

const WEEK_MAP = [
  { week: 'W5–8', ability: 'Tool Calling + Graph ReAct（framework-react）' },
  { week: 'W9–10', ability: '固定 Workflow + HITL 暂停/恢复（patient-risk）' },
  { week: 'W11', ability: 'Supervisor 多 Agent（medical-assistant）' },
  { week: 'W13–16', ability: 'RBAC / Guardrail / 统一错误信封 / 审计落库' },
  { week: 'W17–20', ability: 'OTel span + Prometheus + Langfuse + SkyWalking' },
  { week: 'W21', ability: '患者分析 Agent 1 + 长期记忆（租户/用户隔离）' },
  { week: 'W23', ability: 'HIGH 风险审批 + 记忆 TTL/删除/向量重建' },
  { week: 'W24', ability: '运营分析 Agent 2 + 随访 Agent 4' },
  { week: 'W25', ability: '知识库问答 Agent 3（包装企业 RAG）' },
  { week: 'W31', ability: '真流式 SSE（meta → delta → final）' },
  { week: 'W32–34', ability: '入库作业/分批 OCR/额度重试（企业端）' }
];

const STAGE_COLORS: Record<StageState, string> = {
  done: 'green',
  failed: 'red',
  cancelled: 'orange',
  waiting: 'blue',
  skipped: 'gray',
  idle: 'gray'
};

/* ---------- 跑一次（真实调用） ---------- */

const auth = useAuthStore();
const agents = ref<AgentDefinition[]>([]);
const bindings = ref<KnowledgeBinding[]>([]);
const selectedKey = ref('patient-analysis');
const running = ref(false);
const error = ref('');
const result = ref<ExecutionRecord | null>(null);
const elapsedMs = ref<number | null>(null);

const form = reactive({
  patientId: 'P001',
  task: '',
  windowDays: 7,
  knowledgeBaseId: undefined as number | undefined,
  question: '糖尿病患者的随访频率是多少？'
});

const currentAgent = computed(() => agents.value.find((item) => item.agentKey === selectedKey.value));
const agentType = computed(() => currentAgent.value?.agentType ?? 'PATIENT_ANALYSIS');
const canRun = computed(() => canRunAgents(auth.user?.roleKey));
const deniedReason = computed(() => runDeniedReason(auth.user?.roleKey));
const boundBases = computed(() =>
  bindings.value.filter((item) => item.enabled && item.syncStatus !== 'MISSING')
);
const stages = computed(() => executionStages(result.value));
const facts = computed(() => summarizeOutput(result.value?.outputJson ?? null));
const durationMs = computed(() => elapsedMs.value ?? executionDurationMs(result.value));
const inputJson = computed(() => {
  const record = result.value;
  if (!record) {
    return null;
  }
  return parseJson<Record<string, unknown>>(record.inputJson);
});
const inputPretty = computed(() =>
  inputJson.value ? JSON.stringify(inputJson.value, null, 2) : '-'
);
const outputPretty = computed(() => {
  const record = result.value;
  if (!record) {
    return '-';
  }
  const parsed = parseJson<Record<string, unknown>>(record.outputJson);
  return parsed ? JSON.stringify(parsed, null, 2) : record.outputJson;
});

async function load(): Promise<void> {
  error.value = '';
  try {
    agents.value = await listAgents();
    const list = await listKnowledgeBindings();
    bindings.value = list.items;
    const first = boundBases.value[0];
    if (first) {
      form.knowledgeBaseId = first.knowledgeBaseId;
    }
  } catch (e) {
    error.value = e instanceof ApiError ? e.message : 'Agent 列表加载失败';
  }
}

function validate(): string | null {
  if (!canRun.value) {
    return deniedReason.value;
  }
  switch (agentType.value) {
    case 'KNOWLEDGE_QA':
      if (!form.knowledgeBaseId) {
        return '请选择已绑定且 ACTIVE 的知识库';
      }
      return form.question.trim() ? null : '请输入问题';
    case 'OPERATIONS_ANALYSIS':
      return null;
    case 'FRAMEWORK_REACT':
      return form.task.trim() ? null : '请输入任务描述';
    default:
      return form.patientId.trim() ? null : '请输入患者编号';
  }
}

function buildInput(): Record<string, unknown> {
  const input: Record<string, unknown> = {};
  if (form.task.trim()) {
    input.task = form.task.trim();
  }
  switch (agentType.value) {
    case 'KNOWLEDGE_QA':
      input.knowledgeBaseId = form.knowledgeBaseId;
      input.question = form.question.trim();
      break;
    case 'OPERATIONS_ANALYSIS':
      input.windowDays = form.windowDays;
      break;
    case 'FRAMEWORK_REACT':
      break;
    default:
      input.patientId = form.patientId.trim();
  }
  return input;
}

async function submit(): Promise<void> {
  const invalid = validate();
  if (invalid) {
    message.warning(invalid);
    return;
  }
  running.value = true;
  error.value = '';
  result.value = null;
  elapsedMs.value = null;
  const started = performance.now();
  try {
    result.value = await runAgent(selectedKey.value, buildInput());
    elapsedMs.value = Math.round(performance.now() - started);
    if (result.value.status === 'PENDING_APPROVAL') {
      message.info('HIGH 风险：已进入人工审批，批准后才写记忆/随访任务');
    }
  } catch (e) {
    error.value = e instanceof ApiError ? e.message : '运行失败';
  } finally {
    running.value = false;
  }
}

function usePreset(patientId: string): void {
  form.patientId = patientId;
}

onMounted(() => void load());
</script>

<template>
  <div>
    <PageHeader
      title="Agent 工程原理"
      subtitle="从一次 HTTP 请求到一条执行记录：本项目 Agent 运行时的真实链路（W5–W34）"
    />

    <a-alert
      type="info"
      show-icon
      style="margin-bottom: 16px"
      message="这一页分两半：上半是固定原理（每一步都对应真实类名）；下半可以真的跑一次 Agent，看它返回的执行记录、工具轨迹和字段含义。"
    />

    <!-- 一、五个阶段 -->
    <a-card title="一次 Agent 运行的五个阶段" class="page-card">
      <a-row :gutter="[12, 12]">
        <a-col v-for="stage in STAGES" :key="stage.no" :xs="24" :md="12" :xl="8">
          <div class="stage-card">
            <div class="stage-head">
              <span class="stage-no">{{ stage.no }}</span>
              <strong>{{ stage.title }}</strong>
            </div>
            <p class="stage-desc">{{ stage.desc }}</p>
            <pre class="mono stage-code">{{ stage.code }}</pre>
            <div class="stage-fail">失败时：{{ stage.fail }}</div>
          </div>
        </a-col>
      </a-row>
    </a-card>

    <!-- 二、工具链 -->
    <a-card title="工具调用的唯一咽喉点（装饰器洋葱）" class="page-card">
      <div class="chain">
        <div v-for="(node, index) in TOOL_CHAIN" :key="node.name" class="chain-item">
          <div class="chain-node">
            <a-tag color="blue">{{ node.layer }}</a-tag>
            <div class="mono chain-name">{{ node.name }}</div>
            <div class="chain-note">{{ node.note }}</div>
          </div>
          <span v-if="index < TOOL_CHAIN.length - 1" class="chain-arrow">→</span>
        </div>
      </div>
      <a-alert
        type="warning"
        show-icon
        style="margin-top: 12px"
        message="换 Agent、加工具都不会绕过这条链：权限（Authorizing）和脱敏（Guardrail）挂在这里，而不是散落在各个 Agent 里。"
      />
    </a-card>

    <!-- 三、跑一次 -->
    <a-card title="跑一次：看真实执行过程" class="page-card">
      <a-form layout="vertical">
        <a-row :gutter="12">
          <a-col :xs="24" :md="8">
            <a-form-item label="Agent">
              <a-select
                v-model:value="selectedKey"
                :options="agents.map((item) => ({ value: item.agentKey, label: `${item.name}（${item.agentType}）` }))"
              />
            </a-form-item>
          </a-col>

          <template v-if="agentType === 'KNOWLEDGE_QA'">
            <a-col :xs="24" :md="8">
              <a-form-item label="知识库（已绑定）">
                <a-select
                  v-model:value="form.knowledgeBaseId"
                  placeholder="先在企业端建库并导入绑定"
                  :options="
                    boundBases.map((item) => ({
                      value: item.knowledgeBaseId,
                      label: `${item.name} (#${item.knowledgeBaseId})`
                    }))
                  "
                />
              </a-form-item>
            </a-col>
            <a-col :xs="24" :md="8">
              <a-form-item label="问题">
                <a-input v-model:value="form.question" />
              </a-form-item>
            </a-col>
          </template>

          <template v-else-if="agentType === 'OPERATIONS_ANALYSIS'">
            <a-col :xs="24" :md="8">
              <a-form-item label="统计窗口（天）">
                <a-input-number v-model:value="form.windowDays" :min="1" :max="90" style="width: 100%" />
              </a-form-item>
            </a-col>
          </template>

          <template v-else-if="agentType === 'FRAMEWORK_REACT'">
            <a-col :xs="24" :md="16">
              <a-form-item label="任务（模型会自己决定调哪个工具）">
                <a-input v-model:value="form.task" placeholder="例如：查一下 P001 的血糖并给出建议" />
              </a-form-item>
            </a-col>
          </template>

          <template v-else>
            <a-col :xs="24" :md="6">
              <a-form-item label="患者编号">
                <a-input v-model:value="form.patientId" />
              </a-form-item>
            </a-col>
            <a-col :xs="24" :md="2">
              <a-form-item label="演示">
                <a-space direction="vertical" size="small">
                  <a-button size="small" @click="usePreset('P001')">P001</a-button>
                  <a-button size="small" danger @click="usePreset('P002')">P002</a-button>
                </a-space>
              </a-form-item>
            </a-col>
            <a-col :xs="24" :md="16">
              <a-form-item label="任务描述（可空）">
                <a-input v-model:value="form.task" placeholder="空则用默认任务" />
              </a-form-item>
            </a-col>
          </template>
        </a-row>

        <a-space>
          <a-button
            type="primary"
            :loading="running"
            :disabled="!canRun"
            @click="submit"
          >
            运行并观察
          </a-button>
          <a-tag v-if="durationMs !== null" color="geekblue">本次耗时 {{ durationMs }} ms</a-tag>
          <span v-if="!canRun" class="muted">{{ deniedReason }}</span>
        </a-space>
      </a-form>

      <a-alert
        v-if="agentType === 'PATIENT_ANALYSIS' || agentType === 'FOLLOW_UP'"
        type="warning"
        show-icon
        style="margin-top: 12px"
        message="P002 是 HIGH 风险演示患者：患者分析会进入 PENDING_APPROVAL（人工审批后才写记忆）；P001 是常规中风险。真实调用会消耗 token。"
      />
      <a-alert v-if="error" type="error" :message="error" show-icon style="margin-top: 12px" />

      <template v-if="result">
        <a-divider />
        <div class="result-head">
          <div>
            <strong>执行记录</strong>
            <div class="mono muted">{{ result.executionId }}</div>
          </div>
          <a-space>
            <a-tag :color="result.status === 'COMPLETED' ? 'green' : result.status === 'PENDING_APPROVAL' ? 'blue' : 'red'">
              {{ result.status }}
            </a-tag>
            <a-tag>{{ result.agentType }}</a-tag>
          </a-space>
        </div>

        <a-descriptions :column="3" size="small" style="margin: 12px 0">
          <a-descriptions-item label="模型">{{ result.model || '-' }}</a-descriptions-item>
          <a-descriptions-item label="Token">
            {{ result.usage?.promptTokens ?? 0 }} + {{ result.usage?.completionTokens ?? 0 }}
            = {{ result.usage?.totalTokens ?? 0 }}
          </a-descriptions-item>
          <a-descriptions-item label="租户">{{ result.tenantKey }}</a-descriptions-item>
          <a-descriptions-item label="开始">{{ formatTime(result.startedAt) }}</a-descriptions-item>
          <a-descriptions-item label="结束">{{ formatTime(result.finishedAt) }}</a-descriptions-item>
          <a-descriptions-item label="错误">{{ result.errorMessage || '-' }}</a-descriptions-item>
        </a-descriptions>

        <a-row :gutter="[16, 16]">
          <a-col :xs="24" :lg="10">
            <div class="block-title">阶段状态（按终态推断）</div>
            <a-timeline>
              <a-timeline-item
                v-for="stage in stages"
                :key="stage.key"
                :color="STAGE_COLORS[stage.state]"
              >
                <span>{{ stage.title }}</span>
                <a-tag size="small" :color="STAGE_COLORS[stage.state]" style="margin-left: 8px">
                  {{ stage.state }}
                </a-tag>
              </a-timeline-item>
            </a-timeline>
          </a-col>

          <a-col :xs="24" :lg="14">
            <div class="block-title">工具 / 步骤轨迹（来自 outputJson.steps）</div>
            <a-empty v-if="facts.steps.length === 0" description="该 Agent 没有 steps 字段（或未产生步骤）" />
            <a-timeline v-else>
              <a-timeline-item v-for="step in facts.steps" :key="step.stepNo" color="blue">
                <strong>{{ step.stepNo }}. {{ step.label }}</strong>
                <div class="muted step-summary">{{ step.summary }}</div>
              </a-timeline-item>
            </a-timeline>

            <a-space wrap style="margin-top: 8px">
              <a-tag v-if="facts.hitCount !== null">命中 {{ facts.hitCount }}</a-tag>
              <a-tag v-if="facts.citationCount > 0" color="blue">引用 {{ facts.citationCount }} 条</a-tag>
              <a-tag v-if="facts.degraded" color="orange">降级：规则/摘录</a-tag>
              <a-tag v-if="facts.riskLevel" color="purple">风险 {{ facts.riskLevel }}</a-tag>
              <a-tag v-if="facts.anomalyCount > 0" color="volcano">异常 {{ facts.anomalyCount }} 条</a-tag>
              <a-tag v-if="facts.approvalRequired || result.status === 'PENDING_APPROVAL'" color="gold">
                待人工审批
              </a-tag>
            </a-space>
            <div v-if="result.status === 'PENDING_APPROVAL'" style="margin-top: 8px">
              <router-link to="/approvals">去「审批」页处理 →</router-link>
            </div>
          </a-col>
        </a-row>

        <a-collapse ghost style="margin-top: 12px">
          <a-collapse-panel v-if="facts.report" key="report" header="模型报告正文">
            <pre class="pre-wrap">{{ facts.report }}</pre>
          </a-collapse-panel>
          <a-collapse-panel v-if="facts.answer" key="answer" header="模型答案正文">
            <pre class="pre-wrap">{{ facts.answer }}</pre>
          </a-collapse-panel>
          <a-collapse-panel key="input" header="inputJson（请求入参）">
            <pre class="pre-wrap mono">{{ inputPretty }}</pre>
          </a-collapse-panel>
          <a-collapse-panel key="output" header="outputJson（结构化输出）">
            <pre class="pre-wrap mono">{{ outputPretty }}</pre>
          </a-collapse-panel>
        </a-collapse>
      </template>
    </a-card>

    <!-- 四、机制速查 -->
    <a-card title="六个关键机制" class="page-card">
      <a-row :gutter="[12, 12]">
        <a-col v-for="item in MECHANISMS" :key="item.title" :xs="24" :md="12" :xl="8">
          <div class="mech-card">
            <strong>{{ item.title }}</strong>
            <p>{{ item.body }}</p>
            <div class="mono muted">{{ item.code }}</div>
          </div>
        </a-col>
      </a-row>
    </a-card>

    <!-- 五、代码地图 -->
    <a-card title="代码地图：能力 → 类 → 职责" class="page-card">
      <a-table
        :data-source="CODE_MAP"
        :columns="[
          { title: '能力', dataIndex: 'ability', key: 'ability', width: 160 },
          { title: '类 / 文件', dataIndex: 'code', key: 'code' },
          { title: '职责', dataIndex: 'note', key: 'note', width: 220 }
        ]"
        :pagination="false"
        row-key="ability"
        size="small"
      />
    </a-card>

    <!-- 六、周次 -->
    <a-card title="能力是长出来的：周次对应" class="page-card">
      <a-row :gutter="[12, 8]">
        <a-col v-for="item in WEEK_MAP" :key="item.week" :xs="24" :md="12">
          <div class="week-row">
            <a-tag color="geekblue">{{ item.week }}</a-tag>
            <span>{{ item.ability }}</span>
          </div>
        </a-col>
      </a-row>
      <a-divider />
      <div class="muted">
        想看代码细节：<span class="mono">apps/spring-ai-alibaba-agent</span>（平台运行时）+
        <span class="mono">libs/ai-core</span>（模型/工具/检索契约）+
        <span class="mono">apps/enterprise-knowledge-agent</span>（企业入库）。
        完整说明见仓库 <span class="mono">docs/agent-internals.md</span>。
      </div>
    </a-card>
  </div>
</template>

<style scoped>
.stage-card,
.mech-card {
  height: 100%;
  border: 1px solid #f0f0f0;
  border-radius: 8px;
  padding: 12px;
  background: #fafafa;
}
.stage-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}
.stage-no {
  color: #1677ff;
  font-weight: 700;
}
.stage-desc {
  color: #434343;
  font-size: 13px;
  margin: 0 0 8px;
}
.stage-code {
  white-space: pre-wrap;
  word-break: break-word;
  background: #fff;
  border: 1px solid #f0f0f0;
  border-radius: 6px;
  padding: 8px;
  font-size: 11px;
  color: #595959;
  margin: 0 0 8px;
}
.stage-fail {
  font-size: 12px;
  color: #d4380d;
}
.chain {
  display: flex;
  flex-wrap: wrap;
  align-items: stretch;
  gap: 8px;
}
.chain-item {
  display: flex;
  align-items: center;
  gap: 8px;
}
.chain-node {
  border: 1px solid #d6e4ff;
  background: #f0f7ff;
  border-radius: 8px;
  padding: 8px 10px;
  min-width: 180px;
}
.chain-name {
  font-size: 12px;
  margin: 4px 0;
}
.chain-note {
  font-size: 11px;
  color: #8c8c8c;
}
.chain-arrow {
  color: #8c8c8c;
}
.result-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.block-title {
  font-weight: 600;
  margin-bottom: 8px;
}
.step-summary {
  font-size: 12px;
  word-break: break-all;
}
.mech-card p {
  color: #434343;
  font-size: 13px;
  margin: 6px 0;
}
.week-row {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
}
.muted {
  color: #8c8c8c;
  font-size: 12px;
}
.mono {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
}
.pre-wrap {
  white-space: pre-wrap;
  word-break: break-word;
  font-size: 12px;
  margin: 0;
}
</style>
