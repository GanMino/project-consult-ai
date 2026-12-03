import { describe, expect, it } from 'vitest';
import {
  MAX_SYSTEM_PROMPT_CHARS,
  MAX_ZIP_UPLOAD_BYTES,
  createEmptyProjectForm,
  isProjectPollingNeeded,
  validateCreateProjectForm
} from './projectForm';

describe('projectForm validation and polling helpers', () => {
  it('defaults initSubmodules to true, citationVisibility to ADMIN_ONLY, and rejects non-http git urls', () => {
    const form = createEmptyProjectForm();
    expect(form.initSubmodules).toBe(true);
    expect(form.citationVisibility).toBe('ADMIN_ONLY');
    expect(form.systemPrompt).toBe('');

    form.name = 'Backend Repo';
    form.gitUrl = 'file:///etc/passwd';
    expect(validateCreateProjectForm(form, true).gitUrl).toBeTruthy();

    form.gitUrl = 'git@github.com:org/repo.git';
    expect(validateCreateProjectForm(form, true).gitUrl).toBeTruthy();

    form.gitUrl = 'https://github.com/org/repo.git';
    expect(validateCreateProjectForm(form, true)).toEqual({});

    form.systemPrompt = 'x'.repeat(MAX_SYSTEM_PROMPT_CHARS + 1);
    expect(validateCreateProjectForm(form, true).systemPrompt).toBeTruthy();
  });

  it('rejects dir ingestion when hostDirEnabled is false or subPath traverses upward', () => {
    const form = createEmptyProjectForm();
    form.sourceType = 'DIR';
    form.name = 'Local Repo';
    form.subPath = 'team/service-a';

    expect(validateCreateProjectForm(form, false).subPath).toBeTruthy();
    expect(validateCreateProjectForm(form, true)).toEqual({});

    form.subPath = '../secret';
    expect(validateCreateProjectForm(form, true).subPath).toBeTruthy();
  });

  it('validates zip extension and 200MB limit and detects polling need', () => {
    const form = createEmptyProjectForm();
    form.sourceType = 'ZIP';
    form.name = 'Zip App';
    form.zipFile = { name: 'bad.tar.gz', size: 1024 } as File;
    expect(validateCreateProjectForm(form, false).zipFile).toBeTruthy();

    form.zipFile = { name: 'huge.zip', size: MAX_ZIP_UPLOAD_BYTES + 1 } as File;
    expect(validateCreateProjectForm(form, false).zipFile).toBeTruthy();

    form.zipFile = { name: 'ok.zip', size: 2048 } as File;
    expect(validateCreateProjectForm(form, false)).toEqual({});

    expect(isProjectPollingNeeded([{ status: 'PREPARING', overviewStatus: 'PENDING' }])).toBe(true);
    expect(isProjectPollingNeeded([{ status: 'READY', overviewStatus: 'ANALYZING' }])).toBe(true);
    expect(isProjectPollingNeeded([{ status: 'READY', overviewStatus: 'READY' }])).toBe(false);
  });
});
