<template>
  <el-dialog
    :model-value="modelValue"
    title="✦ AI 生成与润色工程提示词"
    width="680px"
    destroy-on-close
    @update:model-value="$emit('update:modelValue', $event)"
  >
    <div class="ai-gen-body">
      <div class="context-banner">
        <span :class="['sk-badge', hasOverview ? 'is-ok' : 'is-warn']">
          {{ hasOverview ? '已关联工程概览' : '基于工程名称与描述' }}
        </span>
        <span class="context-text">
          工程：<strong>{{ projectName.trim() || '未命名' }}</strong>
          <template v-if="hasOverview">（将结合技术栈、目录结构与 README 自动推导，不编造未核实表名/接口）</template>
          <template v-else>（尚未扫描代码概览，将先生成通用框架草稿，细节处以 [待补充] 标注）</template>
        </span>
      </div>

      <el-form label-position="top" class="gen-form">
        <el-form-item label="1. 选择需要生成的内容">
          <el-checkbox-group v-model="selectedTargets">
            <el-checkbox value="SYSTEM_PROMPT">工程全局 Prompt</el-checkbox>
            <el-checkbox value="KNOWLEDGE_NOTES">工程补充知识初稿</el-checkbox>
            <el-checkbox value="QUICK_PROMPTS">快捷提问模板</el-checkbox>
          </el-checkbox-group>
        </el-form-item>

        <el-form-item label="2. 选择风格与场景预设">
          <el-radio-group v-model="preset">
            <el-radio-button value="BALANCED">通用兼顾</el-radio-button>
            <el-radio-button value="BUSINESS">面向业务人员</el-radio-button>
            <el-radio-button value="DEVELOPER">面向研发排障</el-radio-button>
            <el-radio-button value="MIGRATION">跨端 / 重构对照</el-radio-button>
          </el-radio-group>
        </el-form-item>

        <el-form-item label="3. 补充要求（可选）">
          <el-input
            v-model="instruction"
            type="textarea"
            :rows="2"
            maxlength="2000"
            show-word-limit
            placeholder="例如：先给结论再分点说明；重点覆盖审批流规则或 PC 转 APP 脚本差异"
          />
          <div v-if="hasExistingSelected" class="refine-row">
            <el-checkbox v-model="refineExisting">
              基于表单中已有内容优化润色（保留准确业务事实，补全结构与表达）
            </el-checkbox>
          </div>
        </el-form-item>
      </el-form>

      <div class="generate-action-bar">
        <el-button
          type="primary"
          :loading="generating"
          :disabled="selectedTargets.length === 0"
          @click="handleGenerate"
        >
          {{ draft ? '✦ 重新生成' : '✦ 开始生成草稿' }}
        </el-button>
        <span v-if="metaSummary" class="meta-hint tabular-nums">{{ metaSummary }}</span>
      </div>

      <p v-if="errorMsg" class="form-error" role="alert">{{ errorMsg }}</p>

      <div v-if="draft" class="preview-section">
        <div class="preview-header">
          <span class="preview-title">生成预览（可直接微调，点击下方「应用到表单」后生效）</span>
        </div>

        <el-form label-position="top">
          <el-form-item
            v-if="selectedTargets.includes('SYSTEM_PROMPT') && draft.systemPrompt !== null"
            label="工程全局 Prompt 草稿"
          >
            <el-input
              v-model="editableSystemPrompt"
              type="textarea"
              :rows="5"
              maxlength="8000"
              show-word-limit
            />
          </el-form-item>

          <el-form-item
            v-if="selectedTargets.includes('KNOWLEDGE_NOTES') && draft.knowledgeNotes !== null"
            label="工程补充知识初稿"
          >
            <el-input
              v-model="editableKnowledgeNotes"
              type="textarea"
              :rows="6"
              maxlength="16000"
              show-word-limit
            />
          </el-form-item>

          <el-form-item
            v-if="selectedTargets.includes('QUICK_PROMPTS') && editableQuickPrompts.length > 0"
            label="快捷提问模板草稿"
          >
            <div v-if="currentQuickPrompts.length > 0" class="qp-mode-row">
              <span class="mode-label">应用方式：</span>
              <el-radio-group v-model="quickPromptMode" size="small">
                <el-radio-button value="replace">替换现有模板</el-radio-button>
                <el-radio-button value="append">追加到末尾（最多 8 条）</el-radio-button>
              </el-radio-group>
            </div>
            <div class="preview-qp-list">
              <div v-for="(item, idx) in editableQuickPrompts" :key="idx" class="preview-qp-card">
                <div class="preview-qp-head">
                  <el-input v-model="item.title" maxlength="40" placeholder="短标题" />
                  <el-button size="small" type="danger" plain @click="removePreviewQuickPrompt(idx)">
                    移除
                  </el-button>
                </div>
                <el-input v-model="item.prompt" type="textarea" :rows="2" maxlength="2000" />
              </div>
            </div>
          </el-form-item>
        </el-form>
      </div>
    </div>

    <template #footer>
      <el-button @click="$emit('update:modelValue', false)">取消</el-button>
      <el-button
        type="primary"
        :disabled="!canApply || generating"
        @click="handleApply"
      >
        应用到表单
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { extractErrorMessage } from '@/api/http';
import {
  generateProjectPromptsApi,
  type GenerateProjectPromptsResult,
  type PromptGenPreset,
  type PromptGenTarget,
  type QuickPromptItem
} from '@/api/projects';

