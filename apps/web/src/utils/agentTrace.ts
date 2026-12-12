import type { ExecutionRecord } from '@/api/types';

/**
 * 执行轨迹解析（Week 34 原理页）。
 *
 * <p>后端不同 Agent 的 {@code outputJson.steps} 结构不同：
 * 患者分析/随访是 {@code {stepNo, agent, summary}}，知识库问答是 {@code {stepNo, step, summary}}，
 * Graph ReAct 是 {@code {stepNo, tool, arguments, observation}}。这里统一成展示用的
 * {@link TraceStep}，避免页面对每种 Agent 各写一套渲染。</p>
 */

export interface TraceStep {
  stepNo: number;
  label: string;
  summary: string;
  tool?: string;
  observation?: string;
}

export interface OutputFacts {
  steps: TraceStep[];
  citationCount: number;
  hitCount: number | null;
  degraded: boolean;
  riskLevel: string | null;
  approvalRequired: boolean;
  anomalyCount: number;
  answer: string;
  report: string;
}

export type StageState = 'done' | 'failed' | 'cancelled' | 'waiting' | 'skipped' | 'idle';

export interface StageView {
  key: string;
  title: string;
  state: StageState;
}

const EMPTY_FACTS: OutputFacts = {
  steps: [],
  citationCount: 0,
  hitCount: null,
  degraded: false,
  riskLevel: null,
  approvalRequired: false,
  anomalyCount: 0,
  answer: '',
  report: ''
};

type JsonRecord = Record<string, unknown>;

function asRecord(value: unknown): JsonRecord | null {
  return typeof value === 'object' && value !== null ? (value as JsonRecord) : null;
}

function asArray(value: unknown): unknown[] {
  return Array.isArray(value) ? value : [];
}

function text(value: unknown): string {
  return typeof value === 'string' ? value : value == null ? '' : String(value);
}

function num(value: unknown): number | null {
  return typeof value === 'number' && Number.isFinite(value) ? value : null;
}

/** 从 outputJson 中提取"工具/步骤"轨迹，兼容三种后端结构。 */
export function extractSteps(outputJson?: string | null): TraceStep[] {
  if (!outputJson || !outputJson.trim()) {
    return [];
  }
  let parsed: unknown;
  try {
    parsed = JSON.parse(outputJson);
  } catch {
    return [];
  }
  const root = asRecord(parsed);
  const rawSteps = root ? asArray(root.steps) : [];
  const steps: TraceStep[] = [];
  rawSteps.forEach((item, index) => {
    const step = asRecord(item);
    if (!step) {
      return;
    }
    const tool = text(step.tool);
    const label = tool || text(step.agent) || text(step.step) || `步骤 ${index + 1}`;
    const observation = text(step.observation);
    const summary = text(step.summary) || observation;
    steps.push({
      stepNo: num(step.stepNo) ?? index + 1,
      label,
      summary,
      tool: tool || undefined,
      observation: observation || undefined
    });
  });
  return steps.sort((left, right) => left.stepNo - right.stepNo);
}

/** 提取页面要展示的关键事实（引用/降级/风险/审批/异常）。 */
export function summarizeOutput(outputJson?: string | null): OutputFacts {
  if (!outputJson || !outputJson.trim()) {
    return { ...EMPTY_FACTS };
  }
  let parsed: unknown;
  try {
    parsed = JSON.parse(outputJson);
  } catch {
    return { ...EMPTY_FACTS };
  }
  const root = asRecord(parsed);
  if (!root) {
    return { ...EMPTY_FACTS };
  }
  return {
    steps: extractSteps(outputJson),
    citationCount: asArray(root.citations).length,
    hitCount: num(root.hitCount),
    degraded: root.degraded === true,
    riskLevel: text(root.riskLevel) || null,
    approvalRequired: Boolean(root.approvalId) || root.approvalRequired === true,
    anomalyCount: asArray(root.anomalies).length,
    answer: text(root.answer),
    report: text(root.report)
  };
}

/**
 * 执行记录 → 五个阶段的展示状态。
 *
 * <p>只能从终态推断：COMPLETED 全绿；PENDING_APPROVAL 停在"输出治理"等人工；
 * FAILED 标在"Agent 运行时"；CANCELLED 标在"落库与观测"。</p>
 */
export function executionStages(record: ExecutionRecord | null): StageView[] {
  const stages: StageView[] = [
    { key: 'intake', title: '① 接入 + 预检', state: 'idle' },
    { key: 'orchestrate', title: '② 执行编排（trace/span）', state: 'idle' },
    { key: 'runtime', title: '③ Agent 运行时（工具/检索/模型）', state: 'idle' },
    { key: 'govern', title: '④ 输出治理与终态', state: 'idle' },
    { key: 'persist', title: '⑤ 落库 / 审计 / 指标', state: 'idle' }
  ];
  if (!record) {
    return stages;
  }
  const set = (upTo: StageState, from = 0, to = stages.length): StageView[] => {
    stages.forEach((stage, index) => {
      if (index >= from && index < to) {
        stage.state = upTo;
      }
    });
    return stages;
  };
  switch (record.status) {
    case 'COMPLETED':
      return set('done');
    case 'PENDING_APPROVAL':
      set('done', 0, 3);
      stages[3].state = 'waiting';
      stages[4].state = 'skipped';
      return stages;
    case 'REJECTED':
      set('done', 0, 3);
      stages[3].state = 'failed';
      stages[4].state = 'done';
      return stages;
    case 'FAILED':
      set('done', 0, 2);
      stages[2].state = 'failed';
      stages[3].state = 'skipped';
      stages[4].state = 'done';
      return stages;
    case 'CANCELLED':
      set('done', 0, 2);
      stages[2].state = 'cancelled';
      stages[3].state = 'skipped';
      stages[4].state = 'done';
      return stages;
    case 'RUNNING':
      set('done', 0, 2);
      stages[2].state = 'waiting';
      stages[3].state = 'skipped';
      stages[4].state = 'skipped';
      return stages;
    default:
      return stages;
  }
}

/** 执行耗时（毫秒）；缺少起止时间返回 null。 */
export function executionDurationMs(record: ExecutionRecord | null): number | null {
  if (!record || !record.startedAt || !record.finishedAt) {
    return null;
  }
  const start = Date.parse(record.startedAt);
  const end = Date.parse(record.finishedAt);
  if (!Number.isFinite(start) || !Number.isFinite(end) || end < start) {
    return null;
  }
  return end - start;
}
