import { http } from './http';

export type LlmProtocol = 'openai' | 'anthropic' | 'gemini';

export interface LlmConfigItem {
  id: string;
  name: string;
  protocol: LlmProtocol;
  baseUrl: string | null;
  apiKeyMasked: string;
  visionStatus?: 'UNKNOWN' | 'PASSED' | 'FAILED';
  modelName: string;
  temperature: number | null;
  maxTokens: number | null;
  isDefault: boolean;
  enabled: boolean;
  createdAt: string;
}

export interface LlmConfigPayload {
  name: string;
  protocol: LlmProtocol;
  baseUrl: string | null;
  apiKey?: string;
  modelName: string;
  temperature: number | null;
  maxTokens: number | null;
  enabled: boolean;
  isDefault: boolean;
}

export interface ConnectivityTestResult {
  success: boolean;
  latencyMs: number;
  message: string;
}

export async function listLlmConfigsApi(): Promise<LlmConfigItem[]> {
  const { data } = await http.get<LlmConfigItem[]>('/admin/llm-configs');
  return data;
}

export async function createLlmConfigApi(payload: LlmConfigPayload): Promise<LlmConfigItem> {
  const { data } = await http.post<LlmConfigItem>('/admin/llm-configs', payload);
  return data;
}

export async function updateLlmConfigApi(
  id: string,
  payload: LlmConfigPayload
): Promise<LlmConfigItem> {
  const { data } = await http.put<LlmConfigItem>(`/admin/llm-configs/${id}`, payload);
  return data;
}

export async function deleteLlmConfigApi(id: string): Promise<void> {
  await http.delete(`/admin/llm-configs/${id}`);
}

export async function setDefaultLlmConfigApi(id: string): Promise<LlmConfigItem> {
  const { data } = await http.post<LlmConfigItem>(`/admin/llm-configs/${id}/default`);
  return data;
}

export async function toggleLlmConfigApi(id: string, enabled: boolean): Promise<LlmConfigItem> {
  const { data } = await http.post<LlmConfigItem>(`/admin/llm-configs/${id}/toggle`, { enabled });
  return data;
}

export async function testLlmConfigApi(id: string, vision = false): Promise<ConnectivityTestResult> {
  const { data } = await http.post<ConnectivityTestResult>(
    `/admin/llm-configs/${id}/${vision ? 'test-vision' : 'test'}`,
    undefined,
    { timeout: 30000 }
  );
  return data;
}
