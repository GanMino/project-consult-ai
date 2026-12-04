<template>
  <div class="md-body" v-html="rendered.html" @click="handleContainerClick" />
</template>

<script setup lang="ts">
import { copyText } from '@/utils/clipboard';
import { checkScript } from '@/utils/scriptCheck';
import hljs from 'highlight.js';
import MarkdownIt from 'markdown-it';
import { computed, onBeforeUnmount, shallowReactive, watch } from 'vue';
import { renderDiagram } from '@/utils/renderDiagram';
import { ElMessage } from 'element-plus';
import { sakugaFx } from '@/utils/sakuga-fx';

const props = defineProps<{
  content: string;
  streaming?: boolean;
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

const diagrams = shallowReactive(new Map<string, string | null>());
const jobs = new Map<string, AbortController>();

md.renderer.rules.fence = (tokens, idx, _options, env) => {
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

  const named = token.info.match(/(?:^|\s)filename=(.+)$/)?.[1]?.trim().replace(/^["']|["']$/g, '');
  const closing = token.map && props.content.split('\n')[token.map[1] - 1]?.trim();
  const complete = closing && closing.length >= token.markup.length && [...closing].every(c => c === token.markup[0]);
  const filename = named?.replace(/[\/\\:*?"<>|\u0000-\u001f]/g, '_').slice(0, 160);
  if (info.toLowerCase() === 'mermaid') {
    const ready = complete || !props.streaming;
    const withinLimit = rawCode.length <= 50000;
    if (ready && withinLimit) env.diagrams.add(rawCode);
    const image = diagrams.get(rawCode);
    const pending = !ready || (withinLimit && image === undefined);
    const preview = image
      ? `<div class="md-diagram-view"><img src="${escapeHtml(image)}" alt="Mermaid 图示" /></div>`
      : `<p class="md-diagram-status">${pending ? (ready ? '正在绘图…' : '正在接收图示…') :
        (withinLimit ? '图示未能渲染，可查看源码。' : '图示超过预览上限，可查看源码。')}</p>`;
    const download = filename && complete
      ? `<button type="button" class="md-download-btn" data-name="${escapeHtml(filename)}">下载源码</button>` : '';
    return `<div class="md-code-block"><div class="md-code-bar"><span>图示</span>${download}<button type="button" class="md-copy-btn">复制源码</button></div>${preview}<details${!pending && !image ? ' open' : ''}><summary>Mermaid 源码</summary><pre><code class="hljs">${escapeHtml(rawCode)}</code></pre></details></div>`;
  }
  const isScript = /^(js|javascript|mjs|cjs)$/i.test(info) || /\.[cm]?js$/i.test(filename || '');
  const report = isScript && (complete || !props.streaming) ? checkScript(rawCode, Boolean(complete), filename) : '';
  const check = report ? `<div class="script-check">${escapeHtml(report)} · 运行环境未验证</div>` : '';
  const picture = info === 'svg' && complete;
  const outputName = picture ? (filename || '图示.svg').replace(/(?:\.svg)?$/i, '.png') : filename;
  const download = complete && outputName
    ? `<button type="button" class="md-download-btn" data-name="${escapeHtml(outputName)}">下载 ${escapeHtml(outputName)}</button>` : '';
  const preview = picture
    ? `<img class="md-generated-image" alt="${escapeHtml(filename || '图示')}" src="data:image/svg+xml;charset=utf-8,${encodeURIComponent(rawCode)}"/>` : '';
  const langLabel = info ? escapeHtml(info) : 'code';
  return (
    `<div class="md-code-block">` +
    `<div class="md-code-bar"><span class="md-code-lang">${langLabel}</span>` +
    download + `<button type="button" class="md-copy-btn">复制</button></div>` +
    check + preview + `<pre><code class="hljs">${highlighted}</code></pre>` +
    `</div>`
  );
};

const rendered = computed(() => {
  const env = { diagrams: new Set<string>() };
  return { html: md.render(props.content || '', env), diagrams: env.diagrams };
});

watch(() => rendered.value.diagrams, sources => {
  for (const [source, job] of jobs) {
    if (!sources.has(source)) { job.abort(); jobs.delete(source); }
  }
  for (const key of diagrams.keys()) if (!sources.has(key)) diagrams.delete(key);
  for (const source of sources) {
    if (jobs.has(source) || diagrams.has(source)) continue;
    const job = new AbortController();
    jobs.set(source, job);
    renderDiagram(source, job.signal).then(image => {
      if (!job.signal.aborted) diagrams.set(source, image);
    }).catch(() => {
      if (!job.signal.aborted) diagrams.set(source, null);
    }).finally(() => { if (jobs.get(source) === job) jobs.delete(source); });
  }
}, { immediate: true });

onBeforeUnmount(() => { for (const job of jobs.values()) job.abort(); });

async function handleContainerClick(event: MouseEvent): Promise<void> {
  const target = event.target as HTMLElement | null;
  const download = target?.closest<HTMLButtonElement>('.md-download-btn');
  if (download) {
    const block = download.closest('.md-code-block');
    const image = block?.querySelector<HTMLImageElement>('.md-generated-image');
    try {
      let blob: Blob;
      if (image) {
        await image.decode();
        const scale = Math.min(1, 2400 / Math.max(image.naturalWidth, image.naturalHeight));
        const canvas = document.createElement('canvas');
        canvas.width = Math.max(1, Math.round(image.naturalWidth * scale));
        canvas.height = Math.max(1, Math.round(image.naturalHeight * scale));
        canvas.getContext('2d')!.drawImage(image, 0, 0, canvas.width, canvas.height);
        blob = await new Promise<Blob>((resolve, reject) => canvas.toBlob(b => b ? resolve(b) : reject(), 'image/png'));
      } else {
        blob = new Blob([block?.querySelector('pre code')?.textContent ?? ''], { type: 'text/plain;charset=utf-8' });
      }
      const url = URL.createObjectURL(blob);
      const link = document.createElement('a');
      link.href = url;
      link.download = download.dataset.name!;
      link.click();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch {
      ElMessage.error('文件生成失败，请重新生成完整内容');
    }
    return;
  }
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
    await copyText(codeText);
    sakugaFx.kiraAt(copyBtn);
    ElMessage.success('代码已复制');
  } catch {
    ElMessage.error('复制失败，请手动选中复制');
  }
}
</script>

<style scoped>
.md-body :deep(.md-diagram-view) { overflow-x: auto; padding: 16px; background: white; }
.md-body :deep(.md-diagram-view img) { display: block; margin: auto; max-width: none; }
.md-body :deep(.md-diagram-status), .md-body :deep(.md-code-block summary) { margin: 0; padding: 6px 12px; font-size: 12px; color: var(--muted); }
.md-body :deep(.md-code-block summary) { cursor: pointer; }
.md-body :deep(.script-check) { padding: 6px 12px; font-size: 12px; color: var(--muted); border-bottom: 1px solid var(--line); }
.md-body :deep(.md-generated-image) { display: block; max-width: 100%; max-height: 480px; margin: 8px auto; }
.md-body :deep(.md-download-btn) { font: inherit; cursor: pointer; color: inherit; background: var(--panel); border: 1px solid var(--line); border-radius: 6px; }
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
