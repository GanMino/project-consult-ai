<template>
  <el-popover placement="top-start" trigger="click" :disabled="disabled" :width="260"
    popper-class="related-project-popover" :show-arrow="false" :offset="8"
    @show="opened = true" @hide="opened = false; query = ''" ref="popover">
    <template #reference>
      <el-button ref="trigger" size="small" class="scope-trigger" :class="{ selected: model.length }"
        :disabled="disabled" :aria-expanded="opened" :title="names.join('、') || '选择关联工程'">
        关联工程<span v-if="names.length" class="scope-name">{{ names[0] }}</span>
        <span v-if="names.length > 1">+1</span><i class="chevron" aria-hidden="true" />
      </el-button>
    </template>
    <div @keydown.esc.stop.prevent="close" role="group" aria-label="选择关联工程">
      <header><strong>关联工程</strong><span>已选 {{ model.length }} / 2</span></header>
      <el-input v-if="options.length > 6" v-model="query" size="small" clearable aria-label="搜索工程" placeholder="搜索工程" />
      <div class="scope-list">
        <label v-for="option in matches" :key="option.id" :class="{ checked: model.includes(option.id) }">
          <input v-model="model" type="checkbox" :value="option.id"
            :disabled="disabled || (model.length >= 2 && !model.includes(option.id))" />
          {{ option.name }}
        </label>
        <p v-if="!matches.length">没有匹配的工程</p>
      </div>
    </div>
  </el-popover>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue';
import type { ButtonInstance, PopoverInstance } from 'element-plus';

const props = defineProps<{ options: { id: string; name: string }[]; disabled: boolean }>();
const model = defineModel<string[]>({ required: true });
const trigger = ref<ButtonInstance>();
const popover = ref<PopoverInstance>();
const opened = ref(false);
const query = ref('');
const names = computed(() => model.value.map(id => props.options.find(p => p.id === id)?.name ?? id));
const matches = computed(() => props.options.filter(p => p.name.toLowerCase().includes(query.value.trim().toLowerCase())));
function close() {
  popover.value?.hide();
  trigger.value?.ref?.focus();
}
</script>

<style scoped>
.scope-trigger { max-width: 100%; }
.scope-trigger :deep(> span) { min-width: 0; gap: 5px; }
.scope-trigger.selected { background: var(--panel-alt); color: var(--sk-ink); }
.scope-name { padding-left: 6px; border-left: 1px solid var(--line); max-width: 12em; overflow: hidden; text-overflow: ellipsis; }
.chevron { width: 5px; height: 5px; border: solid currentColor; border-width: 0 1.5px 1.5px 0; transform: translateY(-1px) rotate(45deg); margin-inline: 2px; }
[aria-expanded="true"] .chevron { transform: translateY(1px) rotate(225deg); }
:global(.el-popover.related-project-popover) { max-width: calc(100vw - 24px); border: 1px solid var(--line); border-radius: 10px; padding: 8px; background: var(--panel); color: var(--sk-ink); }
header { display: flex; justify-content: space-between; align-items: center; padding: 4px 7px 8px; font-size: 13px; }
header span, p { color: var(--muted); font-size: 12px; }
.scope-list { max-height: min(240px, 40vh); overflow: auto; }
label { display: flex; align-items: center; gap: 8px; padding: 7px; border-radius: 6px; font-size: 13px; cursor: pointer; overflow-wrap: anywhere; }
label:hover, label:focus-within, .checked { background: var(--panel-alt); }
input { margin: 0; flex: none; accent-color: var(--sk-pri); }
label:has(input:disabled) { color: var(--muted); cursor: default; }
</style>
