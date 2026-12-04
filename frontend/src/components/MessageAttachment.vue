<template>
  <div class="attachment-card" :class="{ 'is-image': isImage, 'is-draft': draft }" ref="card">
    <template v-if="isImage">
      <button v-if="url && !failed" type="button" class="thumbnail" :aria-label="'放大 ' + attachment.name" @click="expanded = true">
        <img :src="url" :alt="attachment.name" @error="failed = true" />
      </button>
      <button v-else-if="failed" type="button" class="preview-status" @click="retry">图片加载失败，点击重试</button>
      <div v-else class="preview-status">图片加载中…</div>
    </template>
    <div class="file-row">
      <span class="type-icon" :class="'type-' + kind" aria-hidden="true"><component :is="icons[kind]" /></span>
      <div class="file-info">
        <span class="filename" :title="attachment.name">{{ attachment.name }}</span>
        <span class="file-detail">{{ extension.toUpperCase() || '文件' }}<template v-if="file"> · {{ formatSize(file.size) }}</template></span>
      </div>
      <button class="action" type="button" :aria-label="draft ? '移除附件' : '下载 ' + attachment.name"
        :title="draft ? '移除附件' : '下载附件'" @click="draft ? emit('remove') : download()">
        <Close v-if="draft" /><Download v-else />
      </button>
    </div>
    <el-image-viewer v-if="expanded && url" :url-list="[url]" teleported hide-on-click-modal @close="expanded = false" />
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch, onMounted, onUnmounted } from 'vue';
import { Brush, Close, Coin, Cpu, Document, Download, Grid, List, Notebook, Picture, Setting } from '@element-plus/icons-vue';
import { ElMessage } from 'element-plus';
import { http } from '@/api/http';
import type { AttachmentInfo } from '@/api/consult';

const props = defineProps<{ attachment: AttachmentInfo; conversationId?: string; messageId?: string; file?: File; draft?: boolean }>();
const emit = defineEmits<{ remove: [] }>();
const extension = computed(() => props.attachment.name.split('.').pop()?.toLowerCase() || '');
const isImage = computed(() => props.attachment.mediaType.startsWith('image/') || ['png','jpg','jpeg','webp'].includes(extension.value));
const icons = { image: Picture, sheet: Grid, config: Setting, code: Cpu, styles: Brush, sql: Coin, markdown: Notebook, log: List, text: Document };
const kinds: Record<string, keyof typeof icons> = {
  csv: 'sheet', json: 'config', xml: 'config', yaml: 'config', yml: 'config', properties: 'config',
  java: 'code', js: 'code', ts: 'code', py: 'code', html: 'code', vue: 'code', sh: 'code',
  css: 'styles', sql: 'sql', md: 'markdown', log: 'log'
};
const kind = computed(() => isImage.value ? 'image' : kinds[extension.value] || 'text');
const card = ref<HTMLElement>();
const inView = ref(false);
const url = ref('');
const failed = ref(false);
const expanded = ref(false);
let observer: IntersectionObserver | undefined;
let controller: AbortController | undefined;
let pending: Promise<string> | undefined;

function formatSize(bytes: number) {
  if (bytes < 1024) return bytes + ' B';
  return bytes < 1048576 ? Math.ceil(bytes / 1024) + ' KB' : (bytes / 1048576).toFixed(1) + ' MB';
}

function clear() {
  controller?.abort();
  controller = undefined;
  pending = undefined;
  expanded.value = false;
  failed.value = false;
  if (url.value) URL.revokeObjectURL(url.value);
  url.value = '';
}

function load(): Promise<string> {
  if (url.value) return Promise.resolve(url.value);
  if (pending) return pending;
  const request = new AbortController();
  controller = request;
  const source = props.file ? Promise.resolve(props.file) : http.get<Blob>(
    `/conversations/${props.conversationId}/messages/${props.messageId}/attachment`,
    { responseType: 'blob', params: { attachmentId: props.attachment.id }, signal: request.signal }
  ).then(r => r.data);
  pending = source.then(blob => {
    if (request.signal.aborted) return '';
    url.value = URL.createObjectURL(blob);
    return url.value;
  }).catch(() => {
    if (!request.signal.aborted) failed.value = true;
    return '';
  }).finally(() => { if (controller === request) pending = undefined; });
  return pending;
}

function retry() {
  clear();
  void load();
}
async function download() {
  const href = await load();
  if (!href) { if (failed.value) ElMessage.error('读取附件失败，请重试'); return; }
  const link = document.createElement('a');
  link.href = href;
  link.download = props.attachment.name;
  link.click();
}

watch([() => props.file, () => props.conversationId, () => props.messageId], clear, { flush: 'sync' });
watch([isImage, inView, () => props.file, () => props.messageId], () => {
  if (isImage.value && (inView.value || props.file)) void load();
}, { immediate: true });
onMounted(() => {
  if (!card.value || typeof IntersectionObserver === 'undefined') { inView.value = true; return; }
  observer = new IntersectionObserver(entries => {
    if (entries.some(entry => entry.isIntersecting)) {
      inView.value = true;
      observer?.disconnect();
    }
  }, { rootMargin: '160px' });
  observer.observe(card.value);
});
onUnmounted(() => { observer?.disconnect(); clear(); });
</script>

<style scoped>
.attachment-card { width: 280px; max-width: 100%; box-sizing: border-box; margin: 8px 0; overflow: hidden; white-space: normal; border: 1px solid var(--line); border-radius: 12px; background: var(--panel); color: var(--sk-ink); }
.attachment-card.is-draft { width: 220px; }
.file-row { display: flex; gap: 9px; align-items: center; padding: 8px 10px; }
.file-info { display: grid; flex: 1; min-width: 0; gap: 2px; text-align: left; }
.filename { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 13px; font-weight: 600; }
.file-detail { font-size: 11px; color: var(--muted); }
.type-icon { display: grid; place-items: center; width: 34px; height: 36px; flex-shrink: 0; border-radius: 7px; background: var(--panel-alt); color: var(--muted); }
.type-sheet, .type-sql { background: #e0f4e8; color: #196244; }
.type-code, .type-config { background: #ede8ff; color: #5d45a4; }
.type-markdown, .type-image { background: #e4effc; color: #325f92; }
.type-log, .type-styles { background: #fff0db; color: #885523; }
.type-icon svg { width: 20px; }
.action, .thumbnail, .preview-status { cursor: pointer; color: inherit; border: 0; background: transparent; padding: 0; }
.action { display: grid; place-items: center; width: 32px; height: 32px; border-radius: 6px; }
.action:hover { background: var(--panel-alt); }
.action svg { width: 17px; }
.thumbnail, .preview-status { display: grid; width: 100%; place-items: center; background: var(--panel-alt); }
.thumbnail { cursor: zoom-in; }
.thumbnail img { display: block; width: 100%; height: 154px; object-fit: contain; }
.is-draft .thumbnail img { height: 94px; }
.preview-status { min-height: 76px; font-size: 12px; color: var(--muted); }
</style>
