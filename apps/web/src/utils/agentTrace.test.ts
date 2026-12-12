import { describe, expect, it } from 'vitest';
import type { ExecutionRecord, ExecutionStatus } from '@/api/types';
import {
  executionDurationMs,
  executionStages,
  extractSteps,
  summarizeOutput
} from './agentTrace';

function record(status: ExecutionStatus, output: Record<string, unknown> = {}): ExecutionRecord {
  return {
    executionId: 'e1',
    userId: 1,
    tenantKey: 'default',
    agentKey: 'patient-analysis',
    agentType: 'PATIENT_ANALYSIS',
    status,
    inputJson: '{"patientId":"P001"}',
    outputJson: JSON.stringify(output),
    model: 'fake',
    usage: { promptTokens: 1, completionTokens: 2, totalTokens: 3 },
    errorMessage: '',
    startedAt: '2026-12-12T08:00:00Z',
    finishedAt: '2026-12-12T08:00:02Z'
  };
}

describe('agentTrace', () => {
  it('extracts patient-analysis steps (agent + summary)', () => {
    const output = {
      steps: [
        { stepNo: 1, agent: 'patient_lookup', summary: 'loaded patient P001' },
        { stepNo: 2, agent: 'risk_analysis', summary: 'risk=MEDIUM' }
      ]
    };
    const steps = extractSteps(JSON.stringify(output));
    expect(steps).toHaveLength(2);
    expect(steps[0].label).toBe('patient_lookup');
    expect(steps[1].summary).toBe('risk=MEDIUM');
  });

  it('extracts knowledge-qa steps (step + summary) and framework-react tool steps', () => {
    const qa = extractSteps(
      JSON.stringify({ steps: [{ stepNo: 1, step: 'knowledge_search', summary: 'hits=2' }] })
    );
    expect(qa[0].label).toBe('knowledge_search');

    const react = extractSteps(
      JSON.stringify({
        steps: [{ stepNo: 1, tool: 'PatientLookupTool', arguments: '{}', observation: '{"ok":true}' }]
      })
    );
    expect(react[0].label).toBe('PatientLookupTool');
    expect(react[0].observation).toContain('ok');
    expect(react[0].summary).toContain('ok');
  });

  it('ignores invalid or missing json', () => {
    expect(extractSteps('not-json')).toEqual([]);
    expect(extractSteps(null)).toEqual([]);
    expect(summarizeOutput('not-json').steps).toEqual([]);
  });

  it('summarizes citations, degradation, risk and approval', () => {
    const facts = summarizeOutput(
      JSON.stringify({
        hitCount: 2,
        citations: [{}, {}],
        degraded: true,
        riskLevel: 'HIGH',
        approvalId: 'a1',
        anomalies: [{}]
      })
    );
    expect(facts.hitCount).toBe(2);
    expect(facts.citationCount).toBe(2);
    expect(facts.degraded).toBe(true);
    expect(facts.riskLevel).toBe('HIGH');
    expect(facts.approvalRequired).toBe(true);
    expect(facts.anomalyCount).toBe(1);
  });

  it('maps terminal status to stage states', () => {
    expect(executionStages(record('COMPLETED')).map((s) => s.state)).toEqual([
      'done',
      'done',
      'done',
      'done',
      'done'
    ]);
    expect(executionStages(record('PENDING_APPROVAL')).map((s) => s.state)).toEqual([
      'done',
      'done',
      'done',
      'waiting',
      'skipped'
    ]);
    expect(executionStages(record('FAILED')).map((s) => s.state)).toEqual([
      'done',
      'done',
      'failed',
      'skipped',
      'done'
    ]);
    expect(executionStages(null).every((s) => s.state === 'idle')).toBe(true);
  });

  it('computes duration safely', () => {
    expect(executionDurationMs(record('COMPLETED'))).toBe(2000);
    expect(executionDurationMs(null)).toBeNull();
    expect(executionDurationMs({ ...record('FAILED'), finishedAt: null })).toBeNull();
  });
});
