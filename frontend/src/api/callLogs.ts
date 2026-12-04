import { http } from './http';

export interface CallLogItem {
  id: string;
  callType: 'ASK' | 'TEST';
  userId: string | null;
  username: string | null;
  projectId: string | null;
  projectName: string | null;
  conversationId: string | null;
  configId: string | null;
  configName: string | null;
  modelName: string;
  protocol: string;
  promptTokens: number | null;
  completionTokens: number | null;
  latencyMs: number;
  status: 'SUCCESS' | 'FAILED' | 'TRUNCATED';
  error: string | null;
  createdAt: string;
}

export interface CallLogPage {
  items: CallLogItem[];
  total: number;
  page: number;
  size: number;
}

export interface CallLogQuery {
  userId?: string;
  projectId?: string;
  configId?: string;
  modelName?: string;
  callType?: string;
  status?: string;
  from?: string;
  to?: string;
  page?: number;
  size?: number;
}

export async function listCallLogsApi(query: CallLogQuery): Promise<CallLogPage> {
  const { data } = await http.get<CallLogPage>('/admin/call-logs', { params: query });
  return data;
}

export async function getCallLogDetailApi(id: string): Promise<CallLogItem> {
  const { data } = await http.get<CallLogItem>(`/admin/call-logs/${id}`);
  return data;
}
