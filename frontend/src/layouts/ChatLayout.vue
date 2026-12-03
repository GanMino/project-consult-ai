<template>
  <div class="chat-shell">
    <aside class="chat-sidebar">
      <div class="sidebar-brand">
        <div class="brand-badge sk-title">AI</div>
        <div class="brand-text">
          <div class="sk-title brand-name">项目咨询 AI</div>
          <div class="brand-tag">CODE AGENT</div>
        </div>
      </div>

      <div class="sidebar-section">
        <div class="section-label">当前工程</div>
        <el-select
          :model-value="selectedProjectId"
          @change="selectProject"
          :placeholder="projectOptions.length ? '选择工程' : '暂无就绪工程'"
          class="full-width"
          :disabled="projectOptions.length === 0"
        >
          <el-option
            v-for="project in projectOptions"
            :key="project.id"
            :label="project.name"
            :value="project.id"
          />
        </el-select>
        <p v-if="selectedProject?.description" class="project-desc">{{ selectedProject.description }}</p>
        <el-button
          type="primary"
          class="new-chat-btn"
          :disabled="!selectedProject || creating"
          @click="handleNewConversation()"
        >
          + 新建会话
        </el-button>
      </div>

      <div class="conversation-list">
        <div v-if="loadingConversations" class="empty-hint">加载会话列表...</div>
        <div v-else-if="conversations.length === 0" class="empty-hint">
          {{ selectedProjectId ? '点击「新建会话」或直接在右侧提问' : '等待管理员接入就绪工程' }}
        </div>
        <div
          v-for="conv in conversations"
          :key="conv.id"
          :class="['conv-item', { 'is-active': conv.id === activeConversationId }]"
          @click="selectConversation(conv)"
        >
          <button type="button" class="conv-main" :aria-current="conv.id === activeConversationId ? 'true' : undefined" @click.stop="selectConversation(conv)">
            <div class="conv-title">{{ conv.title }}</div>
            <div class="conv-meta">
              <span>{{ conv.projectName }}</span>
              <span v-if="runs.has(conv.id)" class="sk-badge is-running mini-badge">生成中</span>
              <span v-if="conv.projectDeleted" class="sk-badge is-danger mini-badge">已移除</span>
            </div>
          </button>
          <button
            type="button"
            class="conv-del-btn"
            aria-label="删除会话"
            title="删除会话"
            :disabled="runs.has(conv.id)"
            @click.stop="handleDeleteConversation(conv)"
          >
            ✕
          </button>
        </div>
      </div>

      <div class="user-card">
        <div class="user-meta">
          <span class="user-name">{{ authStore.user?.username ?? '-' }}</span>
          <span :class="['sk-badge', authStore.isAdmin ? 'is-warn' : 'is-muted']">
            {{ authStore.user?.role ?? 'USER' }}
          </span>
        </div>
        <div class="user-actions">
          <el-button link size="small" @click="pwdDialogOpen = true">改密</el-button>
          <el-button link size="small" type="danger" @click="handleLogout">退出</el-button>
        </div>
      </div>

      <footer class="sidebar-footer">
        <button
          type="button"
          class="sk-icon-btn"
          :aria-label="uiStore.theme === 'light' ? '切换到暗色主题' : '切换到亮色主题'"
          :title="uiStore.theme === 'light' ? '切换到暗色主题' : '切换到亮色主题'"
          @click="uiStore.toggleTheme()"
        >
          {{ uiStore.theme === 'light' ? '🌙' : '☀️' }}
        </button>
        <button
          type="button"
          class="sk-icon-btn"
          :aria-label="uiStore.vfxEnabled ? '关闭 Sakuga 特效' : '开启 Sakuga 特效'"
          :title="uiStore.vfxEnabled ? '特效：开启' : '特效：关闭'"
          @click="uiStore.toggleVfx()"
        >
          {{ uiStore.vfxEnabled ? '✦' : '✧' }}
        </button>
        <el-button v-if="authStore.isAdmin" size="small" @click="router.push('/admin')">
          管理后台
        </el-button>
      </footer>
    </aside>

    <main class="chat-main">
      <header class="chat-topbar">
        <div class="topbar-left">
          <span class="sk-title topbar-title">
            {{ activeConversation ? activeConversation.title : '代码咨询工作台' }}
          </span>
          <span v-if="activeConversation" class="sk-badge is-muted">
            {{ activeConversation.projectName }}
          </span>
          <span v-if="activeConversation?.projectDeleted" class="sk-badge is-danger">
            工程已移除 · 只读
          </span>
        </div>
        <span :class="['sk-badge', streaming ? 'is-running' : 'is-ok']">
          {{ streaming ? 'Agent 探索生成中' : `已登录 · ${authStore.user?.username ?? ''}` }}
        </span>
      </header>

      <section ref="streamContainerRef" class="chat-stream" @scroll="onStreamScroll">
        <div class="stream-column">
          <div v-if="loadingMessages" class="sk-panel-sm welcome-card">加载历史对话...</div>

          <div v-else-if="messages.length === 0" class="sk-panel-sm welcome-card">
            <h2 class="sk-title">欢迎使用项目咨询 AI</h2>
            <p>
              围绕已接入的源码工程提问业务流程、接口逻辑与架构设计，系统将基于真实源码给出简洁、清晰的回答。
            </p>
          </div>

          <template v-for="(msg, index) in messages" :key="msg.id">
            <div v-if="msg.role === 'user'" class="msg-user-wrap">
              <div class="msg-user sk-panel-sm">{{ msg.content }}</div>
            </div>

            <article v-else class="msg-assistant sk-panel-sm">
              <div class="assistant-head">
                <span class="assistant-label">AI 回答</span>
                <button
                  v-if="parsedMessage(msg).answer && !(streaming && index === messages.length - 1)"
                  type="button"
                  class="assistant-copy-btn"
                  @click="copyAnswerText(parsedMessage(msg).answer, $event)"
                >
                  复制回答
                </button>
              </div>

              <ToolTraceTimeline
                v-if="(msg.toolTrace && msg.toolTrace.length > 0) || parsedMessage(msg).thoughts.length > 0"
                :items="msg.toolTrace ?? []"
                :thoughts="parsedMessage(msg).thoughts"
                :thinking="parsedMessage(msg).isThinkingOpen"
                :streaming="streaming && index === messages.length - 1"
              />

              <MarkdownContent v-if="parsedMessage(msg).answer" :content="parsedMessage(msg).answer" />
              <div
                v-else-if="streaming && index === messages.length - 1"
                class="thinking-hint"
              >
                <span class="thinking-pulse" aria-hidden="true" />
                正在分析工程内容并整理最终回答...
              </div>

              <div
                v-if="canViewCodeForActive && msg.citations && msg.citations.length > 0"
                class="citations-bar"
              >
                <span class="citations-label">参考源码：</span>
                <button
                  v-for="cit in msg.citations"
                  :key="`${cit.path}:${cit.startLine}:${cit.endLine}`"
                  type="button"
                  class="citation-pill"
                  :disabled="Boolean(activeConversation?.projectDeleted)"
                  @click="openCitation(cit)"
                >
                  <span class="sk-mono">{{ cit.path }}</span>
                  <span class="tabular-nums cit-range">:{{ cit.startLine }}-{{ cit.endLine }}</span>
                </button>
              </div>
            </article>
          </template>
        </div>

        <el-button
          v-if="userScrolledUp && streaming"
          class="scroll-bottom-btn"
          size="small"
          type="primary"
          @click="resumeAutoScroll"
        >
          回到底部 ↓
        </el-button>
      </section>

      <footer class="chat-composer">
        <div class="composer-inner sk-panel-sm">
          <el-alert
            v-if="activeConversation?.projectDeleted"
            type="warning"
            :closable="false"
            show-icon
            title="该会话所属工程已被管理员移除，当前仅支持只读回看历史记录，不可继续提问或预览源文件。"
            style="margin-bottom: 10px"
          />

          <el-button class="thinking-toggle" size="small" :type="deepThinking ? 'primary' : 'default'"
            :aria-pressed="deepThinking" :disabled="!canCompose || streaming"
            title="先制定核查计划，再检索源码交叉验证" @click="deepThinking = !deepThinking">
            {{ deepThinking ? '✓ 深度思考' : '深度思考' }}
          </el-button>
          <div class="composer-row">
            <el-input
              v-model="draft"
              type="textarea"
              :rows="2"
              resize="none"
              :disabled="!canCompose"
              placeholder="输入关于该工程架构、业务逻辑、接口调用链的问题（Enter 发送 / Shift+Enter 换行）"
              @keydown="handleComposerKeydown"
            />
            <div class="composer-actions">
              <el-button
                v-if="streaming"
                type="danger"
                @click="handleStopStreaming"
              >
                停止生成
              </el-button>
              <el-button
                v-else
                type="primary"
                :disabled="!canCompose || !draft.trim()"
                @click="handleSend($event)"
              >
                发送提问
              </el-button>
            </div>
          </div>
        </div>
      </footer>
    </main>

    <CodePreviewDrawer
      v-model:visible="drawerVisible"
      :project-id="drawerProjectId"
      :citation="activeCitation"
    />

    <ChangePasswordDialog v-model="pwdDialogOpen" />
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import {
  cancelAskApi,
  createConversationApi,
  deleteConversationApi,
  listConversationsApi,
  listMessagesApi,
  streamAskApi,
  type ConversationItem,
  type FileCitation,
  type MessageItem,
  type ToolTraceItem
} from '@/api/consult';
import { extractErrorMessage } from '@/api/http';
import { listReadyProjectsApi, type UserProjectItem } from '@/api/projects';
import ChangePasswordDialog from '@/components/ChangePasswordDialog.vue';
import CodePreviewDrawer from '@/components/CodePreviewDrawer.vue';
import MarkdownContent from '@/components/MarkdownContent.vue';
import ToolTraceTimeline from '@/components/ToolTraceTimeline.vue';
import { useAuthStore } from '@/stores/auth';
import { useUiStore } from '@/stores/ui';
import { sakugaFx } from '@/utils/sakuga-fx';
import { splitThinkContent, type ParsedAssistantOutput } from '@/utils/thoughtParser';

