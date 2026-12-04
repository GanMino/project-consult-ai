<template>
  <el-form-item label="子模块分支（可选）" :error="error">
    <div class="branch-editor">
      <p class="branch-hint">
        路径从工程根目录算起，嵌套模块填写完整路径。未指定分支的模块使用其父仓库记录的提交。
      </p>
      <div v-for="(row, index) in rows" :key="row.key" class="branch-row">
        <label>
          子模块路径
          <el-input v-model="row.path" placeholder="libs/common" :aria-label="`第 ${index + 1} 行子模块路径`" />
        </label>
        <label>
          远端分支
          <el-input v-model="row.branch" placeholder="release/2.x" :aria-label="`第 ${index + 1} 行远端分支`" />
        </label>
        <el-button text :aria-label="`移除第 ${index + 1} 行`" @click="rows = rows.filter(item => item.key !== row.key)">移除</el-button>
      </div>
      <el-button size="small" @click="rows = [...rows, submoduleBranchRow()]">添加子模块分支</el-button>
      <p v-if="editing" class="branch-hint">保存后，在工程列表点击「刷新」同步代码。</p>
    </div>
  </el-form-item>
</template>

<script setup lang="ts">
import { submoduleBranchRow, type SubmoduleBranchRow } from './projectForm';

defineProps<{ editing?: boolean; error?: string }>();
const rows = defineModel<SubmoduleBranchRow[]>({ required: true });
</script>

<style scoped>
.branch-editor {
  display: grid;
  width: 100%;
  gap: 8px;
  justify-items: start;
}

.branch-row {
  display: grid;
  width: 100%;
  grid-template-columns: minmax(0, 1.25fr) minmax(0, 1fr) auto;
  gap: 8px;
  align-items: end;
}

.branch-row label {
  min-width: 0;
  font-size: 12px;
  line-height: 1.6;
}

.branch-hint {
  margin: 0;
  color: var(--muted);
  font-size: 12px;
  line-height: 1.5;
}

@media (max-width: 480px) {
  .branch-row {
    grid-template-columns: minmax(0, 1fr) auto;
  }

  .branch-row label:first-child {
    grid-column: 1 / -1;
  }
}
</style>
