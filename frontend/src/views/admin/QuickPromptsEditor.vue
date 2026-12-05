<template>
  <el-form-item :error="error">
    <template #label>
      <div class="qp-label-row">
        <span>快捷提问模板（可选，最多 8 条，显示在新会话空白页）</span>
        <el-button
          v-if="showAiAction"
          size="small"
          type="primary"
          link
          @click="$emit('ai-generate')"
        >
          ✦ AI 生成
        </el-button>
      </div>
    </template>
    <div class="qp-list">
      <div v-for="row in rows" :key="row.key" class="qp-card">
        <div class="qp-head">
          <el-input
            v-model="row.title"
            maxlength="40"
            placeholder="短标题，如：PC 脚本转 APP 脚本"
          />
          <el-button size="small" type="danger" plain @click="removeRow(row.key)">删除</el-button>
        </div>
        <el-input
          v-model="row.prompt"
          type="textarea"
          :rows="2"
          maxlength="2000"
          placeholder="点击卡片后自动发送的完整问题内容"
        />
      </div>
      <div class="qp-footer">
        <el-button
          size="small"
          :disabled="rows.length >= MAX_QUICK_PROMPTS"
          @click="addRow"
        >
          + 添加快捷提问
        </el-button>
        <span class="qp-count">{{ rows.length }} / {{ MAX_QUICK_PROMPTS }}</span>
      </div>
    </div>
  </el-form-item>
</template>

<script setup lang="ts">
import {
  MAX_QUICK_PROMPTS,
  quickPromptRow,
  type QuickPromptRow
} from './projectForm';

const rows = defineModel<QuickPromptRow[]>({ required: true });

defineProps<{
  error?: string;
  showAiAction?: boolean;
}>();

defineEmits<{
  (e: 'ai-generate'): void;
}>();

function addRow(): void {
  if (rows.value.length >= MAX_QUICK_PROMPTS) return;
  rows.value = [...rows.value, quickPromptRow()];
}

function removeRow(key: symbol): void {
  rows.value = rows.value.filter(r => r.key !== key);
}
</script>

<style scoped>
.qp-label-row {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.qp-list {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.qp-card {
  padding: 10px;
  border: 1.5px solid var(--line);
  border-radius: 10px;
  background: var(--panel-alt);
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.qp-head {
  display: flex;
  align-items: center;
  gap: 8px;
}

.qp-footer {
  display: flex;
  align-items: center;
  gap: 10px;
}

.qp-count {
  font-size: 12px;
  color: var(--muted);
}
</style>
