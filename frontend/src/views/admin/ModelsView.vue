<template>
  <section class="models-page">
    <header class="page-header">
      <div>
        <h1 class="sk-title page-title">模型配置</h1>
        <p class="page-sub">
          管理 OpenAI 兼容 / Anthropic / Gemini 模型接入（API Key 采用 AES-256-GCM 加密存储，列表仅展示脱敏掩码）
        </p>
      </div>
      <el-button type="primary" @click="openCreate">+ 新建模型配置</el-button>
    </header>

    <div class="sk-table-wrap">
      <el-table v-loading="loading" :data="configs" style="width: 100%">
        <template #empty>
          <div class="empty-state">
            <p>尚未配置任何大模型服务，配置默认模型后即可开始源码问答</p>
            <el-button type="primary" size="small" @click="openCreate">创建第一个模型配置</el-button>
          </div>
        </template>

        <el-table-column prop="name" label="配置名称" min-width="170">
          <template #default="{ row }">
            <span class="name-cell">{{ row.name }}</span>
            <span v-if="row.isDefault" class="sk-badge is-warn default-tag">默认</span>
          </template>
        </el-table-column>

        <el-table-column prop="protocol" label="协议" width="115">
          <template #default="{ row }">
            <span class="sk-badge is-muted">{{ protocolLabel(row.protocol) }}</span>
          </template>
        </el-table-column>

        <el-table-column prop="modelName" label="模型名" min-width="160">
          <template #default="{ row }">
            <code class="mono-text">{{ row.modelName }}</code>
          </template>
        </el-table-column>

        <el-table-column prop="baseUrl" label="Base URL" min-width="200">
          <template #default="{ row }">
            <span v-if="row.baseUrl" class="mono-text url-cell">{{ row.baseUrl }}</span>
            <span v-else class="muted-text">官方默认地址</span>
          </template>
        </el-table-column>

        <el-table-column prop="apiKeyMasked" label="API Key" width="135">
          <template #default="{ row }">
            <code class="mono-text tabular-nums">{{ row.apiKeyMasked || '-' }}</code>
          </template>
        </el-table-column>

        <el-table-column prop="enabled" label="状态" width="95">
          <template #default="{ row }">
            <span :class="['sk-badge', row.enabled ? 'is-ok' : 'is-danger']">
              {{ row.enabled ? '启用' : '已禁用' }}
            </span>
          </template>
        </el-table-column>

        <el-table-column label="识图能力" width="110">
          <template #default="{ row }">{{ row.visionStatus === 'PASSED' ? '已验证' : row.visionStatus === 'FAILED' ? '未通过' : '未验证' }}</template>
        </el-table-column>
        <el-table-column label="操作" width="415" fixed="right">
          <template #default="{ row }">
            <div class="action-row">
              <el-button
                size="small"
                :loading="testingId === row.id"
                @click="handleTest(row, $event)"
              >
                测连通
              </el-button>
              <el-button size="small" :disabled="testingId !== null" @click="handleTest(row, $event, true)">测识图</el-button>
              <el-button size="small" @click="openEdit(row)">编辑</el-button>
              <el-button
                v-if="!row.isDefault"
                size="small"
                type="primary"
                plain
                :disabled="!row.enabled"
                @click="handleSetDefault(row, $event)"
              >
                设为默认
              </el-button>
              <el-button
                size="small"
                :type="row.enabled ? 'warning' : 'success'"
                plain
                :disabled="row.isDefault && row.enabled"
                @click="handleToggle(row)"
              >
                {{ row.enabled ? '禁用' : '启用' }}
              </el-button>
              <el-button
                size="small"
                type="danger"
                plain
                :disabled="row.isDefault"
                @click="handleDelete(row)"
              >
                删除
              </el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-drawer
      v-model="drawerVisible"
      :title="editingId ? '编辑模型配置' : '新建模型配置'"
      size="460px"
      destroy-on-close
    >
      <el-form label-position="top" class="drawer-form" @submit.prevent="submitForm">
        <el-form-item label="配置名称" required :error="fieldErrors.name">
          <el-input v-model="form.name" placeholder="例如：DeepSeek 生产 / Claude Sonnet" />
        </el-form-item>

        <el-form-item label="协议类型" required :error="fieldErrors.protocol">
          <el-radio-group v-model="form.protocol">
            <el-radio-button
              v-for="opt in PROTOCOL_OPTIONS"
              :key="opt.value"
              :value="opt.value"
            >
              {{ opt.label }}
            </el-radio-button>
          </el-radio-group>
        </el-form-item>

        <el-form-item
          :label="currentProtocolMeta.baseUrlRequired ? 'Base URL（必填）' : 'Base URL（可选）'"
          :required="currentProtocolMeta.baseUrlRequired"
          :error="fieldErrors.baseUrl"
        >
          <el-input v-model="form.baseUrl" :placeholder="currentProtocolMeta.baseUrlPlaceholder" />
          <p class="field-hint">{{ currentProtocolMeta.baseUrlHint }}</p>
        </el-form-item>

        <el-form-item
          :label="editingId ? 'API Key（留空保持原密钥不变）' : 'API Key'"
          :required="!editingId"
          :error="fieldErrors.apiKey"
        >
          <el-input
            v-model="form.apiKey"
            type="password"
            show-password
            autocomplete="new-password"
            :placeholder="editingId ? `留空保持原密钥（当前 ${editingMaskedKey}）` : '请输入 API Key'"
          />
        </el-form-item>

        <el-form-item label="模型名" required :error="fieldErrors.modelName">
          <el-input v-model="form.modelName" :placeholder="currentProtocolMeta.modelPlaceholder" />
        </el-form-item>

        <div class="param-grid">
          <el-form-item label="Temperature (0–2)" :error="fieldErrors.temperature">
            <el-input-number
              v-model="form.temperature"
              :min="0"
              :max="2"
              :step="0.1"
              :precision="1"
              controls-position="right"
              style="width: 100%"
            />
          </el-form-item>
          <el-form-item label="Max Tokens" :error="fieldErrors.maxTokens">
            <el-input-number
              v-model="form.maxTokens"
              :min="1"
              :max="128000"
              :step="1024"
              placeholder="留空走模型默认"
              controls-position="right"
              style="width: 100%"
            />
          </el-form-item>
        </div>
        <p class="field-hint">
          推理模型的思考过程也会计入 Max Tokens；建议设为 16384 或以上，留空则使用上游默认上限。
        </p>

        <div class="switch-row">
          <el-form-item label="启用状态">
            <el-switch
              v-model="form.enabled"
              :disabled="Boolean(editingId && editingWasDefault)"
            />
          </el-form-item>
          <el-form-item label="设为默认配置" :error="fieldErrors.isDefault">
            <el-switch
              v-model="form.isDefault"
              :disabled="!form.enabled || Boolean(editingId && editingWasDefault)"
            />
          </el-form-item>
        </div>
        <p v-if="editingId && editingWasDefault" class="field-hint">
          当前为系统默认配置，如需取消或禁用请先将其他启用配置设为默认。
        </p>

        <p v-if="formError" class="form-error">{{ formError }}</p>
      </el-form>

      <template #footer>
        <el-button @click="drawerVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitForm($event)">
          {{ editingId ? '保存修改' : '确认创建' }}
        </el-button>
      </template>
    </el-drawer>
  </section>