export interface ApplyGeneratedPromptsEvent {
  systemPrompt?: string;
  knowledgeNotes?: string;
  quickPrompts?: QuickPromptItem[];
  quickPromptMode: 'replace' | 'append';
}

const props = defineProps<{
  modelValue: boolean;
  projectId: string | null;
  projectName: string;
  projectDescription: string;
  hasOverview: boolean;
  llmConfigId: string | null;
  initialTargets: PromptGenTarget[];
  currentSystemPrompt: string;
  currentKnowledgeNotes: string;
  currentQuickPrompts: QuickPromptItem[];
}>();

const emit = defineEmits<{
  (e: 'update:modelValue', val: boolean): void;
  (e: 'apply', payload: ApplyGeneratedPromptsEvent): void;
}>();

const selectedTargets = ref<PromptGenTarget[]>(['SYSTEM_PROMPT', 'KNOWLEDGE_NOTES', 'QUICK_PROMPTS']);
const preset = ref<PromptGenPreset>('BALANCED');
const instruction = ref('');
const refineExisting = ref(true);
const quickPromptMode = ref<'replace' | 'append'>('replace');

const generating = ref(false);
const errorMsg = ref('');
const draft = ref<GenerateProjectPromptsResult | null>(null);
const editableSystemPrompt = ref('');
const editableKnowledgeNotes = ref('');
const editableQuickPrompts = ref<QuickPromptItem[]>([]);

const hasExistingSelected = computed(() => {
  if (selectedTargets.value.includes('SYSTEM_PROMPT') && props.currentSystemPrompt.trim()) return true;
  if (selectedTargets.value.includes('KNOWLEDGE_NOTES') && props.currentKnowledgeNotes.trim()) return true;
  if (selectedTargets.value.includes('QUICK_PROMPTS') && props.currentQuickPrompts.length > 0) return true;
  return false;
});

const metaSummary = computed(() => {
  if (!draft.value) return '';
  const sec = (draft.value.latencyMs / 1000).toFixed(1);
  return `已使用 ${draft.value.modelName} 生成（耗时 ${sec}s）`;
});

const canApply = computed(() => {
  if (!draft.value) return false;
  if (selectedTargets.value.includes('SYSTEM_PROMPT') && editableSystemPrompt.value.trim()) return true;
  if (selectedTargets.value.includes('KNOWLEDGE_NOTES') && editableKnowledgeNotes.value.trim()) return true;
  if (selectedTargets.value.includes('QUICK_PROMPTS') && editableQuickPrompts.value.some(q => q.title.trim() && q.prompt.trim())) {
    return true;
  }
  return false;
});

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      selectedTargets.value = props.initialTargets.length
        ? [...props.initialTargets]
        : ['SYSTEM_PROMPT', 'KNOWLEDGE_NOTES', 'QUICK_PROMPTS'];
      errorMsg.value = '';
      draft.value = null;
      editableSystemPrompt.value = '';
      editableKnowledgeNotes.value = '';
      editableQuickPrompts.value = [];
      refineExisting.value = true;
      quickPromptMode.value = props.currentQuickPrompts.length > 0 ? 'append' : 'replace';
    }
  }
);