const uiStore = useUiStore();
const authStore = useAuthStore();
const router = useRouter();

const projects = ref<UserProjectItem[]>([]);
const selectedProjectId = ref('');
const allConversations = ref<ConversationItem[]>([]);
const conversations = computed(() => allConversations.value.filter(c => c.projectId === selectedProjectId.value));
const projectOptions = computed(() => {
  const options = new Map(projects.value.map(p => [p.id, { id: p.id, name: p.name }]));
  for (const c of allConversations.value) {
    if (!options.has(c.projectId)) options.set(c.projectId, { id: c.projectId, name: c.projectName + '（只读）' });
  }
  return [...options.values()];
});
const activeConversationId = ref<string | null>(null);
const messages = ref<MessageItem[]>([]);
const loadingConversations = ref(false);
const loadingMessages = ref(false);

const draft = ref('');
const runs = reactive(new Map<string, { messages: MessageItem[]; controller: AbortController }>());
const streaming = computed(() => runs.has(activeConversationId.value ?? ''));
const creating = ref(false);
const deepThinking = ref(false);
let selectionVersion = 0;
const userScrolledUp = ref(false);
const streamContainerRef = ref<HTMLElement | null>(null);
const pwdDialogOpen = ref(false);

const drawerVisible = ref(false);
const activeCitation = ref<FileCitation | null>(null);



