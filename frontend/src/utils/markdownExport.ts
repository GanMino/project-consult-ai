import type { ConversationItem, MessageItem } from '@/api/consult';
import { splitThinkContent } from './thoughtParser';

export function exportConversationMarkdown(
  conv: Pick<ConversationItem, 'title' | 'projectName'>,
  messages: MessageItem[],
  canViewCode: boolean,
  exportedAt: Date = new Date()
): string {
  const lines: string[] = [];
  lines.push(`# ${conv.title || '未命名会话'}`);
  lines.push('');
  lines.push(`- 工程：${conv.projectName || '-'}`);
  lines.push(`- 导出时间：${exportedAt.toLocaleString('zh-CN', { hour12: false })}`);
  lines.push('');

  for (const msg of messages) {
    if (msg.role === 'user') {
      lines.push('---');
      lines.push('');
      lines.push('## 提问');
      lines.push('');
      lines.push((msg.content || '').trim());
      if (msg.attachments?.length) {
        lines.push('');
        lines.push(`附件：${msg.attachments.map(a => a.name).join('、')}`);
      }
      lines.push('');
    } else {
      const answer = splitThinkContent(msg.content || '').answer.trim();
      lines.push('## 回答');
      lines.push('');
      lines.push(answer || '（暂无回答正文）');
      if (canViewCode && msg.citations?.length) {
        lines.push('');
        lines.push('**参考源码**：');
        for (const cit of msg.citations) {
          const prefix = cit.projectName ? `${cit.projectName} / ` : '';
          lines.push(`- \`${prefix}${cit.path}:${cit.startLine}-${cit.endLine}\``);
        }
      }
      lines.push('');
    }
  }

  return lines.join('\n').trimEnd() + '\n';
}

export function downloadMarkdownFile(filename: string, content: string): void {
  const safeName = (filename || 'conversation')
    .replace(/[\\/:*?"<>|\r\n]+/g, '_')
    .trim() || 'conversation';
  const blob = new Blob([content], { type: 'text/markdown;charset=utf-8' });
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = safeName.endsWith('.md') ? safeName : `${safeName}.md`;
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
