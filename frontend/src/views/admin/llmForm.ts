import type { LlmConfigItem, LlmConfigPayload, LlmProtocol } from '@/api/llmConfigs';

export interface LlmFormState {
  name: string;
  protocol: LlmProtocol;
  baseUrl: string;
  apiKey: string;
  modelName: string;
  temperature: number | null;
  maxTokens: number | null;
  enabled: boolean;
  isDefault: boolean;
}

export const PROTOCOL_OPTIONS: Array<{
  value: LlmProtocol;
  label: string;
  baseUrlRequired: boolean;
  baseUrlPlaceholder: string;
  baseUrlHint: string;
  modelPlaceholder: string;
}> = [
  {
    value: 'openai',
    label: 'OpenAI 兼容',
    baseUrlRequired: true,
    baseUrlPlaceholder: 'https://api.openai.com/v1',
    baseUrlHint: 'OpenAI 兼容协议必填完整 Base URL（含 /v1 等前缀，须以 http:// 或 https:// 开头）',
    modelPlaceholder: 'gpt-4o / deepseek-chat / qwen-max'
  },
  {
    value: 'anthropic',
    label: 'Anthropic',
    baseUrlRequired: false,
    baseUrlPlaceholder: '留空使用官方默认地址（可选自定义代理）',
    baseUrlHint: '可选填写代理 Base URL；留空时自动使用 Anthropic 官方默认端点',
    modelPlaceholder: 'claude-sonnet-4-20250514'
  },
  {
    value: 'gemini',
    label: 'Gemini',
    baseUrlRequired: false,
    baseUrlPlaceholder: '留空使用 Google Gemini 官方地址',
    baseUrlHint: '使用 Google AI Studio 官方端点；如需中转网关请选用 OpenAI 兼容协议',
    modelPlaceholder: 'gemini-2.5-flash'
  }
];

export function createEmptyLlmForm(): LlmFormState {
  return {
    name: '',
    protocol: 'openai',
    baseUrl: '',
    apiKey: '',
    modelName: '',
    temperature: 0.2,
    maxTokens: 16384,
    enabled: true,
    isDefault: false
  };
}

export function fromDtoToLlmForm(item: LlmConfigItem): LlmFormState {
  return {
    name: item.name,
    protocol: item.protocol,
    baseUrl: item.baseUrl ?? '',
    apiKey: '',
    modelName: item.modelName,
    temperature: item.temperature,
    maxTokens: item.maxTokens,
    enabled: item.enabled,
    isDefault: item.isDefault
  };
}

function isHttpUrl(raw: string): boolean {
  const lower = raw.trim().toLowerCase();
  return lower.startsWith('http://') || lower.startsWith('https://');
}

export function validateLlmForm(
  form: LlmFormState,
  isEdit: boolean
): Record<string, string> {
  const errors: Record<string, string> = {};

  if (!form.name.trim()) {
    errors.name = '配置名称不能为空';
  } else if (form.name.trim().length > 128) {
    errors.name = '配置名称不能超过 128 个字符';
  }

  if (!['openai', 'anthropic', 'gemini'].includes(form.protocol)) {
    errors.protocol = '请选择有效协议';
  }

  if (!form.modelName.trim()) {
    errors.modelName = '模型名不能为空';
  } else if (form.modelName.trim().length > 128) {
    errors.modelName = '模型名不能超过 128 个字符';
  }

  if (!isEdit && !form.apiKey.trim()) {
    errors.apiKey = 'API Key 不能为空';
  }

  const trimmedUrl = form.baseUrl.trim();
  if (form.protocol === 'openai' && !trimmedUrl) {
    errors.baseUrl = 'OpenAI 兼容协议必须填写 Base URL';
  } else if (trimmedUrl && !isHttpUrl(trimmedUrl)) {
    errors.baseUrl = 'Base URL 必须以 http:// 或 https:// 开头';
  }

  if (form.temperature !== null && form.temperature !== undefined) {
    if (form.temperature < 0 || form.temperature > 2) {
      errors.temperature = 'temperature 需在 0.0 到 2.0 之间';
    }
  }

  if (form.maxTokens !== null && form.maxTokens !== undefined) {
    if (!Number.isInteger(form.maxTokens) || form.maxTokens < 1) {
      errors.maxTokens = 'maxTokens 必须为大于 0 的整数';
    }
  }

  if (form.isDefault && !form.enabled) {
    errors.isDefault = '禁用状态的配置不能设为默认';
  }

  return errors;
}

export function buildLlmConfigPayload(
  form: LlmFormState,
  isEdit: boolean
): LlmConfigPayload {
  const trimmedUrl = form.baseUrl.trim();
  const trimmedKey = form.apiKey.trim();
  const payload: LlmConfigPayload = {
    name: form.name.trim(),
    protocol: form.protocol,
    baseUrl: trimmedUrl ? trimmedUrl : null,
    modelName: form.modelName.trim(),
    temperature: form.temperature,
    maxTokens: form.maxTokens,
    enabled: form.enabled,
    isDefault: form.isDefault
  };

  if (!isEdit || trimmedKey.length > 0) {
    payload.apiKey = trimmedKey;
  }

  return payload;
}