const selectedProject = computed(
  () => projects.value.find((item) => item.id === selectedProjectId.value) ?? null
);

const activeConversation = computed(
  () => conversations.value.find((item) => item.id === activeConversationId.value) ?? null
);

const canCompose = computed(() => {
  if (activeConversation.value?.projectDeleted) {
    return false;
  }
  return Boolean(selectedProject.value) && !loadingMessages.value && !creating.value;
});

const drawerProjectId = computed(
  () => activeConversation.value?.projectId ?? (selectedProjectId.value || null)
);

const canViewCodeForActive = computed(() => {
  if (activeConversation.value) {
    return Boolean(activeConversation.value.canViewCode);
  }
  if (selectedProject.value) {
    return Boolean(selectedProject.value.canViewCode);
  }
  return Boolean(authStore.isAdmin);
});

function parsedMessage(msg: MessageItem): ParsedAssistantOutput {
  return splitThinkContent(msg.content || '');
}

async function copyAnswerText(answer: string, event?: MouseEvent): Promise<void> {
  if (!answer) return;
  try {
    await navigator.clipboard.writeText(answer);
    if (event?.currentTarget instanceof HTMLElement) {
      sakugaFx.kiraAt(event.currentTarget);
    }
    ElMessage.success('已复制回答内容');
  } catch {
    ElMessage.error('复制失败，请手动选中复制');
  }
}

