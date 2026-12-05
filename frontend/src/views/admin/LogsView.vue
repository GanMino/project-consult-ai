<template>
  <section class="logs-page">
    <header class="page-header">
      <div>
        <h1 class="sk-title page-title">调用日志</h1>
        <p class="page-sub">
          全量记录问答（ASK）与连通性测试（TEST）模型调用明细，错误信息已自动脱敏，不泄露任何密钥
        </p>
      </div>
    </header>

    <div class="sk-panel-sm filter-card">
      <div class="filter-stack">
        <div class="filter-fields">
          <el-select v-model="filter.userId" clearable placeholder="全部用户">
            <el-option
              v-for="u in users"
              :key="u.id"
              :label="u.username"
              :value="u.id"
            />
          </el-select>

          <el-select v-model="filter.projectId" clearable placeholder="全部工程">
            <el-option
              v-for="p in projects"
              :key="p.id"
              :label="p.name"
              :value="p.id"
            />
          </el-select>

          <el-select v-model="filter.configId" clearable placeholder="全部模型配置">
            <el-option
              v-for="c in configs"
              :key="c.id"
              :label="`${c.name} (${c.modelName})`"
              :value="c.id"
            />
          </el-select>

          <el-input v-model="filter.modelName" clearable placeholder="按模型名关键字筛选" @keyup.enter="handleSearch" />

          <el-select v-model="filter.callType" clearable placeholder="全部类型">
            <el-option label="问答 (ASK)" value="ASK" />
            <el-option label="连通测试 (TEST)" value="TEST" />
            <el-option label="提示词生成 (PROMPT_GEN)" value="PROMPT_GEN" />
          </el-select>

          <el-select v-model="filter.status" clearable placeholder="全部状态">
            <el-option label="成功 (SUCCESS)" value="SUCCESS" />
            <el-option label="达到输出上限 (TRUNCATED)" value="TRUNCATED" />
            <el-option label="失败 (FAILED)" value="FAILED" />
          </el-select>
        </div>

        <div class="filter-bottom">
          <div class="filter-date-wrap">
            <el-date-picker
              v-model="filter.timeRange"
              type="datetimerange"
              range-separator="至"
              start-placeholder="开始时间"
              end-placeholder="结束时间"
            />
          </div>

          <div class="filter-actions">
            <el-button type="primary" @click="handleSearch">查询</el-button>
            <el-button @click="handleReset">重置</el-button>
          </div>
        </div>
      </div>
    </div>

    <div class="stats-grid" aria-label="调用日志汇总指标">
      <div class="sk-panel-sm stat-card">
        <div class="stat-label">总调用次数</div>
        <div class="stat-value tabular-nums">{{ formatCount(stats.totalCalls) }}</div>
        <div class="stat-sub tabular-nums">
          成功 {{ formatCount(stats.successCalls) }} · 截断 {{ formatCount(stats.truncatedCalls) }} · 失败 {{ formatCount(stats.failedCalls) }}
        </div>
      </div>
      <div class="sk-panel-sm stat-card">
        <div class="stat-label">调用成功率</div>
        <div class="stat-value tabular-nums">{{ stats.successRate.toFixed(1) }}%</div>
        <div class="stat-sub">按当前筛选条件实时统计</div>
      </div>
      <div class="sk-panel-sm stat-card">
        <div class="stat-label">累计 Token 消耗</div>
        <div class="stat-value tabular-nums">{{ formatCount(stats.totalPromptTokens + stats.totalCompletionTokens) }}</div>
        <div class="stat-sub tabular-nums">
          输入 {{ formatCount(stats.totalPromptTokens) }} / 输出 {{ formatCount(stats.totalCompletionTokens) }}
        </div>
      </div>
      <div class="sk-panel-sm stat-card">
        <div class="stat-label">平均响应耗时</div>
        <div class="stat-value tabular-nums">{{ formatLatency(stats.avgLatencyMs) }}</div>
        <div class="stat-sub">单次模型调用端到端均值</div>
      </div>
    </div>

    <div class="sk-table-wrap">
      <el-table v-loading="loading" :data="logs" style="width: 100%">
        <template #empty>
          <div class="empty-state">
            <p>暂无符合筛选条件的调用日志</p>
          </div>
        </template>

        <el-table-column label="时间" width="175">
          <template #default="{ row }">
            <span class="tabular-nums">{{ formatTime(row.createdAt) }}</span>
          </template>
        </el-table-column>

        <el-table-column label="类型" width="95">
          <template #default="{ row }">
            <span :class="['sk-badge', row.callType === 'ASK' ? 'is-running' : row.callType === 'PROMPT_GEN' ? 'is-warn' : 'is-muted']">
              {{ row.callType === 'ASK' ? '问答' : row.callType === 'PROMPT_GEN' ? '提示词' : '测试' }}
            </span>
          </template>
        </el-table-column>

        <el-table-column label="用户" width="120">
          <template #default="{ row }">
            <span>{{ row.username ?? '-' }}</span>
          </template>
        </el-table-column>

        <el-table-column label="工程" min-width="140">
          <template #default="{ row }">
            <span>{{ row.projectName ?? (row.callType === 'TEST' ? '-' : row.projectId ?? '-') }}</span>
          </template>
        </el-table-column>

        <el-table-column label="模型 / 协议" min-width="190">
          <template #default="{ row }">
            <div class="model-cell">
              <code class="mono-text">{{ row.modelName }}</code>
              <span class="sk-badge is-muted">{{ row.protocol }}</span>
            </div>
            <div v-if="row.configName" class="sub-muted">{{ row.configName }}</div>
          </template>
        </el-table-column>

        <el-table-column label="Tokens (输入 / 输出)" width="155">
          <template #default="{ row }">
            <span class="tabular-nums">{{ formatTokenPair(row.promptTokens, row.completionTokens) }}</span>
          </template>
        </el-table-column>

        <el-table-column label="耗时" width="100">
          <template #default="{ row }">
            <span class="tabular-nums">{{ formatLatency(row.latencyMs) }}</span>
          </template>
        </el-table-column>

        <el-table-column label="状态" width="95">
          <template #default="{ row }">
            <span :class="['sk-badge', row.status === 'SUCCESS' ? 'is-ok' : 'is-danger']">
              {{ row.status === 'TRUNCATED' ? '达到输出上限' : row.status === 'SUCCESS' ? '成功' : '失败' }}
            </span>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="90" fixed="right">
          <template #default="{ row }">
            <el-button size="small" @click="openDetail(row.id)">详情</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <div class="pagination-bar">
      <el-pagination
        v-model:current-page="currentPage"
        v-model:page-size="pageSize"
        :page-sizes="[20, 50, 100]"
        :total="total"
        layout="total, sizes, prev, pager, next"
        @current-change="loadLogs"
        @size-change="handleSizeChange"
      />
    </div>

    <el-drawer
      v-model="detailVisible"
      title="调用日志详情"
      size="520px"
      :close-on-press-escape="true"
    >
      <div v-loading="detailLoading" class="detail-body">
        <template v-if="detailItem">
          <div class="detail-grid">
            <div class="detail-row">
              <span class="detail-label">日志 ID</span>
              <code class="mono-text">{{ detailItem.id }}</code>
            </div>
            <div class="detail-row">
              <span class="detail-label">调用时间</span>
              <span class="tabular-nums">{{ formatTime(detailItem.createdAt) }}</span>
            </div>
            <div class="detail-row">
              <span class="detail-label">调用类型</span>
              <span :class="['sk-badge', detailItem.callType === 'ASK' ? 'is-running' : 'is-muted']">
                {{ detailItem.callType }}
              </span>
            </div>
            <div class="detail-row">
              <span class="detail-label">状态 / 耗时</span>
              <span class="tabular-nums">
                <span :class="['sk-badge', detailItem.status === 'SUCCESS' ? 'is-ok' : 'is-danger']" style="margin-right: 8px">
                  {{ detailItem.status }}
                </span>
                {{ formatLatency(detailItem.latencyMs) }}
              </span>
            </div>
            <div class="detail-row">
              <span class="detail-label">用户</span>
              <span>{{ detailItem.username ?? detailItem.userId ?? '-' }}</span>
            </div>
            <div class="detail-row">
              <span class="detail-label">工程</span>
              <span>{{ detailItem.projectName ?? detailItem.projectId ?? '-' }}</span>
            </div>
            <div class="detail-row">
              <span class="detail-label">会话 ID</span>
              <code class="mono-text">{{ detailItem.conversationId ?? '-' }}</code>
            </div>
            <div class="detail-row">
              <span class="detail-label">模型配置</span>
              <span>{{ detailItem.configName ? `${detailItem.configName} (${detailItem.modelName})` : detailItem.modelName }}</span>
            </div>
            <div class="detail-row">
              <span class="detail-label">协议</span>
              <span class="sk-badge is-muted">{{ detailItem.protocol }}</span>
            </div>
            <div class="detail-row">
              <span class="detail-label">Tokens (In / Out)</span>
              <span class="tabular-nums">{{ formatTokenPair(detailItem.promptTokens, detailItem.completionTokens) }}</span>
            </div>
          </div>

          <div v-if="detailItem.error" class="error-box">
            <div class="error-title">错误摘要（已脱敏）</div>
            <pre class="error-pre">{{ detailItem.error }}</pre>
          </div>
        </template>
      </div>
    </el-drawer>
  </section>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue';
