import { getStoredToken, http, setStoredToken, type ApiErrorBody } from './http';
import { SseParser } from '@/utils/sseParser';

export interface FileCitation {
  projectId?: string;
  projectName?: string;
  path: string;
  startLine: number;
  endLine: number;
}

export interface ToolTraceItem {
  step: number;
  tool: string;
  argsSummary: string;
  status: 'running' | 'done' | 'error';
  resultSummary?: string | null;
}

export interface ConversationItem {
  id: string;
  projectId: string;
  projectName: string;
  projectDeleted: boolean;
  relatedProjectIds?: string[];
  canViewCode: boolean;
  title: string;
  createdAt: string;
}

export interface AttachmentInfo { id?: string; name: string; mediaType: string }

export interface MessageItem {
  id: string;
  conversationId: string;
  role: 'user' | 'assistant';
  relatedProjectIds?: string[];
  finishReason?: string | null;
  sourceRevision?: string | null;
  attachments?: AttachmentInfo[];
  localFiles?: File[];
  content: string;
  toolTrace: ToolTraceItem[] | null;
  citations: FileCitation[] | null;
  createdAt: string;
}

export interface ProjectFileView {
  path: string;
  startLine: number;
  endLine: number;
  totalLines: number;
  truncated: boolean;
  binary: boolean;
  content: string;
}

export async function listConversationsApi(projectId?: string): Promise<ConversationItem[]> {
  const { data } = await http.get<ConversationItem[]>('/conversations', {
    params: projectId ? { projectId } : undefined
  });
  return data;
}

export async function createConversationApi(
  projectId: string,
  title?: string
): Promise<ConversationItem> {
  const { data } = await http.post<ConversationItem>('/conversations', { projectId, title });
  return data;
}

export async function deleteConversationApi(id: string): Promise<void> {
  await http.delete(`/conversations/${id}`);
}

export async function renameConversationApi(id: string, title: string): Promise<ConversationItem> {
  const { data } = await http.patch<ConversationItem>(`/conversations/${id}`, { title });
  return data;
}

export async function listMessagesApi(conversationId: string): Promise<MessageItem[]> {
  const { data } = await http.get<MessageItem[]>(`/conversations/${conversationId}/messages`);
  return data;
}

export async function cancelAskApi(conversationId: string): Promise<boolean> {
  const { data } = await http.post<{ cancelled: boolean }>(`/conversations/${conversationId}/cancel`);
  return data.cancelled;
}

export async function getProjectFileApi(
  projectId: string,
  path: string,
  startLine?: number,
  endLine?: number
): Promise<ProjectFileView> {
  const { data } = await http.get<ProjectFileView>(`/projects/${projectId}/file`, {
    params: { path, startLine, endLine }
  });
  return data;
}

export interface RunSnapshot {
  active: boolean;
  messageId: string | null;
  content: string;
  toolTrace: ToolTraceItem[];
  round: number;
  limit: number;
}

export async function getRunApi(id: string, signal?: AbortSignal): Promise<RunSnapshot> {
  const { data } = await http.get<RunSnapshot>(`/conversations/${id}/run`, { signal });
  return data;
}

export interface StreamAskCallbacks {
  onAccepted?: () => void;
  onTool: (item: ToolTraceItem) => void;
  onClearDraft?: (payload: { thought?: ToolTraceItem }) => void;
  onDelta: (text: string) => void;
  onProgress?: (round: number, limit: number) => void;
  onDone: (payload: { messageId: string; citations: FileCitation[]; finishReason: string; sourceRevision: string | null }) => void;
  onError: (err: { code?: string; message: string }) => void;
  onUnauthorized?: () => void;
}