function scrollToBottom(force = false): void {
  if (!force && userScrolledUp.value) {
    return;
  }
  const el = streamContainerRef.value;
  if (el) {
    el.scrollTop = el.scrollHeight;
  }
}

function onStreamScroll(): void {
  const el = streamContainerRef.value;
  if (!el) return;
  const distFromBottom = el.scrollHeight - el.scrollTop - el.clientHeight;
  userScrolledUp.value = distFromBottom > 48;
}

function resumeAutoScroll(): void {
  userScrolledUp.value = false;
  scrollToBottom(true);
}

async function loadInitial(): Promise<void> {
  loadingConversations.value = true;
  try {
    const [readyList, convList] = await Promise.all([
      listReadyProjectsApi(),
      listConversationsApi()
    ]);
    projects.value = readyList;
    allConversations.value = convList;
    if (projectOptions.value.length) await selectProject(projectOptions.value[0].id);
  } catch (err) {
    ElMessage.error(extractErrorMessage(err, '初始化工作台失败'));
  } finally {
    loadingConversations.value = false;
  }
}

function resetSelection(id: string | null) {
  selectionVersion++;
  activeConversationId.value = id;
  messages.value = [];
  loadingMessages.value = false;
  userScrolledUp.value = false;
  drawerVisible.value = false;
  draft.value = '';
}

async function selectProject(id: string) {
  selectedProjectId.value = id;
  resetSelection(null);
  if (conversations.value.length) await selectConversation(conversations.value[0]);
}

async function selectConversation(conv: ConversationItem): Promise<void> {
  if (conv.id === activeConversationId.value || conv.projectId !== selectedProjectId.value) return;
  resetSelection(conv.id);
  const version = selectionVersion;
  const run = runs.get(conv.id);
  if (run) {
    messages.value = run.messages;
  } else {
    loadingMessages.value = true;
    try {
      const history = await listMessagesApi(conv.id);
      if (version !== selectionVersion) return;
      messages.value = history;
    } catch (err) {
      if (version === selectionVersion) ElMessage.error(extractErrorMessage(err, '加载会话历史失败'));
    } finally {
      if (version === selectionVersion) loadingMessages.value = false;
    }
  }
  await nextTick();
  if (version === selectionVersion) scrollToBottom(true);
}

async function handleNewConversation(): Promise<string | undefined> {
  if (!selectedProject.value || creating.value) return;
  const version = selectionVersion;
  creating.value = true;
  try {
    const created = await createConversationApi(selectedProjectId.value);
    allConversations.value.unshift(created);
    if (version !== selectionVersion) return;
    resetSelection(created.id);
    return created.id;
  } catch (err) {
    ElMessage.error(extractErrorMessage(err, '创建会话失败'));
  } finally {
    creating.value = false;
  }
}