import { ElMessage } from 'element-plus';
import type { UserProfile } from '@/api/auth';
import { getCallLogDetailApi, getCallLogStatsApi, listCallLogsApi, type CallLogItem, type CallLogStats } from '@/api/callLogs';
import { extractErrorMessage } from '@/api/http';
import { listLlmConfigsApi, type LlmConfigItem } from '@/api/llmConfigs';
import { listAdminProjectsApi, type AdminProjectItem } from '@/api/projects';
import { listUsersApi } from '@/api/users';
import {
  buildCallLogQueryParams,
  createEmptyLogFilter,
  formatLatency,
  formatTokenPair,
  type LogFilterFormState
} from './logFilter';

const filter = reactive<LogFilterFormState>(createEmptyLogFilter());
const logs = ref<CallLogItem[]>([]);
const total = ref(0);
const currentPage = ref(1);
const pageSize = ref(20);
const loading = ref(false);
const stats = ref<CallLogStats>({
  totalCalls: 0,
  successCalls: 0,
  truncatedCalls: 0,
  failedCalls: 0,
  successRate: 0,
  totalPromptTokens: 0,
  totalCompletionTokens: 0,
  avgLatencyMs: 0
});

const users = ref<UserProfile[]>([]);
const projects = ref<AdminProjectItem[]>([]);
const configs = ref<LlmConfigItem[]>([]);

