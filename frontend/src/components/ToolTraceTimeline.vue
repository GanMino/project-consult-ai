<template>
  <div v-if="hasContent" class="trace-box">
    <button
      type="button"
      class="trace-header"
      :aria-expanded="expanded"
      @click="manualToggle"
    >
      <span v-if="streaming || thinking" class="trace-dot" aria-hidden="true" />
      <span :class="['trace-pill', streaming || thinking ? 'is-running' : hasError ? 'is-warn' : 'is-done']">
        {{ streaming || thinking ? '思考中' : '思考过程' }}
      </span>
      <span class="trace-summary">{{ summaryText }}</span>
      <span class="trace-toggle-label">{{ expanded ? '收起 ▾' : '查看 ▸' }}</span>
    </button>

    <div v-show="expanded" class="trace-list">
      <div v-for="item in items" :key="`tool-${item.step}`" class="trace-row">
        <template v-if="item.tool === 'thought'">
          <span class="trace-step tabular-nums">#{{ item.step }}</span>
          <span class="sk-badge is-muted">阶段思考</span>
          <span class="trace-thought-text">{{ item.resultSummary || item.argsSummary }}</span>
        </template>
        <template v-else>
          <span class="trace-step tabular-nums">#{{ item.step }}</span>
          <span :class="['sk-badge', badgeClass(item.status)]">{{ item.tool }}</span>
          <code class="trace-args">{{ item.argsSummary }}</code>
          <span v-if="item.resultSummary" class="trace-res">{{ item.resultSummary }}</span>
        </template>
      </div>

      <div
        v-for="(thought, idx) in thoughts"
        :key="`think-${idx}`"
        class="trace-thought-block"
      >
        <div class="trace-thought-label">推理过程</div>
        <pre class="trace-thought-body">{{ thought }}</pre>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue';
import type { ToolTraceItem } from '@/api/consult';

const props = defineProps<{
  items: ToolTraceItem[];
  thoughts?: string[];
  thinking?: boolean;
  streaming?: boolean;
}>();

// Always collapsed by default so users focus directly on the final answer.
const expanded = ref(false);

const thoughts = computed(() => props.thoughts ?? []);
const totalSteps = computed(() => props.items.length + thoughts.value.length);
const hasContent = computed(
  () => totalSteps.value > 0 || Boolean(props.thinking) || Boolean(props.streaming)
);
const hasError = computed(() => props.items.some((item) => item.status === 'error'));

const summaryText = computed(() => {
  if (props.streaming || props.thinking) {
    if (props.items.length > 0) {
      return `已执行 ${props.items.length} 步检索分析`;
    }
    return '正在分析问题并组织结论...';
  }
  if (props.items.length > 0 && thoughts.value.length > 0) {
    return `共 ${props.items.length} 步分析 · 含推理记录`;
  }
  if (props.items.length > 0) {
    return `共 ${props.items.length} 步检索分析`;
  }
  return '已折叠推理记录';
});

function manualToggle(): void {
  expanded.value = !expanded.value;
}

function badgeClass(status: ToolTraceItem['status']): string {
  switch (status) {
    case 'running':
      return 'is-running';
    case 'done':
      return 'is-ok';
    case 'error':
      return 'is-danger';
  }
}
</script>

<style scoped>
.trace-box {
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--panel-alt);
  margin-bottom: 12px;
  overflow: hidden;
}

.trace-header {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 12px;
  background: transparent;
  border: 0;
  color: var(--muted);
  font: inherit;
  font-size: 12.5px;
  text-align: left;
  cursor: pointer;
  transition: background-color 0.14s ease;
}

.trace-header:hover {
  background: var(--sk-chip);
}

.trace-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--sk-pri);
  flex-shrink: 0;
  animation: pulseDot 1.2s ease-in-out infinite;
}

@keyframes pulseDot {
  0%,
  100% {
    opacity: 0.35;
    transform: scale(0.9);
  }
  50% {
    opacity: 1;
    transform: scale(1.15);
  }
}

.trace-pill {
  font-size: 11px;
  font-weight: 800;
  padding: 1px 7px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--panel);
  color: var(--muted);
  flex-shrink: 0;
}

.trace-pill.is-running {
  color: var(--sk-pri);
  border-color: var(--sk-pri);
}

.trace-pill.is-warn {
  color: var(--warn-ink);
  border-color: var(--warn-ink);
}

.trace-summary {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--muted);
  font-weight: 600;
}

.trace-toggle-label {
  color: var(--muted);
  font-size: 11.5px;
  font-weight: 700;
  flex-shrink: 0;
}

.trace-list {
  border-top: 1px solid var(--line);
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  background: var(--panel);
}

.trace-row {
  display: flex;
  align-items: baseline;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 12px;
}

.trace-step {
  color: var(--muted);
  font-size: 11px;
}

.trace-args {
  font-family: var(--font-mono);
  color: var(--sk-ink);
  word-break: break-all;
}

.trace-res {
  color: var(--muted);
  font-size: 11.5px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 100%;
}

.trace-thought-text {
  color: var(--muted);
  font-size: 12px;
  line-height: 1.5;
  white-space: pre-wrap;
  word-break: break-word;
}

.trace-thought-block {
  padding: 8px 10px;
  border-radius: 8px;
  background: var(--panel-alt);
  border: 1px solid var(--line);
}

.trace-thought-label {
  font-size: 11px;
  font-weight: 700;
  color: var(--muted);
  margin-bottom: 4px;
}

.trace-thought-body {
  margin: 0;
  font-family: inherit;
  font-size: 12px;
  line-height: 1.55;
  color: var(--muted);
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