export async function streamAskApi(
  conversationId: string,
  question: string,
  signal: AbortSignal,
  callbacks: StreamAskCallbacks,
  deepThinking = false,
  attachments?: File[],
  relatedProjectIds?: string[],
  reasoningEffort?: string
): Promise<void> {
  const url = `/api/conversations/${conversationId}/ask`;
  const metadata = JSON.stringify({ question, deepThinking, relatedProjectIds, reasoningEffort });
  if (!attachments?.length) return readRunStream(url, metadata, signal, callbacks);
  const form = new FormData();
  form.append('request', new Blob([metadata], { type: 'application/json' }));
  for (const file of attachments) form.append('files', file, file.name);
  return readRunStream(url, form, signal, callbacks);
}

export function continueAnswerApi(id: string, message: MessageItem, signal: AbortSignal, callbacks: StreamAskCallbacks, reasoningEffort?: string) {
  const params = new URLSearchParams({ offset: String(message.content.length) });
  if (reasoningEffort) params.set('reasoningEffort', reasoningEffort);
  return readRunStream(`/api/conversations/${id}/messages/${message.id}/continue?${params}`,
    undefined, signal, callbacks);
}

async function readRunStream(url: string, body: FormData | string | undefined, signal: AbortSignal, callbacks: StreamAskCallbacks) {
  const token = getStoredToken();
  const headers: Record<string, string> = {
    Accept: 'text/event-stream'
  };
  if (typeof body === 'string') headers['Content-Type'] = 'application/json';
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }

  const response = await fetch(url, {
    method: 'POST',
    headers,
    body,
    signal
  });

  if (response.status === 401) {
    setStoredToken(null);
    callbacks.onUnauthorized?.();
    throw new Error('登录状态已过期，请重新登录');
  }

  if (!response.ok) {
    let msg = `请求失败 (${response.status})`;
    try {
      const body = (await response.json()) as ApiErrorBody;
      if (body?.message) {
        msg = body.message;
      }
    } catch {
      // ignore non-json error body
    }
    throw new Error(msg);
  }

  if (!response.body) {
    throw new Error('流式响应不可用');
  }

  callbacks.onAccepted?.();
  const reader = response.body.getReader();
  const decoder = new TextDecoder('utf-8');
  const parser = new SseParser();

  const dispatchFrame = (eventName: string, rawData: string) => {
    let parsed: Record<string, unknown>;
    try {
      parsed = JSON.parse(rawData) as Record<string, unknown>;
    } catch {
      return;
    }
    if (eventName === 'progress') {
      callbacks.onProgress?.(Number(parsed.round), Number(parsed.limit));
    } else if (eventName === 'tool') {
      callbacks.onTool(parsed as unknown as ToolTraceItem);
    } else if (eventName === 'clear_draft') {
      callbacks.onClearDraft?.({
        thought: parsed.thought as ToolTraceItem | undefined
      });
    } else if (eventName === 'delta') {
      callbacks.onDelta(String(parsed.text ?? ''));
    } else if (eventName === 'done') {
      callbacks.onDone({
        messageId: String(parsed.messageId ?? ''),
        finishReason: String(parsed.finishReason ?? 'UNKNOWN'),
        sourceRevision: typeof parsed.sourceRevision === 'string' ? parsed.sourceRevision : null,
        citations: (parsed.citations as FileCitation[]) ?? []
      });
    } else if (eventName === 'error') {
      callbacks.onError({
        code: typeof parsed.code === 'string' ? parsed.code : undefined,
        message: String(parsed.message ?? '模型调用失败')
      });
    }
  };

  while (true) {
    const { done, value } = await reader.read();
    if (done) {
      break;
    }
    const chunk = decoder.decode(value, { stream: true });
    for (const frame of parser.push(chunk)) {
      dispatchFrame(frame.event, frame.data);
    }
  }
  const trailing = decoder.decode();
  if (trailing) {
    for (const frame of parser.push(trailing)) {
      dispatchFrame(frame.event, frame.data);
    }
  }
  for (const frame of parser.flush()) {
    dispatchFrame(frame.event, frame.data);
  }
}