async function handleGenerate(): Promise<void> {
  errorMsg.value = '';
  if (!props.projectId && !props.projectName.trim()) {
    errorMsg.value = '请先在左侧表单填写「工程名称」后再生成提示词';
    return;
  }
  generating.value = true;
  try {
    const res = await generateProjectPromptsApi(props.projectId, {
      llmConfigId: props.llmConfigId || null,
      targets: selectedTargets.value,
      preset: preset.value,
      instruction: instruction.value.trim() || null,
      refineExisting: hasExistingSelected.value && refineExisting.value,
      currentSystemPrompt: props.currentSystemPrompt.trim() || null,
      currentKnowledgeNotes: props.currentKnowledgeNotes.trim() || null,
      currentQuickPrompts: props.currentQuickPrompts,
      draftName: props.projectName.trim() || null,
      draftDescription: props.projectDescription.trim() || null
    });
    draft.value = res;
    editableSystemPrompt.value = res.systemPrompt ?? '';
    editableKnowledgeNotes.value = res.knowledgeNotes ?? '';
    editableQuickPrompts.value = (res.quickPrompts ?? []).map(item => ({
      title: item.title,
      prompt: item.prompt
    }));
  } catch (err) {
    errorMsg.value = extractErrorMessage(err, 'AI 生成提示词失败');
  } finally {
    generating.value = false;
  }
}

function removePreviewQuickPrompt(index: number): void {
  editableQuickPrompts.value.splice(index, 1);
}

function handleApply(): void {
  const payload: ApplyGeneratedPromptsEvent = {
    quickPromptMode: quickPromptMode.value
  };
  if (selectedTargets.value.includes('SYSTEM_PROMPT') && editableSystemPrompt.value.trim()) {
    payload.systemPrompt = editableSystemPrompt.value.trim();
  }
  if (selectedTargets.value.includes('KNOWLEDGE_NOTES') && editableKnowledgeNotes.value.trim()) {
    payload.knowledgeNotes = editableKnowledgeNotes.value.trim();
  }
  if (selectedTargets.value.includes('QUICK_PROMPTS') && editableQuickPrompts.value.length > 0) {
    payload.quickPrompts = editableQuickPrompts.value
      .map(item => ({ title: item.title.trim(), prompt: item.prompt.trim() }))
      .filter(item => item.title && item.prompt);
  }
  emit('apply', payload);
  emit('update:modelValue', false);
}
</script>

<style scoped>
.ai-gen-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.context-banner {
  padding: 10px 12px;
  border: 1.5px solid var(--line);
  border-radius: 10px;
  background: var(--panel-alt);
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.context-text {
  font-size: 12.5px;
  color: var(--muted);
  line-height: 1.45;
}

.gen-form :deep(.el-form-item) {
  margin-bottom: 12px;
}

.refine-row {
  margin-top: 6px;
}

.generate-action-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.meta-hint {
  font-size: 12px;
  color: var(--muted);
}

.form-error {
  margin: 0;
  color: var(--err-ink);
  font-size: 13px;
  font-weight: 700;
}

.preview-section {
  border-top: 2px dashed var(--line);
  padding-top: 12px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.preview-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.preview-title {
  font-size: 13px;
  font-weight: 800;
}

.qp-mode-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}

.mode-label {
  font-size: 12px;
  color: var(--muted);
}

.preview-qp-list {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.preview-qp-card {
  padding: 10px;
  border: 1.5px solid var(--line);
  border-radius: 10px;
  background: var(--panel-alt);
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.preview-qp-head {
  display: flex;
  align-items: center;
  gap: 8px;
}
</style>