const detailVisible = ref(false);
const detailLoading = ref(false);
const detailItem = ref<CallLogItem | null>(null);

function formatTime(iso: string): string {
  return iso ? new Date(iso).toLocaleString('zh-CN', { hour12: false }) : '-';
}

function formatCount(value: number): string {
  return Number.isFinite(value) ? value.toLocaleString('zh-CN') : '0';
}

async function loadLogs(withStats = false): Promise<void> {
  loading.value = true;
  try {
    const query = buildCallLogQueryParams(filter, currentPage.value - 1, pageSize.value);
    if (withStats) {
      const { page: _p, size: _s, ...statsQuery } = query;
      const [res, statsRes] = await Promise.all([
        listCallLogsApi(query),
        getCallLogStatsApi(statsQuery).catch(() => null)
      ]);
      logs.value = res.items;
      total.value = res.total;
      if (statsRes) {
        stats.value = statsRes;
      }
    } else {
      const res = await listCallLogsApi(query);
      logs.value = res.items;
      total.value = res.total;
    }
  } catch (err) {
    ElMessage.error(extractErrorMessage(err, '加载调用日志失败'));
  } finally {
    loading.value = false;
  }
}

function handleSearch(): void {
  currentPage.value = 1;
  void loadLogs(true);
}

function handleReset(): void {
  Object.assign(filter, createEmptyLogFilter());
  currentPage.value = 1;
  void loadLogs(true);
}

