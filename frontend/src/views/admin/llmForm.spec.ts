import { describe, expect, it } from 'vitest';
import type { LlmConfigItem } from '@/api/llmConfigs';
import {
  buildLlmConfigPayload,
  createEmptyLlmForm,
  fromDtoToLlmForm,
  validateLlmForm
} from './llmForm';

describe('llmForm validation and payload builder', () => {
  it('requires baseUrl for openai but allows blank baseUrl for anthropic and gemini', () => {
    const form = createEmptyLlmForm();
    form.name = 'Main OpenAI';
    form.protocol = 'openai';
    form.apiKey = 'sk-test-123456';
    form.modelName = 'gpt-4o';
    form.baseUrl = '   ';

    const openaiErrors = validateLlmForm(form, false);
    expect(openaiErrors.baseUrl).toBeTruthy();

    form.protocol = 'anthropic';
    expect(validateLlmForm(form, false)).toEqual({});

    form.protocol = 'gemini';
    expect(validateLlmForm(form, false)).toEqual({});
    expect(form.maxTokens).toBe(16384);

    form.maxTokens = null;
    expect(validateLlmForm(form, false)).toEqual({});
  });

  it('rejects non-http baseUrl and out-of-range temperature/maxTokens', () => {
    const form = createEmptyLlmForm();
    form.name = 'Bad Config';
    form.protocol = 'anthropic';
    form.apiKey = 'sk-ant-123456';
    form.modelName = 'claude-sonnet-4';
    form.baseUrl = 'ftp://example.com';
    form.temperature = 2.5;
    form.maxTokens = 0;

    const errors = validateLlmForm(form, false);
    expect(errors.baseUrl).toBeTruthy();
    expect(errors.temperature).toBeTruthy();
    expect(errors.maxTokens).toBeTruthy();
  });

  it('allows blank apiKey in edit mode and omits apiKey from payload when unchanged', () => {
    const existing: LlmConfigItem = {
      id: 'cfg-1',
      name: 'Claude',
      protocol: 'anthropic',
      baseUrl: null,
      apiKeyMasked: 'sk-****9999',
      modelName: 'claude-sonnet-4',
      temperature: 0.2,
      maxTokens: 4096,
      isDefault: false,
      enabled: true,
      createdAt: '2026-12-01T00:00:00Z'
    };

    const form = fromDtoToLlmForm(existing);
    expect(form.apiKey).toBe('');
    expect(validateLlmForm(form, true)).toEqual({});

    const unchangedPayload = buildLlmConfigPayload(form, true);
    expect(unchangedPayload).not.toHaveProperty('apiKey');
    expect(unchangedPayload.baseUrl).toBeNull();

    form.apiKey = '  sk-new-key-8888  ';
    const rotatedPayload = buildLlmConfigPayload(form, true);
    expect(rotatedPayload.apiKey).toBe('sk-new-key-8888');
  });
});
