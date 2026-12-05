import { describe, expect, it } from 'vitest';
import { exportConversationMarkdown } from './markdownExport';
import type { MessageItem } from '@/api/consult';

describe('exportConversationMarkdown', () => {
  const messages: MessageItem[] = [
    {
      id: 'm1',
      conversationId: 'c1',
      role: 'user',
      content: '鉴权逻辑如何实现？',
      toolTrace: null,
      citations: null,
      createdAt: '2026-12-05T00:00:00Z'
    },
    {
      id: 'm2',
      conversationId: 'c1',
      role: 'assistant',
      content: '<think>先检查过滤器</think>\n\n通过 JWT 过滤器校验令牌。',
      toolTrace: null,
      citations: [{ path: 'src/auth/JwtAuthFilter.java', startLine: 10, endLine: 45 }],
      createdAt: '2026-12-05T00:01:00Z'
    }
  ];

  it('strips <think> blocks and includes citations when canViewCode is true', () => {
    const md = exportConversationMarkdown(
      { title: '鉴权咨询', projectName: 'Demo' },
      messages,
      true,
      new Date('2026-12-05T06:00:00Z')
    );
    expect(md).toContain('# 鉴权咨询');
    expect(md).toContain('通过 JWT 过滤器校验令牌。');
    expect(md).not.toContain('先检查过滤器');
    expect(md).toContain('src/auth/JwtAuthFilter.java:10-45');
  });

  it('omits citations when canViewCode is false', () => {
    const md = exportConversationMarkdown(
      { title: '鉴权咨询', projectName: 'Demo' },
      messages,
      false,
      new Date('2026-12-05T06:00:00Z')
    );
    expect(md).toContain('通过 JWT 过滤器校验令牌。');
    expect(md).not.toContain('JwtAuthFilter.java');
    expect(md).not.toContain('参考源码');
  });
});