async function handleDeleteConversation(conv: ConversationItem): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确定删除会话「${conv.title}」吗？删除后聊天记录不可恢复。`,
      '删除会话',
      {
        confirmButtonText: '确认删除',
        cancelButtonText: '取消',
        type: 'warning'
      }
    );
    await deleteConversationApi(conv.id);
    allConversations.value = allConversations.value.filter((item) => item.id !== conv.id);
    if (activeConversationId.value === conv.id) {
      resetSelection(null);
      if (conversations.value.length) {
        await selectConversation(conversations.value[0]);
      } else {
        messages.value = [];
      }
    }
    ElMessage.success('会话已删除');
  } catch (err) {
    if (err !== 'cancel' && err !== 'close') {
      ElMessage.error(extractErrorMessage(err, '删除会话失败'));
    }
  }
}

function handleComposerKeydown(event: KeyboardEvent | Event): void {
  const ke = event as KeyboardEvent;
  if (ke.isComposing || ke.keyCode === 229) {
    return;
  }
  if (ke.key === 'Enter' && !ke.shiftKey) {
    ke.preventDefault();
    if (!streaming.value && canCompose.value && draft.value.trim()) {
      void handleSend();
    }
  }
}

async function handleSend(event?: MouseEvent): Promise<void> {
  const question = draft.value.trim();
  if (!question || streaming.value || !canCompose.value) {
    return;
  }

  const thinking = deepThinking.value;
  const convId = activeConversationId.value ?? await handleNewConversation();
  if (!convId || activeConversationId.value !== convId || runs.has(convId)) return;

  if (event?.currentTarget instanceof HTMLElement) {
    sakugaFx.burstAt(event.currentTarget);
  }

  const nowIso = new Date().toISOString();
  messages.value.push({
    id: `temp-u-${Date.now()}`,
    conversationId: convId,
    role: 'user',
    content: question,
    toolTrace: null,
    citations: null,
    createdAt: nowIso
  });

  const assistantMsg: MessageItem = {
    id: `temp-a-${Date.now()}`,
    conversationId: convId,
    role: 'assistant',
    content: '',
    toolTrace: [],
    citations: [],
    createdAt: nowIso
  };
  messages.value.push(assistantMsg);
  const target = messages.value[messages.value.length - 1];
  const controller = new AbortController();
  runs.set(convId, { messages: messages.value, controller });
  const scrollIfVisible = () => nextTick(() => {
    if (activeConversationId.value === convId) scrollToBottom();
  });

  const currentConv = conversations.value.find((c) => c.id === convId);
  if (currentConv && currentConv.title === '新会话') {
    currentConv.title = question.slice(0, 30);
  }

  draft.value = '';
  userScrolledUp.value = false;
  void scrollIfVisible();

  try {
    await streamAskApi(convId, question, controller.signal, {
      onTool: (toolItem: ToolTraceItem) => {
        const trace = target.toolTrace ?? [];
        const existingIdx = trace.findIndex((t) => t.step === toolItem.step);
        if (existingIdx >= 0) {
          trace.splice(existingIdx, 1, toolItem);
        } else {
          trace.push(toolItem);
        }
        target.toolTrace = [...trace];
        void scrollIfVisible();
      },
      onClearDraft: ({ thought }) => {
        if (thought) {
          const trace = target.toolTrace ?? [];
          const existingIdx = trace.findIndex((t) => t.step === thought.step);
          if (existingIdx >= 0) {
            trace.splice(existingIdx, 1, thought);
          } else {
            trace.push(thought);
          }
          target.toolTrace = [...trace];
        }
        target.content = '';
        void scrollIfVisible();
      },
      onDelta: (text: string) => {
        target.content += text;
        void scrollIfVisible();
      },
      onDone: ({ messageId, citations }) => {
        if (messageId) {
          target.id = messageId;
        }
        target.citations = citations;
        void scrollIfVisible();
      },
      onError: ({ message }) => {
        ElMessage.error(message);
      },
      onUnauthorized: () => {
        authStore.logout();
        void router.push('/login');
      }
    }, thinking);
  } catch (err) {
    if ((err as Error).name !== 'AbortError') {
      ElMessage.error(extractErrorMessage(err, '提问失败'));
    }
  } finally {
    runs.delete(convId);
  }
}

async function handleStopStreaming(): Promise<void> {
  const id = activeConversationId.value;
  const run = id && runs.get(id);
  if (!id || !run) return;
  try {
    await cancelAskApi(id);
    run.controller.abort();
  } catch (err) {
    ElMessage.error(extractErrorMessage(err, '停止生成失败'));
  }
}

function openCitation(cit: FileCitation): void {
  if (!canViewCodeForActive.value || activeConversation.value?.projectDeleted) {
    return;
  }
  activeCitation.value = cit;
  drawerVisible.value = true;
}

async function handleLogout(): Promise<void> {
  for (const run of runs.values()) run.controller.abort();
  authStore.logout();
  await router.push('/login');
}

onMounted(() => {
  void loadInitial();
});

onUnmounted(() => {
  for (const run of runs.values()) run.controller.abort();
});
</script>

<style scoped>
.chat-shell {
  display: flex;
  height: 100vh;
  width: 100%;
  overflow: hidden;
}

.chat-sidebar {
  width: 260px;
  flex: 0 0 260px;
  background: var(--panel);
  border-right: var(--sk-bw-sm) solid var(--sk-ink);
  box-shadow: 4px 0 0 var(--sk-soft);
  display: flex;
  flex-direction: column;
  min-height: 0;
  z-index: 10;
}

.sidebar-brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 16px;
  border-bottom: 2px solid var(--line);
}

.brand-badge {
  width: 36px;
  height: 36px;
  display: grid;
  place-items: center;
  background: var(--sk-pri);
  color: var(--sk-on-pri);
  border: var(--sk-bw-sm) solid var(--sk-ink);
  border-radius: 10px;
  box-shadow: 3px 3px 0 var(--sk-soft);
}

.brand-name {
  font-size: 16px;
}

.brand-tag {
  font-size: 10px;
  font-weight: 800;
  letter-spacing: 1px;
  color: var(--sk-acc);
}

.sidebar-section {
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  border-bottom: 2px solid var(--line);
}

.section-label {
  font-size: 12px;
  font-weight: 800;
  color: var(--muted);
}

.full-width {
  width: 100%;
}

.project-desc {
  margin: 0;
  font-size: 12px;
  color: var(--muted);
  line-height: 1.4;
}

.new-chat-btn {
  width: 100%;
}

.conversation-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 10px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.empty-hint {
  padding: 8px 6px;
  font-size: 12.5px;
  color: var(--muted);
}

.conv-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 9px 10px;
  border-radius: 10px;
  border: 2px solid transparent;
  cursor: pointer;
  transition: background-color 0.15s, border-color 0.15s;
}

.conv-item:hover {
  background: var(--panel-alt);
}

.conv-item.is-active {
  background: var(--sk-chip);
  border-color: var(--sk-ink);
  box-shadow: 2px 3px 0 var(--sk-soft);
}

.thinking-toggle { margin-bottom: 8px; }

.conv-main {
  border: 0;
  padding: 0;
  background: transparent;
  color: inherit;
  text-align: left;
  font: inherit;
  cursor: pointer;
  flex: 1;
  min-width: 0;
}

.conv-title {
  font-size: 13px;
  font-weight: 700;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.conv-meta {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 11px;
  color: var(--muted);
  margin-top: 2px;
}

.mini-badge {
  padding: 0 5px;
  font-size: 10px;
}

.conv-del-btn {
  border: 0;
  background: transparent;
  color: var(--muted);
  cursor: pointer;
  font-size: 12px;
  padding: 2px 5px;
  border-radius: 6px;
  opacity: 0.7;
}

.conv-del-btn:hover {
  opacity: 1;
  color: var(--err-ink);
  background: var(--sk-tone-danger-bg);
}

.user-card {
  padding: 10px 14px;
  border-top: 2px solid var(--line);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.user-meta {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.user-name {
  font-weight: 700;
  font-size: 13px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.user-actions {
  display: flex;
  align-items: center;
  gap: 4px;
}

.sidebar-footer {
  padding: 12px 14px;
  border-top: 2px solid var(--line);
  background: var(--panel-alt);
  display: flex;
  align-items: center;
  gap: 8px;
}

.sidebar-footer :last-child {
  margin-left: auto;
}

.chat-main {
  flex: 1;
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
  position: relative;
}

.chat-topbar {
  height: 54px;
  flex-shrink: 0;
  padding: 0 24px;
  background: var(--panel);
  border-bottom: 2px solid var(--line);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.topbar-left {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.topbar-title {
  font-size: 16.5px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chat-stream {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 20px 24px;
  position: relative;
}

.stream-column {
  max-width: 900px;
  margin: 0 auto;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.welcome-card {
  padding: 20px 24px;
}

.welcome-card h2 {
  margin: 0 0 8px;
  font-size: 18px;
}

.welcome-card p {
  margin: 0;
  color: var(--muted);
}

.msg-user-wrap {
  display: flex;
  justify-content: flex-end;
}

.msg-user {
  max-width: 78%;
  padding: 12px 16px;
  background: var(--sk-tone-blue-bg);
  color: var(--sk-tone-blue-ink);
  font-weight: 600;
  white-space: pre-wrap;
  word-break: break-word;
}

.msg-assistant {
  padding: 18px 22px;
  background: var(--panel);
}

.assistant-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 10px;
}

.assistant-label {
  font-size: 11.5px;
  font-weight: 800;
  letter-spacing: 0.4px;
  color: var(--muted);
}

.assistant-copy-btn {
  border: 1px solid var(--line);
  background: var(--panel-alt);
  color: var(--muted);
  border-radius: 6px;
  padding: 2px 9px;
  font-size: 11.5px;
  font-weight: 700;
  cursor: pointer;
  transition: color 0.14s ease, border-color 0.14s ease, background-color 0.14s ease;
}

.assistant-copy-btn:hover {
  color: var(--sk-ink);
  border-color: var(--sk-ink);
  background: var(--sk-chip);
}

.thinking-hint {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  color: var(--muted);
  font-size: 13px;
  padding: 4px 0;
}

.thinking-pulse {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--sk-pri);
  animation: pulseHint 1.2s ease-in-out infinite;
}

@keyframes pulseHint {
  0%,
  100% {
    opacity: 0.35;
  }
  50% {
    opacity: 1;
  }
}

.citations-bar {
  margin-top: 14px;
  padding-top: 10px;
  border-top: 1.5px solid var(--line);
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.citations-label {
  font-size: 12px;
  font-weight: 800;
  color: var(--muted);
}

.citation-pill {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 4px 10px;
  border-radius: 999px;
  border: 2px solid var(--sk-ink);
  background: var(--sk-chip);
  color: var(--sk-ink);
  font-size: 12px;
  font-weight: 700;
  cursor: pointer;
  box-shadow: 2px 2px 0 var(--sk-soft);
  transition: transform 0.12s var(--sk-ease);
}

.citation-pill:hover:not(:disabled) {
  transform: translate(-1px, -1px);
  background: var(--sk-tone-gold-bg);
}

.citation-pill:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.cit-range {
  color: var(--sk-pri);
  font-size: 11px;
}

.scroll-bottom-btn {
  position: sticky;
  bottom: 12px;
  left: 50%;
  transform: translateX(-50%);
  z-index: 20;
}

.chat-composer {
  flex-shrink: 0;
  padding: 10px 24px 16px;
}

.composer-inner {
  max-width: 860px;
  margin: 0 auto;
  padding: 12px;
}

.composer-row {
  display: flex;
  align-items: flex-end;
  gap: 10px;
}

.composer-actions {
  flex-shrink: 0;
}
</style>