</template>

<script setup lang="ts">
import axios from 'axios';
import { computed, onMounted, reactive, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import {
  createLlmConfigApi,
  deleteLlmConfigApi,
  listLlmConfigsApi,
  setDefaultLlmConfigApi,
  testLlmConfigApi,
  toggleLlmConfigApi,
  updateLlmConfigApi,
  type LlmConfigItem,
  type LlmProtocol
} from '@/api/llmConfigs';
import { extractErrorMessage, type ApiErrorBody } from '@/api/http';
import { sakugaFx } from '@/utils/sakuga-fx';
import {
  PROTOCOL_OPTIONS,
  buildLlmConfigPayload,
  createEmptyLlmForm,
  fromDtoToLlmForm,
  validateLlmForm,
  type LlmFormState
} from './llmForm';

const configs = ref<LlmConfigItem[]>([]);
const loading = ref(false);
const saving = ref(false);
const testingId = ref<string | null>(null);

const drawerVisible = ref(false);
const editingId = ref<string | null>(null);
const editingWasDefault = ref(false);
const editingMaskedKey = ref('');
const formError = ref('');
const fieldErrors = ref<Record<string, string>>({});
const form = reactive<LlmFormState>(createEmptyLlmForm());

const currentProtocolMeta = computed(
  () => PROTOCOL_OPTIONS.find((item) => item.value === form.protocol) ?? PROTOCOL_OPTIONS[0]
);

function protocolLabel(protocol: LlmProtocol): string {
  return PROTOCOL_OPTIONS.find((item) => item.value === protocol)?.label ?? protocol;
}

function resetForm(next: LlmFormState): void {
  Object.assign(form, next);
  fieldErrors.value = {};
  formError.value = '';
}

async function loadConfigs(): Promise<void> {
  loading.value = true;
  try {
    configs.value = await listLlmConfigsApi();
  } catch (err) {
    ElMessage.error(extractErrorMessage(err, '加载模型配置失败'));
  } finally {
    loading.value = false;
  }
}

function openCreate(): void {
  editingId.value = null;
  editingWasDefault.value = false;
  editingMaskedKey.value = '';
  resetForm(createEmptyLlmForm());
  drawerVisible.value = true;
}

function openEdit(item: LlmConfigItem): void {
  editingId.value = item.id;
  editingWasDefault.value = item.isDefault;
  editingMaskedKey.value = item.apiKeyMasked;
  resetForm(fromDtoToLlmForm(item));
  drawerVisible.value = true;
}

async function submitForm(event?: MouseEvent): Promise<void> {
  const isEdit = Boolean(editingId.value);
  formError.value = '';
  const errors = validateLlmForm(form, isEdit);
  fieldErrors.value = errors;
  if (Object.keys(errors).length > 0) {
    return;
  }

  saving.value = true;
  try {
    const payload = buildLlmConfigPayload(form, isEdit);
    if (editingId.value) {
      await updateLlmConfigApi(editingId.value, payload);
      ElMessage.success('模型配置已更新');
    } else {
      await createLlmConfigApi(payload);
      ElMessage.success('模型配置已创建');
    }
    if (event?.currentTarget instanceof HTMLElement) {
      sakugaFx.kiraAt(event.currentTarget);
    }
    drawerVisible.value = false;
    await loadConfigs();
  } catch (err) {
    if (axios.isAxiosError(err)) {
      const data = err.response?.data as ApiErrorBody | undefined;
      if (data?.fields) {
        fieldErrors.value = { ...data.fields };
      }
    }
    formError.value = extractErrorMessage(err, '保存模型配置失败');
  } finally {
    saving.value = false;
  }
}

async function handleTest(item: LlmConfigItem, event?: MouseEvent, vision = false): Promise<void> {
  testingId.value = item.id;
  const triggerEl = event?.currentTarget instanceof HTMLElement ? event.currentTarget : null;
  try {
    const result = await testLlmConfigApi(item.id, vision);
    if (vision) await loadConfigs();
    if (result.success) {
      if (triggerEl) {
        sakugaFx.burstAt(triggerEl);
      }
      ElMessage.success(`${item.name} ${vision ? '识图测试通过' : '连通成功'}（${result.latencyMs} ms）`);
    } else {
      ElMessage.error(`${item.name} ${vision ? '识图测试失败' : '连通失败'}：${result.message}`);
    }
  } catch (err) {
    ElMessage.error(extractErrorMessage(err, '连通性测试请求失败'));
  } finally {
    testingId.value = null;
  }
}

async function handleSetDefault(item: LlmConfigItem, event?: MouseEvent): Promise<void> {
  const triggerEl = event?.currentTarget instanceof HTMLElement ? event.currentTarget : null;
  try {
    await setDefaultLlmConfigApi(item.id);
    if (triggerEl) {
      sakugaFx.kiraAt(triggerEl);
    }
    ElMessage.success(`已将「${item.name}」设为默认模型`);
    await loadConfigs();
  } catch (err) {
    ElMessage.error(extractErrorMessage(err, '设置默认配置失败'));
  }
}

async function handleToggle(item: LlmConfigItem): Promise<void> {
  const nextEnabled = !item.enabled;
  const action = nextEnabled ? '启用' : '禁用';
  const detail = nextEnabled
    ? `确定重新启用模型配置「${item.name}」吗？`
    : `确定禁用模型配置「${item.name}」吗？已绑定该配置的工程在问答时将拒绝调用并给出明确错误。`;

  try {
    await ElMessageBox.confirm(detail, `${action}模型配置`, {
      confirmButtonText: `确认${action}`,
      cancelButtonText: '取消',
      type: nextEnabled ? 'info' : 'warning'
    });
    await toggleLlmConfigApi(item.id, nextEnabled);
    ElMessage.success(`已${action}「${item.name}」`);
    await loadConfigs();
  } catch (err) {
    if (err !== 'cancel' && err !== 'close') {
      ElMessage.error(extractErrorMessage(err, `${action}配置失败`));
    }
  }
}

async function handleDelete(item: LlmConfigItem): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确定删除模型配置「${item.name}」吗？删除后无法恢复；若仍被工程绑定则会被拒绝删除。`,
      '删除模型配置',
      {
        confirmButtonText: '确认删除',
        cancelButtonText: '取消',
        type: 'warning'
      }
    );
    await deleteLlmConfigApi(item.id);
    ElMessage.success(`已删除「${item.name}」`);
    await loadConfigs();
  } catch (err) {
    if (err !== 'cancel' && err !== 'close') {
      ElMessage.error(extractErrorMessage(err, '删除模型配置失败'));
    }
  }
}

onMounted(loadConfigs);
</script>

<style scoped>
.models-page {
  display: flex;
  flex-direction: column;
  gap: 16px;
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

.name-cell {
  font-weight: 700;
}

.default-tag {
  margin-left: 8px;
}

.mono-text {
  font-family: var(--font-mono);
  font-size: 12.5px;
}

.url-cell {
  word-break: break-all;
}

.muted-text {
  color: var(--muted);
  font-size: 12.5px;
}

.action-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.empty-state {
  padding: 28px 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  color: var(--muted);
}

.drawer-form {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.field-hint {
  margin: 4px 0 0;
  color: var(--muted);
  font-size: 12px;
  line-height: 1.45;
}

.param-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}

.switch-row {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}

.form-error {
  margin: 4px 0 0;
  color: var(--err-ink);
  font-size: 13px;
  font-weight: 700;
}
</style>