function handleSizeChange(): void {
  currentPage.value = 1;
  void loadLogs(false);
}

async function openDetail(id: string): Promise<void> {
  detailVisible.value = true;
  detailLoading.value = true;
  detailItem.value = null;
  try {
    detailItem.value = await getCallLogDetailApi(id);
  } catch (err) {
    ElMessage.error(extractErrorMessage(err, '加载日志详情失败'));
  } finally {
    detailLoading.value = false;
  }
}

onMounted(() => {
  void Promise.all([
    loadLogs(true),
    listUsersApi().then((res) => { users.value = res; }).catch(() => {}),
    listAdminProjectsApi().then((res) => { projects.value = res; }).catch(() => {}),
    listLlmConfigsApi().then((res) => { configs.value = res; }).catch(() => {})
  ]);
});
</script>

<style scoped>
.logs-page {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
  max-width: 100%;
}

.page-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

.page-title {
  margin: 0;
  font-size: 20px;
}

.page-sub {
  margin: 4px 0 0;
  color: var(--muted);
  font-size: 13px;
}

.filter-card {
  padding: 14px;
  min-width: 0;
  max-width: 100%;
  overflow: hidden;
}

.filter-stack {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
}

.filter-fields {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 10px;
  align-items: center;
}

.filter-fields > * {
  min-width: 0;
  width: 100%;
}

.filter-bottom {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}

.filter-date-wrap {
  flex: 1 1 320px;
  max-width: 440px;
  min-width: 0;
}

.filter-date-wrap :deep(.el-date-editor) {
  width: 100% !important;
  max-width: 100%;
  box-sizing: border-box;
}

.filter-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
  margin-left: auto;
}

.stats-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}

@media (max-width: 1200px) {
  .filter-fields {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}

@media (max-width: 960px) {
  .stats-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 780px) {
  .filter-fields {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 540px) {
  .filter-fields,
  .stats-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}

.stat-card {
  padding: 12px 14px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.stat-label {
  font-size: 12px;
  font-weight: 700;
  color: var(--muted);
}

.stat-value {
  font-size: 22px;
  font-weight: 800;
  line-height: 1.2;
}

.stat-sub {
  font-size: 12px;
  color: var(--muted);
}

.model-cell {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.mono-text {
  font-family: var(--font-mono);
  font-size: 12.5px;
  word-break: break-all;
}

.sub-muted {
  font-size: 11.5px;
  color: var(--muted);
  margin-top: 2px;
}

.empty-state {
  padding: 28px 0;
  color: var(--muted);
}

.pagination-bar {
  display: flex;
  justify-content: flex-end;
}

.detail-body {
  min-height: 180px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.detail-grid {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.detail-row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  padding-bottom: 8px;
  border-bottom: 1px solid var(--line);
  font-size: 13px;
}

.detail-label {
  color: var(--muted);
  font-weight: 700;
  flex-shrink: 0;
}

.error-box {
  border: 1.5px solid var(--err-ink);
  border-radius: 10px;
  background: var(--sk-tone-danger-bg);
  padding: 12px;
}

.error-title {
  color: var(--sk-tone-danger-ink);
  font-weight: 800;
  font-size: 12.5px;
  margin-bottom: 6px;
}

.error-pre {
  margin: 0;
  font-family: var(--font-mono);
  font-size: 12px;
  white-space: pre-wrap;
  word-break: break-word;
  color: var(--sk-tone-danger-ink);
}
</style>
