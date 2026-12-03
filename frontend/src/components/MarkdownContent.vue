<template>
  <div class="md-body" v-html="renderedHtml" @click="handleContainerClick" />
</template>

<script setup lang="ts">
import hljs from 'highlight.js';
import MarkdownIt from 'markdown-it';
import { computed } from 'vue';
import { ElMessage } from 'element-plus';
import { sakugaFx } from '@/utils/sakuga-fx';

const props = defineProps<{
  content: string;
}>();

function escapeHtml(raw: string): string {
  return raw
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

const md = new MarkdownIt({
  html: false,
  linkify: true,
  breaks: true
});

const defaultTableOpen =
  md.renderer.rules.table_open ?? ((tokens, idx, options, _env, self) => self.renderToken(tokens, idx, options));
const defaultTableClose =
  md.renderer.rules.table_close ?? ((tokens, idx, options, _env, self) => self.renderToken(tokens, idx, options));

md.renderer.rules.table_open = (tokens, idx, options, env, self) =>
  `<div class="md-table-wrap">${defaultTableOpen(tokens, idx, options, env, self)}`;

md.renderer.rules.table_close = (tokens, idx, options, env, self) =>
  `${defaultTableClose(tokens, idx, options, env, self)}</div>`;

md.renderer.rules.fence = (tokens, idx) => {
  const token = tokens[idx];
  const info = token.info ? token.info.trim().split(/\s+/)[0] : '';
  const rawCode = token.content;

  let highlighted = '';
  if (info && hljs.getLanguage(info)) {
    try {
      highlighted = hljs.highlight(rawCode, { language: info, ignoreIllegals: true }).value;
    } catch {
      highlighted = escapeHtml(rawCode);
    }
  } else {
    highlighted = escapeHtml(rawCode);
  }

  const langLabel = info ? escapeHtml(info) : 'code';
  return (
    `<div class="md-code-block">` +
    `<div class="md-code-bar"><span class="md-code-lang">${langLabel}</span>` +
    `<button type="button" class="md-copy-btn">复制</button></div>` +
    `<pre><code class="hljs">${highlighted}</code></pre>` +
    `</div>`
  );
};

const renderedHtml = computed(() => md.render(props.content || ''));

async function handleContainerClick(event: MouseEvent): Promise<void> {
  const target = event.target as HTMLElement | null;
  const copyBtn = target?.closest('.md-copy-btn') as HTMLElement | null;
  if (!copyBtn) {
    return;
  }
  const block = copyBtn.closest('.md-code-block');
  const codeText = block?.querySelector('pre code')?.textContent ?? '';
  if (!codeText) {
    return;
  }
  try {
    await navigator.clipboard.writeText(codeText);
    sakugaFx.kiraAt(copyBtn);
    ElMessage.success('代码已复制');
  } catch {
    ElMessage.error('复制失败，请手动选中复制');
  }
}
</script>

<style scoped>
.md-body {
  font-size: 14.5px;
  line-height: 1.75;
  color: var(--code-ink);
  word-break: break-word;
}

.md-body :deep(h1),
.md-body :deep(h2),
.md-body :deep(h3),
.md-body :deep(h4) {
  margin: 18px 0 8px;
  font-weight: 800;
  line-height: 1.35;
  color: var(--sk-ink);
}

.md-body :deep(h1:first-child),
.md-body :deep(h2:first-child),
.md-body :deep(h3:first-child),
.md-body :deep(h4:first-child) {
  margin-top: 0;
}

.md-body :deep(h1) {
  font-size: 18px;
  padding-bottom: 6px;
  border-bottom: 1.5px solid var(--line);
}

.md-body :deep(h2) {
  font-size: 16px;
  padding-bottom: 4px;
  border-bottom: 1px solid var(--line);
}

.md-body :deep(h3) {
  font-size: 14.5px;
}

.md-body :deep(h4) {
  font-size: 14px;
  color: var(--muted);
}

.md-body :deep(p) {
  margin: 0 0 10px;
}

.md-body :deep(p:last-child) {
  margin-bottom: 0;
}

.md-body :deep(ul),
.md-body :deep(ol) {
  margin: 6px 0 12px;
  padding-left: 22px;
}

.md-body :deep(li) {
  margin: 4px 0;
}

.md-body :deep(li::marker) {
  color: var(--sk-pri);
  font-weight: 700;
}

.md-body :deep(blockquote) {
  margin: 10px 0;
  padding: 10px 14px;
  border-left: 3px solid var(--sk-pri);
  border-radius: 0 8px 8px 0;
  background: var(--panel-alt);
  color: var(--muted);
}

.md-body :deep(blockquote p) {
  margin-bottom: 4px;
}

.md-body :deep(blockquote p:last-child) {
  margin-bottom: 0;
}

.md-body :deep(hr) {
  border: 0;
  border-top: 1px solid var(--line);
  margin: 16px 0;
}

.md-body :deep(a) {
  color: var(--sk-pri);
  text-decoration: none;
  font-weight: 600;
}

.md-body :deep(a:hover) {
  text-decoration: underline;
}

.md-body :deep(.md-table-wrap) {
  margin: 12px 0;
  overflow-x: auto;
  border: 1px solid var(--line);
  border-radius: 10px;
}

.md-body :deep(table) {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
  line-height: 1.5;
}

.md-body :deep(th),
.md-body :deep(td) {
  padding: 8px 12px;
  text-align: left;
  border-bottom: 1px solid var(--line);
  border-right: 1px solid var(--line);
}

.md-body :deep(th:last-child),
.md-body :deep(td:last-child) {
  border-right: 0;
}

.md-body :deep(tr:last-child td) {
  border-bottom: 0;
}

.md-body :deep(thead th) {
  background: var(--panel-alt);
  color: var(--sk-ink);
  font-weight: 800;
}

.md-body :deep(tbody tr:nth-child(even)) {
  background: var(--panel-alt);
}

.md-body :deep(code:not(.hljs)) {
  font-family: var(--font-mono);
  font-size: 12.5px;
  padding: 1px 6px;
  border-radius: 6px;
  background: var(--sk-chip);
  border: 1px solid var(--line);
}

.md-body :deep(.md-code-block) {
  margin: 12px 0;
  border: 1.5px solid var(--line);
  border-radius: 10px;
  background: var(--code-bg);
  overflow: hidden;
}

.md-body :deep(.md-code-bar) {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 6px 12px;
  background: var(--panel-alt);
  border-bottom: 1px solid var(--line);
  font-size: 11.5px;
}

.md-body :deep(.md-code-lang) {
  font-family: var(--font-mono);
  color: var(--muted);
  font-weight: 700;
  text-transform: uppercase;
}

.md-body :deep(.md-copy-btn) {
  border: 1.5px solid var(--line);
  background: var(--panel);
  color: var(--sk-ink);
  border-radius: 6px;
  padding: 2px 8px;
  font-size: 11.5px;
  font-weight: 700;
  cursor: pointer;
}

.md-body :deep(.md-copy-btn:hover) {
  border-color: var(--sk-ink);
  background: var(--sk-chip);
}

.md-body :deep(pre) {
  margin: 0;
  padding: 14px 16px;
  overflow-x: auto;
  font-family: var(--font-mono);
  font-size: 12.5px;
  line-height: 1.6;
  color: var(--code-ink);
}

/* Sakuga syntax token palette (high contrast in both light & dark modes) */
.md-body :deep(.hljs-keyword),
.md-body :deep(.hljs-selector-tag) {
  color: var(--sk-acc);
  font-weight: 700;
}

.md-body :deep(.hljs-string),
.md-body :deep(.hljs-attr) {
  color: var(--ok-ink);
}

.md-body :deep(.hljs-title),
.md-body :deep(.hljs-function),
.md-body :deep(.hljs-built_in) {
  color: var(--sk-pri);
  font-weight: 700;
}

.md-body :deep(.hljs-number),
.md-body :deep(.hljs-literal) {
  color: var(--warn-ink);
}

.md-body :deep(.hljs-comment) {
  color: var(--muted);
  font-style: italic;
}
</style>
