import dayjs from 'dayjs';

/** 把后端 ISO/UTC 时间格式化为本地时间；空值返回 “-”。 */
export function formatTime(value?: string | null): string {
  if (!value) {
    return '-';
  }
  const parsed = dayjs(value);
  return parsed.isValid() ? parsed.format('YYYY-MM-DD HH:mm:ss') : String(value);
}

/** 只显示日期。 */
export function formatDate(value?: string | null): string {
  if (!value) {
    return '-';
  }
  const parsed = dayjs(value);
  return parsed.isValid() ? parsed.format('YYYY-MM-DD') : String(value);
}

/** 安全解析后端返回的 JSON 字符串（非法时返回 null，不抛）。 */
export function parseJson<T>(value?: string | null): T | null {
  if (!value || !value.trim()) {
    return null;
  }
  try {
    return JSON.parse(value) as T;
  } catch {
    return null;
  }
}

/** 截断长文本，保留尾部省略号。 */
export function truncate(text: string | null | undefined, max = 80): string {
  const value = text ?? '';
  return value.length > max ? `${value.slice(0, max)}…` : value;
}

/** token 用量展示。 */
export function tokenText(usage?: { totalTokens?: number } | null): string {
  return usage?.totalTokens ? String(usage.totalTokens) : '0';
}

/** 只显示时分（如"14:35"），用于下次重试时间。 */
export function formatClock(value?: string | null): string {
  if (!value) {
    return '-';
  }
  const parsed = dayjs(value);
  return parsed.isValid() ? parsed.format('HH:mm') : String(value);
}

/** 入库作业的失败/重试提示文案所需字段（与后端 DTO 同构）。 */
export interface IngestRetryState {
  status: string;
  errorCode?: string;
  retryCount?: number;
  retryAfterSeconds?: number;
  nextRetryAt?: string | null;
}

/**
 * 生成失败/重试提示（Week 34）。
 *
 * <p>额度耗尽分两种：还有排期 → 告知自动重试时间；预算用完 → 要求人工介入。
 * 其它失败返回空串由页面按通用错误展示。</p>
 */
export function retryHintText(job: IngestRetryState): string {
  if (job.status !== 'FAILED') {
    return '';
  }
  if (job.errorCode === 'QUOTA_EXHAUSTED') {
    const attempt = job.retryCount ?? 0;
    if (job.nextRetryAt) {
      return `上游额度不足（OCR 配额），已安排在 ${formatClock(job.nextRetryAt)} 自动重试（第 ${attempt} 次）`;
    }
    return `上游额度不足（OCR 配额），自动重试已用尽（${attempt} 次），请手动重试`;
  }
  if (job.errorCode === 'OCR_FAILED') {
    return 'OCR 识别失败（可手动重试）';
  }
  return '';
}
