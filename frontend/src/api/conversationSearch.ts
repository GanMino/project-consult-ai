import type { ConversationItem } from './consult';
import { http } from './http';

export interface ConversationHit {
  conversation: ConversationItem;
  messageId: string | null;
  field: 'title' | 'user' | 'assistant' | 'attachment';
  excerpt: string;
}

export async function searchConversations(projectId: string, q: string, signal: AbortSignal, after?: ConversationItem) {
  const { data } = await http.get<{ items: ConversationHit[]; hasMore: boolean }>('/conversations/search', {
    params: { projectId, q, before: after?.createdAt, beforeId: after?.id },
    signal
  });
  return data;
}
