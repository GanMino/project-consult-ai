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

      <ConversationSearch ref="searchPanel" :project-id="selectedProjectId" :active-id="activeConversationId"
        :open-hit="openSearchHit" @missing="forgetSearchResult" @reset="searchOrigin = null">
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
            <div class="conv-title">{{ conv.title }} <small v-if="conv.relatedProjectIds?.length">联合 {{ conv.relatedProjectIds.length + 1 }} 个工程</small></div>
            <div class="conv-meta">
              <span>{{ conv.projectName }}</span>
              <span v-if="runs.has(conv.id)" class="sk-badge is-running mini-badge">生成中</span>
              <span v-if="conv.projectDeleted" class="sk-badge is-danger mini-badge">已移除</span>
            </div>
          </button>
          <button
            type="button"
            class="conv-rename-btn"
            aria-label="重命名会话"
            title="重命名会话"
            :disabled="runs.has(conv.id)"
            @click.stop="handleRenameConversation(conv)"
          >
            ✎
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

      </ConversationSearch>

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
          <el-button v-if="searchOrigin === activeConversationId && searchOrigin" link size="small"
            @click="searchPanel?.focusResult(searchOrigin)">返回搜索结果</el-button>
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
        <div class="topbar-right">
          <el-button
            v-if="activeConversation && messages.length > 0 && !streaming"
            size="small"
            @click="handleExportMarkdown"
          >
            导出 MD
          </el-button>
          <span :class="['sk-badge', streaming ? 'is-running' : 'is-ok']">
            {{ streaming ? 'Agent 探索生成中' : `已登录 · ${authStore.user?.username ?? ''}` }}
          </span>
        </div>
      </header>

      <section ref="streamContainerRef" class="chat-stream" @scroll="onStreamScroll">
        <div class="stream-column">
          <div v-if="loadingMessages" class="sk-panel-sm welcome-card">加载历史对话...</div>

          <div v-else-if="messages.length === 0" class="sk-panel-sm welcome-card">
            <h2 class="sk-title">欢迎使用项目咨询 AI</h2>
            <p>
              围绕已接入的源码工程提问业务流程、接口逻辑与架构设计，系统将基于真实源码给出简洁、清晰的回答。
            </p>
            <div v-if="selectedProject?.quickPrompts?.length" class="quick-prompts-grid">
              <button
                v-for="(item, idx) in selectedProject.quickPrompts"
                :key="`${item.title}-${idx}`"
                type="button"
                class="quick-prompt-card"
                :disabled="!canCompose || streaming"
                @click="useQuickPrompt(item.prompt, $event)"
              >
                <div class="qp-card-title">{{ item.title }}</div>
                <div class="qp-card-body">{{ item.prompt }}</div>
              </button>
            </div>
          </div>

          <template v-for="(msg, index) in messages" :key="msg.id">
            <div v-if="msg.role === 'user'" class="msg-user-wrap" :id="'msg-' + msg.id" tabindex="-1">
              <div class="msg-user sk-panel-sm">{{ msg.content }}
                <MessageAttachment v-for="(file, i) in msg.attachments" :key="file.id || file.name" :attachment="file" :message-id="msg.id"
                  :conversation-id="msg.conversationId" :file="msg.localFiles?.[i]" />
              </div>
            </div>

            <article v-else class="msg-assistant sk-panel-sm" :id="'msg-' + msg.id" tabindex="-1">
              <div class="assistant-head">
                <span class="assistant-label">AI 回答</span>
                <div class="assistant-actions">
                  <button
                    v-if="index === messages.length - 1 && !streaming && canCompose && !activeConversation?.projectDeleted"
                    type="button"
                    class="assistant-copy-btn"
                    @click="handleRegenerate(index, $event)"
                  >
                    重新提问
                  </button>
                  <button
                    v-if="parsedMessage(msg).answer && !(streaming && index === messages.length - 1)"
                    type="button"
                    class="assistant-copy-btn"
                    @click="copyAnswerText(parsedMessage(msg).answer, $event)"
                  >
                    复制回答
                  </button>
                </div>
              </div>

              <div v-if="visibleRun && index === messages.length - 1" class="run-status" role="status">
                <span v-if="visibleRun.limit">已用 {{ visibleRun.round }}/{{ visibleRun.limit }} 轮检索</span>
                <span v-if="visibleRun.reconnecting">正在恢复连接…</span>
                <span v-else-if="msg.toolTrace?.[msg.toolTrace.length - 1]?.status === 'running'">{{ msg.toolTrace[msg.toolTrace.length - 1]?.argsSummary }}</span>
              </div>
              <ToolTraceTimeline
                v-if="(msg.toolTrace && msg.toolTrace.length > 0) || parsedMessage(msg).thoughts.length > 0"
                :items="msg.toolTrace ?? []"
                :thoughts="parsedMessage(msg).thoughts"
                :thinking="parsedMessage(msg).isThinkingOpen"
                :streaming="streaming && index === messages.length - 1"
              />

              <MarkdownContent v-if="parsedMessage(msg).answer" :content="parsedMessage(msg).answer" :streaming="streaming && index === messages.length - 1" />
              <div
                v-else-if="streaming && index === messages.length - 1"
                class="thinking-hint"
              >
                <span class="thinking-pulse" aria-hidden="true" />
                正在分析工程内容并整理最终回答...
              </div>

              <div v-if="msg.finishReason === 'LENGTH' && !(streaming && index === messages.length - 1)" class="run-status">
                <span>回答达到输出上限</span>
                <el-button v-if="index === messages.length - 1 && canCompose" size="small"
                  @click="continueAnswer(msg)">继续生成</el-button>
              </div>
              <div v-else-if="msg.finishReason === 'CANCELLED'" class="run-status">已停止生成</div>
              <div v-else-if="msg.finishReason === 'ERROR'" class="run-status">生成中断</div>
              <div
                v-if="canViewCodeForActive && msg.citations && msg.citations.length > 0"
                class="citations-bar"
              >
                <span class="citations-label">参考源码：</span>
                <button
                  v-for="cit in msg.citations"
                  :key="`${cit.projectId || ''}:${cit.path}:${cit.startLine}:${cit.endLine}`"
                  type="button"
                  class="citation-pill"
                  :disabled="Boolean(activeConversation?.projectDeleted)"
                  @click="openCitation(cit)"
                >
                  <span class="sk-mono">{{ cit.projectName ? cit.projectName + ' / ' : '' }}{{ cit.path }}</span>
                  <span class="tabular-nums cit-range">:{{ cit.startLine }}-{{ cit.endLine }}</span>
                </button>
              </div>
              <footer v-if="msg.content && !(streaming && index === messages.length - 1)" class="answer-version">
                <span :title="msg.sourceRevision || undefined">{{ formatRevision(msg.sourceRevision) }}</span>
                <el-button v-if="!activeConversation?.projectDeleted" link size="small" :disabled="!canCompose || streaming"
                  @click="prepareRevisionCheck(index)">按当前版本复核</el-button>
              </footer>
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

      <footer class="chat-composer" @paste="pasteAttachment" @dragenter="enterFileDrag"
        @dragover="overFileDrag" @dragleave="leaveFileDrag" @drop="dropAttachment">
        <div class="composer-inner sk-panel-sm" :class="{ 'file-dragging': dragDepth > 0 && canCompose && !streaming }">
          <div v-if="dragDepth > 0 && canCompose && !streaming" class="drop-prompt">松开以添加附件</div>
          <el-alert
            v-if="activeConversation?.projectDeleted"
            type="warning"
            :closable="false"
            show-icon
            title="该会话所属工程已被管理员移除，当前仅支持只读回看历史记录，不可继续提问或预览源文件。"
            style="margin-bottom: 10px"
          />

          <input ref="fileInput" type="file" multiple hidden :accept="acceptedFiles" @change="pickFile" />
          <div class="composer-toolbar">
            <el-button size="small" class="thinking-toggle" :disabled="!canCompose || streaming" @click="fileInput?.click()">
              添加附件
            </el-button>
            <el-button class="thinking-toggle" size="small" :type="deepThinking ? 'primary' : 'default'"
              :aria-pressed="deepThinking" :disabled="!canCompose || streaming"
              title="先制定核查计划，再检索源码交叉验证" @click="deepThinking = !deepThinking">
              {{ deepThinking ? '✓ 深度思考' : '深度思考' }}
            </el-button>
            <el-dropdown v-if="reasoningLevels.length" trigger="click" :disabled="!canCompose || streaming"
              @command="selectEffort">
              <el-button size="small" :disabled="!canCompose || streaming" aria-haspopup="menu">
                推理强度 · {{ effortLabels[effort] || '默认' }} ▾
              </el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item v-for="level in ['', ...reasoningLevels]" :key="level" :command="level">
                    {{ level === effort ? '✓ ' : '' }}{{ effortLabels[level] || '模型默认' }}
                  </el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
            <RelatedProjectPicker v-if="linkedOptions.length" :key="draftKey" v-model="relatedProjectIds"
              :options="linkedOptions" :disabled="!canCompose || streaming" />
          </div>
          <div v-if="pendingFiles.length" class="pending-attachments">
            <MessageAttachment v-for="(file, i) in pendingFiles" :key="file.name" draft :file="file"
              :attachment="{ name: file.name, mediaType: file.type }" @remove="pendingFiles = pendingFiles.filter((_, index) => index !== i)" />
          </div>
          <p v-if="visionHint" class="vision-hint" role="status">{{ visionHint }}</p>
          <div class="composer-row">
            <el-input
              v-model="draft"
              type="textarea"
              :rows="2"
              resize="none"
              :disabled="!canCompose"
              placeholder="输入问题，可粘贴截图或拖入附件（Enter 发送 / Shift+Enter 换行）"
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
                :disabled="!canCompose || (visionBlocked || (!draft.trim() && !pendingFiles.length))"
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
import { copyText } from '@/utils/clipboard';
import { watch, computed, nextTick, onMounted, onUnmounted, reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import {
  cancelAskApi,
  createConversationApi,
  deleteConversationApi,
  listConversationsApi,
  listMessagesApi,
  renameConversationApi,
  streamAskApi,
  continueAnswerApi, getRunApi, type RunSnapshot, type StreamAskCallbacks,
  type ConversationItem,
  type FileCitation,
  type MessageItem,
  type ToolTraceItem
} from '@/api/consult';
import { extractErrorMessage, http } from '@/api/http';
import { listReadyProjectsApi, type UserProjectItem } from '@/api/projects';
import ConversationSearch from '@/components/ConversationSearch.vue';
import type { ConversationHit } from '@/api/conversationSearch';
import ChangePasswordDialog from '@/components/ChangePasswordDialog.vue';
import RelatedProjectPicker from '@/components/RelatedProjectPicker.vue';
import CodePreviewDrawer from '@/components/CodePreviewDrawer.vue';
import MessageAttachment from '@/components/MessageAttachment.vue';
import MarkdownContent from '@/components/MarkdownContent.vue';
import ToolTraceTimeline from '@/components/ToolTraceTimeline.vue';
import { useComposerDrafts } from '@/stores/composerDrafts';
import { useAuthStore } from '@/stores/auth';
import { useUiStore } from '@/stores/ui';
import { downloadMarkdownFile, exportConversationMarkdown } from '@/utils/markdownExport';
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
const searchPanel = ref<InstanceType<typeof ConversationSearch>>();
const searchOrigin = ref<string | null>(null);
const activeConversationId = ref<string | null>(null);
const messages = ref<MessageItem[]>([]);
const loadingConversations = ref(false);
const loadingMessages = ref(false);

const draftKey = computed(() => authStore.user?.id && selectedProjectId.value
  ? [authStore.user.id, selectedProjectId.value, activeConversationId.value || 'new'].join('/') : '');
const { draft, files: pendingFiles, clearDraft, clearIfSent } = useComposerDrafts(draftKey);
const hasImage = computed(() => pendingFiles.value.some(f => /\.(png|jpe?g|webp)$/i.test(f.name)));
const vision = ref<'UNKNOWN' | 'PASSED' | 'FAILED' | 'loading'>('UNKNOWN');
const reasoningLevels = ref<string[]>([]);
const effort = ref('');
const effortLabels: Record<string, string> = { low: '低', medium: '中', high: '高', xhigh: '超高' };
function effortKey(id: string) {
  return 'consult.reasoning.' + authStore.user?.id + '.' + id;
}
function selectEffort(level: string) {
  effort.value = level;
  localStorage.setItem(effortKey(selectedProjectId.value), level);
}
watch(selectedProjectId, async (id, _, onCleanup) => {
  reasoningLevels.value = [];
  effort.value = '';
  vision.value = 'UNKNOWN';
  if (!projects.value.some(p => p.id === id)) return;
  const controller = new AbortController();
  onCleanup(() => controller.abort());
  vision.value = 'loading';
  try {
    const { data } = await http.get('/projects/' + id + '/vision', { signal: controller.signal });
    if (controller.signal.aborted) return;
    vision.value = data.status;
    reasoningLevels.value = data.reasoningLevels ?? [];
    const saved = localStorage.getItem(effortKey(id)) || '';
    if (reasoningLevels.value.includes(saved)) effort.value = saved;
  } catch { if (!controller.signal.aborted) vision.value = 'UNKNOWN'; }
}, { flush: 'sync' });
const visionBlocked = computed(() => hasImage.value && ['loading', 'FAILED'].includes(vision.value));
const visionHint = computed(() => {
  if (!hasImage.value || vision.value === 'PASSED') return '';
  if (vision.value === 'loading') return '正在核对当前工程模型的识图能力…';
  if (vision.value === 'FAILED') return '当前模型未通过识图测试。请移除图片，或请管理员更换模型并重新测试。';
  return '当前模型尚未经识图验证，发送后可能无法读取图片。';
});
const fileInput = ref<HTMLInputElement | null>(null);
const acceptedFiles = '.png,.jpg,.jpeg,.webp,.txt,.md,.csv,.json,.xml,.yaml,.yml,.log,.java,.js,.ts,.py,.sql,.css,.html,.vue,.properties,.sh';
function pickFile(event: Event) {
  const input = event.target as HTMLInputElement;
  attachFiles(Array.from(input.files ?? []));
  input.value = '';
}

const dragDepth = ref(0);
function enterFileDrag(event: DragEvent) {
  if (!event.dataTransfer?.types.includes('Files')) return;
  event.preventDefault();
  dragDepth.value++;
}
function overFileDrag(event: DragEvent) {
  if (!event.dataTransfer?.types.includes('Files')) return;
  event.preventDefault();
  event.dataTransfer.dropEffect = canCompose.value && !streaming.value ? 'copy' : 'none';
}
function leaveFileDrag(event: DragEvent) {
  if (event.dataTransfer?.types.includes('Files')) dragDepth.value = Math.max(0, dragDepth.value - 1);
}
function dropAttachment(event: DragEvent) {
  dragDepth.value = 0;
  if (!event.dataTransfer?.types.includes('Files')) return;
  event.preventDefault();
  attachFiles(Array.from(event.dataTransfer.files));
}
// Keep in sync with AskRequest.question's @Size constraint.
const questionLimit = 16_000;
function pasteAttachment(event: ClipboardEvent) {
  const clipboard = event.clipboardData;
  if (!clipboard) return;
  const files = Array.from(clipboard.files);
  if (!files.length) {
    for (const item of clipboard.items) {
      const file = item.kind === 'file' && item.getAsFile();
      if (file) files.push(file);
    }
  }
  if (files.length) {
    event.preventDefault();
    attachFiles(files);
    return;
  }
  const input = event.target;
  if (!(input instanceof HTMLTextAreaElement) || !canCompose.value) return;
  const text = clipboard.getData('text/plain');
  const remaining = input.value.length - (input.selectionEnd - input.selectionStart);
  if (!text || remaining + text.replace(/\r\n/g, '\n').length <= questionLimit) return;
  event.preventDefault();
  if (streaming.value) {
    ElMessage.warning('回答生成中，请在生成结束后粘贴长文本');
    return;
  }
  if (attachFiles([new File([text], '粘贴的文本.log', { type: 'text/plain;charset=utf-8' })])) {
    ElMessage.success('长文本已添加为 .log 附件');
  }
}
function attachFiles(files: File[]) {
  if (!canCompose.value || streaming.value || !files.length) return;
  if (pendingFiles.value.length + files.length > 6) {
    ElMessage.warning('每条消息最多支持 6 个附件');
    return;
  }
  const next = [...pendingFiles.value];
  const imageExtensions: Record<string, string> = { 'image/png': 'png', 'image/jpeg': 'jpg', 'image/webp': 'webp' };
  for (let file of files) {
    if (!file.name.includes('.') && imageExtensions[file.type]) {
      file = new File([file], (file.name || '截图') + '.' + imageExtensions[file.type], { type: file.type });
    }
    const ext = '.' + file.name.split('.').pop()?.toLowerCase();
    if (!acceptedFiles.split(',').includes(ext) || !file.size || file.size > 100 * 1024 * 1024) {
      ElMessage.error(file.name + '：请选择 100 MiB 以内的 PNG、JPEG、WebP 图片或 UTF-8 文本、代码文件');
      return;
    }
    const base = file.name.slice(0, -ext.length);
    let suffix = 2;
    let name = file.name;
    while (next.some(f => f.name === name)) name = base + ' (' + suffix++ + ')' + ext;
    next.push(name === file.name ? file : new File([file], name, { type: file.type }));
  }
  pendingFiles.value = next;
  return true;
}
interface ChatRun {
  messages: MessageItem[];
  controller: AbortController;
  round: number;
  limit: number;
  reconnecting: boolean;
}
const runs = reactive(new Map<string, ChatRun>());
const visibleRun = computed(() => runs.get(activeConversationId.value ?? ''));
function registerRun(id: string, items: MessageItem[]) {
  runs.set(id, { messages: items, controller: new AbortController(), round: 0, limit: 0, reconnecting: false });
  return runs.get(id)!;
}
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

const scopeEdits = reactive(new Map<string, string[]>());
const relatedProjectIds = computed({
  get: () => scopeEdits.get(draftKey.value) ?? activeConversation.value?.relatedProjectIds ?? [],
  set: (ids: string[]) => { scopeEdits.set(draftKey.value, ids); }
});
const linkedOptions = computed(() => {
  const options = projects.value.filter(p => p.id !== selectedProjectId.value).map(p => ({ id: p.id, name: p.name }));
  for (const id of relatedProjectIds.value) {
    if (!options.some(p => p.id === id)) options.push({ id, name: '已不可用 · ' + id.slice(0, 8) });
  }
  return options;
});

const canCompose = computed(() => {
  if (activeConversation.value?.projectDeleted) {
    return false;
  }
  return Boolean(selectedProject.value) && !loadingMessages.value && !creating.value;
});

const drawerProjectId = computed(
  () => activeCitation.value?.projectId ?? activeConversation.value?.projectId ?? (selectedProjectId.value || null)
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

function formatRevision(revision?: string | null): string {
  return revision ? revision.replace(/ @ ([0-9a-f]{12})[0-9a-f]{28}$/, ' @ $1') : '版本未记录';
}

function prepareRevisionCheck(answerIndex: number) {
  const prior = messages.value.slice(0, answerIndex).reverse().find(m => m.role === 'user');
  if (!prior) return;
  const names = (prior.attachments ?? []).map(file => file.name);
  relatedProjectIds.value = [...(messages.value[answerIndex].relatedProjectIds ?? [])];
  const revision = messages.value[answerIndex].sourceRevision;
  const request = [
    '请基于当前工程版本重新核查下面的问题，并重新读取相关实现。',
    revision ? '上次分析版本：' + revision : '',
    prior.content,
    names.length ? '相关附件：' + names.join('、') : ''
  ].filter(Boolean).join('\n');
  draft.value = draft.value ? draft.value + '\n\n' + request : request;
  void nextTick(() => streamContainerRef.value?.closest('main')?.querySelector('textarea')?.focus());
}

function parsedMessage(msg: MessageItem): ParsedAssistantOutput {
  return splitThinkContent(msg.content || '');
}

async function copyAnswerText(answer: string, event?: MouseEvent): Promise<void> {
  if (!answer) return;
  try {
    await copyText(answer);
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
    const previous = sessionStorage.getItem('consult.activeConversation.' + authStore.user?.id);
    const restored = convList.find(c => c.id === previous);
    if (restored) {
      selectedProjectId.value = restored.projectId;
      await selectConversation(restored);
    } else if (projectOptions.value.length) {
      await selectProject(projectOptions.value[0].id);
    }
  } catch (err) {
    ElMessage.error(extractErrorMessage(err, '初始化工作台失败'));
  } finally {
    loadingConversations.value = false;
  }
}

function resetSelection(id: string | null) {
  selectionVersion++;
  searchOrigin.value = null;
  activeConversationId.value = id;
  if (id) sessionStorage.setItem('consult.activeConversation.' + authStore.user?.id, id);
  messages.value = [];
  loadingMessages.value = false;
  userScrolledUp.value = false;
  drawerVisible.value = false;
}

async function selectProject(id: string) {
  selectedProjectId.value = id;
  resetSelection(null);
  if (conversations.value.length) await selectConversation(conversations.value[0]);
}

async function selectConversation(conv: ConversationItem, verifiedHistory?: MessageItem[]): Promise<void> {
  if ((conv.id === activeConversationId.value && !verifiedHistory) || conv.projectId !== selectedProjectId.value) return;
  resetSelection(conv.id);
  const version = selectionVersion;
  const run = runs.get(conv.id);
  if (run) {
    messages.value = run.messages;
  } else {
    loadingMessages.value = true;
    try {
      const snapshot = await getRunApi(conv.id);
      const history = verifiedHistory ?? await listMessagesApi(conv.id);
      if (version !== selectionVersion) return;
      messages.value = history;
      if (snapshot.active) {
        const recovered = registerRun(conv.id, messages.value);
        applySnapshot(conv.id, recovered, snapshot);
        void followRun(conv.id, recovered).finally(() => runs.delete(conv.id));
      }
    } catch (err) {
      if (version === selectionVersion) ElMessage.error(extractErrorMessage(err, '加载会话历史失败'));
    } finally {
      if (version === selectionVersion) loadingMessages.value = false;
    }
  }
  await nextTick();
  if (version === selectionVersion) scrollToBottom(true);
}

async function openSearchHit(hit: ConversationHit, signal: AbortSignal) {
  const conv = hit.conversation;
  const version = selectionVersion;
  // Revalidate an old search result against the authenticated history endpoint, including the current conversation.
  const history = await listMessagesApi(conv.id);
  if (signal.aborted || version !== selectionVersion || conv.projectId !== selectedProjectId.value) return;
  if (!allConversations.value.some(c => c.id === conv.id)) allConversations.value.unshift(conv);
  if (conv.id !== activeConversationId.value) {
    await selectConversation(conv, history);
  } else if (!runs.has(conv.id)) {
    messages.value = history;
  }
  await nextTick();
  if (signal.aborted || activeConversationId.value !== conv.id) return;
  searchOrigin.value = conv.id;
  if (!hit.messageId) {
    streamContainerRef.value?.scrollTo({ top: 0 });
    return;
  }
  // A just-sent optimistic message can still have a temporary client ID until its stream completes.
  const index = history.findIndex(m => m.id === hit.messageId);
  const visible = messages.value.find(m => m.id === hit.messageId) ?? messages.value[index];
  const node = visible && document.getElementById('msg-' + visible.id);
  if (node) {
    node.focus({ preventScroll: true });
    node.scrollIntoView({ block: 'center' });
    onStreamScroll();
  }
}

function forgetSearchResult(id: string) {
  allConversations.value = allConversations.value.filter(c => c.id !== id);
  if (id === activeConversationId.value) resetSelection(null);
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

async function handleRenameConversation(conv: ConversationItem): Promise<void> {
  try {
    const { value } = await ElMessageBox.prompt('请输入新的会话名称', '重命名会话', {
      confirmButtonText: '保存',
      cancelButtonText: '取消',
      inputValue: conv.title,
      inputValidator: (v: string) => {
        const trimmed = (v ?? '').trim();
        if (!trimmed) return '会话标题不能为空';
        if (trimmed.length > 128) return '会话标题不能超过 128 个字符';
        return true;
      }
    });
    const updated = await renameConversationApi(conv.id, value.trim());
    conv.title = updated.title;
    ElMessage.success('会话名称已更新');
  } catch (err) {
    if (err !== 'cancel' && err !== 'close') {
      ElMessage.error(extractErrorMessage(err, '重命名会话失败'));
    }
  }
}

function handleExportMarkdown(): void {
  if (!activeConversation.value || messages.value.length === 0) return;
  const md = exportConversationMarkdown(activeConversation.value, messages.value, canViewCodeForActive.value);
  downloadMarkdownFile(activeConversation.value.title || activeConversation.value.projectName, md);
  ElMessage.success('已导出 Markdown');
}

async function useQuickPrompt(prompt: string, event?: MouseEvent): Promise<void> {
  if (!prompt.trim() || !canCompose.value || streaming.value) return;
  draft.value = prompt;
  await handleSend(event);
}

async function handleRegenerate(assistantIndex: number, event?: MouseEvent): Promise<void> {
  if (!canCompose.value || streaming.value || activeConversation.value?.projectDeleted) return;
  let prevUser: MessageItem | null = null;
  for (let i = assistantIndex - 1; i >= 0; i--) {
    if (messages.value[i].role === 'user') {
      prevUser = messages.value[i];
      break;
    }
  }
  if (!prevUser || !prevUser.content?.trim()) return;
  if (prevUser.attachments && prevUser.attachments.length > 0) {
    draft.value = prevUser.content;
    ElMessage.info('原提问包含附件，已回填文本，请按需重新添加附件后发送');
    void nextTick(() => streamContainerRef.value?.closest('main')?.querySelector('textarea')?.focus());
    return;
  }
  draft.value = prevUser.content;
  await handleSend(event);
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
    void clearDraft([authStore.user?.id, conv.projectId, conv.id].join('/'));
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
    if (!streaming.value && canCompose.value && (draft.value.trim() || pendingFiles.value.length)) {
      void handleSend();
    }
  }
}

async function handleSend(event?: MouseEvent): Promise<void> {
  let sourceKey = draftKey.value;
  const sentText = draft.value;
  const files = [...pendingFiles.value];
  const question = draft.value.trim() || (files.length ? '请分析附件。' : '');
  if (!question || visionBlocked.value || streaming.value || !canCompose.value) {
    return;
  }

  if (question.length > questionLimit) {
    ElMessage.warning('提问正文最多支持 16000 个字符，请将长文本作为附件发送');
    return;
  }
  const related = [...relatedProjectIds.value];
  const thinking = deepThinking.value;
  const selectedEffort = effort.value || undefined;
  const convId = activeConversationId.value ?? await handleNewConversation();
  if (!convId || activeConversationId.value !== convId || runs.has(convId)) return;
  if (sourceKey !== draftKey.value) {
    clearIfSent(sourceKey, sentText, files);
    scopeEdits.delete(sourceKey);
    relatedProjectIds.value = related;
    sourceKey = draftKey.value;
    draft.value = sentText;
    pendingFiles.value = files;
  }

  if (event?.currentTarget instanceof HTMLElement) {
    sakugaFx.burstAt(event.currentTarget);
  }

  const nowIso = new Date().toISOString();
  messages.value.push({
    id: `temp-u-${Date.now()}`,
    conversationId: convId,
    role: 'user',
    content: question,
    attachments: files.map(file => ({ name: file.name, mediaType: file.type || 'text/plain' })),
    localFiles: files,
    toolTrace: null,
    citations: null,
    createdAt: nowIso
  });

  const assistantMsg: MessageItem = {
    id: `temp-a-${Date.now()}`,
    conversationId: convId,
    role: 'assistant',
    relatedProjectIds: related,
    content: '',
    toolTrace: [],
    citations: [],
    createdAt: nowIso
  };
  messages.value.push(assistantMsg);
  const target = messages.value[messages.value.length - 1];
  const currentConv = conversations.value.find((c) => c.id === convId);
  if (currentConv && currentConv.title === '新会话') {
    currentConv.title = question.slice(0, 30);
  }

  userScrolledUp.value = false;
  await deliverAnswer(convId, target, async (signal, callbacks) => {
    await streamAskApi(convId, question, signal, {
      ...callbacks, onAccepted: () => {
        if (currentConv) currentConv.relatedProjectIds = related;
        scopeEdits.delete(sourceKey);
        clearIfSent(sourceKey, sentText, files);
      }
    }, thinking, files, related, selectedEffort);
  });
}

async function continueAnswer(target: MessageItem) {
  const id = activeConversationId.value;
  if (!id || runs.has(id) || target.finishReason !== 'LENGTH') return;
  await deliverAnswer(id, target, (signal, callbacks) => continueAnswerApi(id, target, signal, callbacks, effort.value || undefined));
}

function applySnapshot(id: string, run: ChatRun, snapshot: RunSnapshot) {
  if (!snapshot.messageId) return;
  let target = run.messages.find(item => item.id === snapshot.messageId);
  if (!target) {
    const last = run.messages[run.messages.length - 1];
    if (last?.role === 'assistant' && last.id.startsWith('temp-a-')) {
      target = last;
      target.id = snapshot.messageId;
    } else {
      run.messages.push({ id: snapshot.messageId, conversationId: id, role: 'assistant', content: '',
        toolTrace: [], citations: [], createdAt: new Date().toISOString() });
      target = run.messages[run.messages.length - 1];
    }
  }
  target.content = snapshot.content;
  target.toolTrace = snapshot.toolTrace;
  run.round = snapshot.round;
  run.limit = snapshot.limit;
}

async function followRun(id: string, run: ChatRun) {
  let retryDelay = 1000;
  while (!run.controller.signal.aborted) {
    try {
      const state = await getRunApi(id, run.controller.signal);
      if (run.controller.signal.aborted) return;
      run.reconnecting = false;
      if (!state.active) {
        const persisted = await listMessagesApi(id);
        if (!run.controller.signal.aborted) run.messages.splice(0, run.messages.length, ...persisted);
        return;
      }
      applySnapshot(id, run, state);
      if (activeConversationId.value === id) void nextTick(() => scrollToBottom());
      retryDelay = 1000;
    } catch (err) {
      if (run.controller.signal.aborted) return;
      const status = (err as { response?: { status?: number } }).response?.status;
      if (status === 401 || status === 403 || status === 404) return;
      run.reconnecting = true;
      retryDelay = Math.min(8000, retryDelay * 2);
    }
    await new Promise(resolve => setTimeout(resolve, retryDelay));
  }
}

async function deliverAnswer(id: string, target: MessageItem,
    send: (signal: AbortSignal, callbacks: StreamAskCallbacks) => Promise<void>) {
  const run = registerRun(id, messages.value);
  const scroll = () => nextTick(() => { if (activeConversationId.value === id) scrollToBottom(); });
  const tool = (item: ToolTraceItem) => {
    const trace = target.toolTrace ??= [];
    const i = trace.findIndex(t => t.step === item.step);
    if (i < 0) trace.push(item); else trace.splice(i, 1, item);
    void scroll();
  };
  const original = target.content;
  let terminal = false;
  try {
    await send(run.controller.signal, {
      onTool: tool,
      onClearDraft: ({ thought }) => { if (thought) tool(thought); target.content = ''; },
      onDelta: text => { target.content += text; void scroll(); },
      onProgress: (round, limit) => { run.round = round; run.limit = limit; },
      onDone: ({ messageId, citations, finishReason, sourceRevision }) => {
        terminal = true;
        target.id = messageId;
        target.citations = citations;
        target.finishReason = finishReason;
        target.sourceRevision = sourceRevision;
      },
      onError: ({ message }) => { ElMessage.error(message); },
      onUnauthorized: () => { authStore.logout(); void router.push('/login'); }
    });
  } catch (err) {
    if (!(err instanceof TypeError) && (err as Error).name !== 'AbortError') {
      terminal = true;
      if (target.finishReason === 'LENGTH') target.content = original;
      else { target.finishReason = 'ERROR'; target.content ||= extractErrorMessage(err, '提问失败'); }
      ElMessage.error(extractErrorMessage(err, '提问失败'));
    }
  } finally {
    if (!terminal && !run.controller.signal.aborted) {
      run.reconnecting = true;
      await followRun(id, run);
    }
    runs.delete(id);
  }
}

async function handleStopStreaming(): Promise<void> {
  const id = activeConversationId.value;
  const run = id && runs.get(id);
  if (!id || !run) return;
  try {
    await cancelAskApi(id);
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
.run-status { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; color: var(--muted); font-size: 12px; }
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

.composer-toolbar { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; margin-bottom: 8px; }
.composer-toolbar :deep(.el-button) { margin: 0; }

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

.conv-rename-btn,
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

.conv-rename-btn:hover {
  opacity: 1;
  color: var(--sk-ink);
  background: var(--sk-chip);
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

.topbar-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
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

.quick-prompts-grid {
  margin-top: 16px;
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(240px, 1fr));
  gap: 10px;
}

.quick-prompt-card {
  text-align: left;
  padding: 12px 14px;
  border-radius: 10px;
  border: 1.5px solid var(--sk-ink);
  background: var(--panel-alt);
  color: var(--sk-ink);
  font: inherit;
  cursor: pointer;
  box-shadow: 2px 2px 0 var(--sk-soft);
  transition: transform 0.12s var(--sk-ease), background-color 0.12s ease;
}

.quick-prompt-card:hover:not(:disabled) {
  transform: translate(-1px, -1px);
  background: var(--sk-chip);
}

.quick-prompt-card:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.qp-card-title {
  font-size: 13px;
  font-weight: 800;
  margin-bottom: 4px;
}

.qp-card-body {
  font-size: 12px;
  color: var(--muted);
  line-height: 1.45;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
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

.answer-version { display: flex; justify-content: space-between; flex-wrap: wrap; gap: 8px; margin-top: 12px; align-items: center; color: var(--muted); font-size: 12px; overflow-wrap: anywhere; }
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

.assistant-actions {
  display: flex;
  align-items: center;
  gap: 6px;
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

.pending-attachments { display: flex; flex-wrap: wrap; gap: 6px; }
.vision-hint { font-size: 12px; color: var(--muted); margin: 4px 0 10px; }
.composer-inner.file-dragging { outline: 2px dashed var(--sk-pri); outline-offset: -2px; }
.drop-prompt { font-weight: 600; margin-bottom: 6px; }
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
