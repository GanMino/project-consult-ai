<template>
  <el-drawer
    :model-value="visible"
    size="clamp(520px, 48vw, 720px)"
    :close-on-press-escape="true"
    destroy-on-close
    @update:model-value="emit('update:visible', $event)"
  >
    <template #header>
      <div class="drawer-head">
        <div class="drawer-path sk-mono">{{ citation?.projectName ? citation.projectName + ' / ' : '' }}{{ citation?.path ?? '文件预览' }}</div>
        <div class="drawer-actions">
          <span v-if="fileView && !fileView.binary" class="sk-badge is-muted tabular-nums">
            共 {{ fileView.totalLines }} 行
          </span>
          <el-button size="small" @click="copyPath($event)">复制路径</el-button>
        </div>
      </div>
    </template>

    <div v-loading="loading" class="drawer-body">
      <el-alert
        v-if="errorMsg"
        type="error"
        :closable="false"
        show-icon
        :title="errorMsg"
      />

      <template v-else-if="fileView">
        <el-alert
          v-if="fileView.binary"
          type="info"
          :closable="false"
          show-icon
          :title="fileView.content"
        />

        <template v-else>
          <el-alert
            v-if="fileView.truncated"
            type="warning"
            :closable="false"
            show-icon
            :title="`当前展示第 ${fileView.startLine}–${fileView.endLine} 行（总计 ${fileView.totalLines} 行，超出单次预览上限部分已截断）`"
            style="margin-bottom: 10px"
          />

          <div ref="codeContainerRef" class="code-viewer">
            <div
              v-for="row in renderedLines"
              :key="row.lineNumber"
              :class="['code-line', { 'is-target-line': isLineHighlighted(row.lineNumber) }]"
            >
              <span class="line-no tabular-nums">{{ row.lineNumber }}</span>
              <span class="line-text" v-html="row.html" />
            </div>
          </div>
        </template>
      </template>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { copyText } from '@/utils/clipboard';
import hljs from 'highlight.js';
import { computed, nextTick, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import { getProjectFileApi, type FileCitation, type ProjectFileView } from '@/api/consult';
import { extractErrorMessage } from '@/api/http';
import { sakugaFx } from '@/utils/sakuga-fx';

const props = defineProps<{
  visible: boolean;
  projectId: string | null;
  citation: FileCitation | null;
}>();

const emit = defineEmits<{
  (e: 'update:visible', value: boolean): void;
}>();

const loading = ref(false);
const errorMsg = ref('');
const fileView = ref<ProjectFileView | null>(null);
const codeContainerRef = ref<HTMLElement | null>(null);

function escapeHtml(raw: string): string {
  return raw
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;');
}

function guessLanguage(path: string): string | undefined {
  const ext = path.split('.').pop()?.toLowerCase() ?? '';
  const map: Record<string, string> = {
    java: 'java',
    ts: 'typescript',
    tsx: 'typescript',
    js: 'javascript',
    jsx: 'javascript',
    vue: 'xml',
    html: 'xml',
    xml: 'xml',
    yml: 'yaml',
    yaml: 'yaml',
    json: 'json',
    sql: 'sql',
    md: 'markdown',
    go: 'go',
    py: 'python',
    rs: 'rust',
    sh: 'bash',
    css: 'css'
  };
  return map[ext];
}

const renderedLines = computed(() => {
  if (!fileView.value || fileView.value.binary || !fileView.value.content) {
    return [];
  }
  const lang = guessLanguage(fileView.value.path);
  const rawLines = fileView.value.content.split('\n');
  return rawLines.map((lineText, idx) => {
    const lineNumber = (fileView.value?.startLine ?? 1) + idx;
    let html: string;
    if (!lineText) {
      html = '&nbsp;';
    } else if (lang && hljs.getLanguage(lang)) {
      try {
        html = hljs.highlight(lineText, { language: lang, ignoreIllegals: true }).value;
      } catch {
        html = escapeHtml(lineText);
      }
    } else {
      html = escapeHtml(lineText);
    }
    return { lineNumber, html };
  });
});

function isLineHighlighted(lineNo: number): boolean {
  if (!props.citation) return false;
  return lineNo >= props.citation.startLine && lineNo <= props.citation.endLine;
}

let loadVersion = 0;
async function loadFile(): Promise<void> {
  const version = ++loadVersion;
  if (!props.visible || !props.projectId || !props.citation) {
    return;
  }
  loading.value = true;
  errorMsg.value = '';
  fileView.value = null;

  const targetStart = props.citation.startLine;
  const reqStart = targetStart > 350 ? Math.max(1, targetStart - 40) : 1;
  const reqEnd = reqStart + 399;

  try {
    const loaded = await getProjectFileApi(props.projectId, props.citation.path, reqStart, reqEnd);
    if (version !== loadVersion) return;
    fileView.value = loaded;
    await nextTick();
    const firstTarget = codeContainerRef.value?.querySelector('.is-target-line') as HTMLElement | null;
    if (firstTarget && typeof firstTarget.scrollIntoView === 'function') {
      firstTarget.scrollIntoView({ block: 'center', behavior: 'smooth' });
    }
  } catch (err) {
    if (version === loadVersion) errorMsg.value = extractErrorMessage(err, '加载源码文件失败');
  } finally {
    if (version === loadVersion) loading.value = false;
  }
}

watch(
  () => [props.visible, props.projectId, props.citation] as const,
  () => {
    void loadFile();
  },
  { immediate: true }
);

async function copyPath(event: MouseEvent): Promise<void> {
  if (!props.citation?.path) return;
  try {
    await copyText(props.citation.path);
    sakugaFx.kiraAt(event.currentTarget as HTMLElement);
    ElMessage.success('文件路径已复制');
  } catch {
    ElMessage.error('复制失败');
  }
}
</script>

<style scoped>
.drawer-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  width: 100%;
  padding-right: 12px;
}

.drawer-path {
  font-size: 13px;
  font-weight: 700;
  word-break: break-all;
}

.drawer-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.drawer-body {
  min-height: 200px;
}

.code-viewer {
  border: 1.5px solid var(--line);
  border-radius: 10px;
  background: var(--code-bg);
  padding: 6px 0;
  overflow-x: auto;
  font-family: var(--font-mono);
  font-size: 12.5px;
  line-height: 1.55;
}

.code-line {
  display: flex;
  align-items: flex-start;
  padding: 0 12px 0 0;
  min-width: max-content;
}

.code-line.is-target-line {
  background: var(--sk-tone-gold-bg);
  box-shadow: inset 3px 0 0 var(--sk-acc);
}

.line-no {
  width: 52px;
  flex: 0 0 52px;
  padding-right: 12px;
  text-align: right;
  color: var(--muted);
  user-select: none;
  font-size: 11.5px;
}

.line-text {
  white-space: pre;
  color: var(--code-ink);
}

.code-viewer :deep(.hljs-keyword) {
  color: var(--sk-acc);
  font-weight: 700;
}

.code-viewer :deep(.hljs-string) {
  color: var(--ok-ink);
}

.code-viewer :deep(.hljs-title),
.code-viewer :deep(.hljs-built_in) {
  color: var(--sk-pri);
  font-weight: 700;
}

.code-viewer :deep(.hljs-number),
.code-viewer :deep(.hljs-literal) {
  color: var(--warn-ink);
}

.code-viewer :deep(.hljs-comment) {
  color: var(--muted);
  font-style: italic;
}
</style>
