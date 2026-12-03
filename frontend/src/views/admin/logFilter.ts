import type { CallLogQuery } from '@/api/callLogs';

export interface LogFilterFormState {
  userId: string;
  projectId: string;
  configId: string;
  modelName: string;
  callType: string;
  status: string;
  timeRange: [Date, Date] | null;
}

export function createEmptyLogFilter(): LogFilterFormState {
  return {
    userId: '',
    projectId: '',
    configId: '',
    modelName: '',
    callType: '',
    status: '',
    timeRange: null
  };
}

export function buildCallLogQueryParams(
  state: LogFilterFormState,
  page: number,
  size: number
): CallLogQuery {
  const params: CallLogQuery = {
    page: Math.max(0, page),
    size: Math.max(1, size)
  };
  if (state.userId) params.userId = state.userId;
  if (state.projectId) params.projectId = state.projectId;
  if (state.configId) params.configId = state.configId;
  if (state.modelName.trim()) params.modelName = state.modelName.trim();
  if (state.callType) params.callType = state.callType;
  if (state.status) params.status = state.status;
  if (state.timeRange && state.timeRange.length === 2) {
    params.from = state.timeRange[0].toISOString();
    params.to = state.timeRange[1].toISOString();
  }
  return params;
}

export function formatTokenPair(prompt: number | null, completion: number | null): string {
  if (prompt === null && completion === null) {
    return '-';
  }
  const inVal = prompt ?? '-';
  const outVal = completion ?? '-';
  return `${inVal} / ${outVal}`;
}

export function formatLatency(ms: number): string {
  return `${ms} ms`;
}
