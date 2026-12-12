import { describe, expect, it } from 'vitest';
import { formatClock, parseJson, retryHintText, truncate } from './format';

describe('format', () => {
  it('parses valid json and returns null for invalid', () => {
    expect(parseJson<{ a: number }>('{"a":1}')?.a).toBe(1);
    expect(parseJson('not-json')).toBeNull();
    expect(parseJson('')).toBeNull();
    expect(parseJson(null)).toBeNull();
  });

  it('truncates long text', () => {
    expect(truncate('abcdef', 3)).toBe('abc…');
    expect(truncate('abc', 3)).toBe('abc');
    expect(truncate(null)).toBe('');
  });

  it('formats clock and empty values', () => {
    expect(formatClock('2026-12-12T14:35:00')).toBe('14:35');
    expect(formatClock('')).toBe('-');
    expect(formatClock(null)).toBe('-');
  });

  it('describes quota retry schedule', () => {
    expect(
      retryHintText({
        status: 'FAILED',
        errorCode: 'QUOTA_EXHAUSTED',
        retryCount: 2,
        nextRetryAt: '2026-12-12T14:35:00'
      })
    ).toContain('已安排在 14:35 自动重试（第 2 次）');
  });

  it('warns when quota retry budget is exhausted', () => {
    const text = retryHintText({
      status: 'FAILED',
      errorCode: 'QUOTA_EXHAUSTED',
      retryCount: 3,
      nextRetryAt: null
    });
    expect(text).toContain('自动重试已用尽（3 次）');
  });

  it('returns empty hint for non-retryable states', () => {
    expect(retryHintText({ status: 'RUNNING' })).toBe('');
    expect(retryHintText({ status: 'FAILED', errorCode: 'INTERNAL' })).toBe('');
    expect(retryHintText({ status: 'FAILED', errorCode: 'OCR_FAILED' })).toContain('OCR 识别失败');
  });
});
