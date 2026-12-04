<template>
  <div class="history-search">
    <el-input v-model="query" type="search" clearable maxlength="200" :disabled="!projectId"
      aria-label="搜索当前工程的历史会话" placeholder="搜索标题、正文或附件名" />
  </div>
  <div v-show="!keyword" class="history-browse"><slot /></div>
  <section v-show="keyword" ref="list" class="search-results" aria-label="历史会话搜索结果" :aria-busy="loading">
    <div v-if="!hits.length && !error" class="status" role="status">
      {{ loading ? '正在搜索…' : '当前工程没有匹配的会话' }}
    </div>
    <button v-for="hit in hits" :key="hit.conversation.id" type="button"
      :data-hit="hit.conversation.id" class="result" :aria-current="activeId === hit.conversation.id ? 'true' : undefined"
      @click="open(hit)">
      <strong>{{ hit.conversation.title }}</strong>
      <span class="snippet">{{ labels[hit.field] }} · {{ hit.excerpt }}</span>
    </button>
    <div v-if="error" role="status" class="status">{{ error }}</div>
    <el-button v-if="error || hasMore" size="small" :loading="loading" @click="fetchPage">
      {{ error ? '重试搜索' : '加载更多' }}
    </el-button>
  </section>
</template>

<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue';
import axios from 'axios';
import { ElMessage } from 'element-plus';
import { searchConversations, type ConversationHit } from '@/api/conversationSearch';
import { extractErrorMessage } from '@/api/http';

const props = defineProps<{
  projectId: string;
  activeId: string | null;
  openHit: (hit: ConversationHit, signal: AbortSignal) => Promise<void>;
}>();
const emit = defineEmits<{ missing: [conversationId: string]; reset: [] }>();
const query = ref('');
const keyword = computed(() => query.value.trim());
const hits = ref<ConversationHit[]>([]);
const loading = ref(false);
const hasMore = ref(false);
const error = ref('');
const list = ref<HTMLElement>();
const labels = { title: '标题', user: '提问', assistant: '回答', attachment: '附件' };
let pageRequest: AbortController | undefined;
let openRequest: AbortController | undefined;
let timer: ReturnType<typeof setTimeout> | undefined;

function cancel() {
  clearTimeout(timer);
  pageRequest?.abort();
  openRequest?.abort();
}
function restart() {
  cancel();
  emit('reset');
  hits.value = [];
  hasMore.value = false;
  error.value = '';
  loading.value = Boolean(props.projectId && keyword.value);
  if (list.value) list.value.scrollTop = 0;
  if (loading.value) timer = setTimeout(fetchPage, 200);
}

async function fetchPage() {
  pageRequest?.abort();
  const request = new AbortController();
  pageRequest = request;
  loading.value = true;
  error.value = '';
  try {
    const page = await searchConversations(props.projectId, keyword.value, request.signal, hits.value[hits.value.length - 1]?.conversation);
    if (request.signal.aborted) return;
    hits.value.push(...page.items);
    hasMore.value = page.hasMore;
  } catch (err) {
    if (!request.signal.aborted) error.value = extractErrorMessage(err, '加载搜索结果失败');
  } finally {
    if (!request.signal.aborted) loading.value = false;
  }
}
async function open(hit: ConversationHit) {
  openRequest?.abort();
  const request = new AbortController();
  openRequest = request;
  try {
    await props.openHit(hit, request.signal);
  } catch (err) {
    if (request.signal.aborted) return;
    if (axios.isAxiosError(err) && err.response?.status === 404) {
      emit('missing', hit.conversation.id);
      ElMessage.info('该会话已删除，已刷新搜索结果');
      restart();
    } else {
      ElMessage.error(extractErrorMessage(err, '打开会话失败'));
    }
  }
}

function focusResult(id: string) {
  list.value?.querySelector<HTMLButtonElement>(`[data-hit="${CSS.escape(id)}"]`)?.focus();
}
defineExpose({ focusResult });
watch(() => props.projectId, () => { query.value = ''; }, { flush: 'sync' });
watch([keyword, () => props.projectId], restart, { flush: 'sync' });
onUnmounted(cancel);
</script>

<style scoped>
.history-search { padding: 10px 10px 0; }
.history-browse { flex: 1; min-height: 0; display: flex; flex-direction: column; }
.search-results { flex: 1; min-height: 0; overflow: auto; padding: 10px; }
.result { display: block; width: 100%; text-align: left; margin: 0 0 6px; padding: 9px 10px; border: 2px solid transparent;
  border-radius: 10px; color: inherit; background: transparent; font: inherit; cursor: pointer; }
.result:hover, .result:focus-visible { background: var(--panel-alt); }
.result[aria-current=true] { background: var(--sk-chip); border-color: var(--sk-ink); }
.result strong { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 13px; }
.snippet { font-size: 12px; color: var(--muted); display: -webkit-box; -webkit-line-clamp: 2;
  -webkit-box-orient: vertical; overflow: hidden; overflow-wrap: anywhere; }
.status { color: var(--muted); font-size: 13px; padding: 10px 4px; }
</style>
