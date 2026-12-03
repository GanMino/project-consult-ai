import { getStoredToken, http, setStoredToken, type ApiErrorBody } from './http';
import { SseParser } from '@/utils/sseParser';

export interface FileCitation {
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
  canViewCode: boolean;
  title: string;
  createdAt: string;
}

export interface MessageItem {
  id: string;
  conversationId: string;
  role: 'user' | 'assistant';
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

export interface StreamAskCallbacks {
  onTool: (item: ToolTraceItem) => void;
  onClearDraft?: (payload: { thought?: ToolTraceItem }) => void;
  onDelta: (text: string) => void;
  onDone: (payload: { messageId: string; citations: FileCitation[] }) => void;
  onError: (err: { code?: string; message: string }) => void;
  onUnauthorized?: () => void;
}

export async function streamAskApi(
  conversationId: string,
  question: string,
  signal: AbortSignal,
  callbacks: StreamAskCallbacks,
  deepThinking = false
): Promise<void> {
  const token = getStoredToken();
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    Accept: 'text/event-stream'
  };
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }

  const response = await fetch(`/api/conversations/${conversationId}/ask`, {
    method: 'POST',
    headers,
    body: JSON.stringify({ question, deepThinking }),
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
    if (eventName === 'tool') {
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
