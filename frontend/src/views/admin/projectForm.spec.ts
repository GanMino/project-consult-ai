import { describe, expect, it } from 'vitest';
import {
  MAX_KNOWLEDGE_NOTES_CHARS,
  MAX_SYSTEM_PROMPT_CHARS,
  MAX_ZIP_UPLOAD_BYTES,
  createEmptyProjectForm,
  isProjectPollingNeeded,
  quickPromptRow,
  submoduleBranchMap,
  submoduleBranchRow,
  toQuickPromptPayload,
  validateQuickPrompts,
  validateSubmoduleBranches,
  validateCreateProjectForm
} from './projectForm';

describe('projectForm validation and polling helpers', () => {
  it('keeps a separate remote branch for each nested or top-level submodule', () => {
    const rows = [
      submoduleBranchRow(' libs/common ', ' release/2.x '),
      submoduleBranchRow('libs/common/vendor/sdk', 'next')
    ];
    expect(validateSubmoduleBranches(rows)).toBe('');
    expect(submoduleBranchMap(rows)).toEqual({ 'libs/common': 'release/2.x', 'libs/common/vendor/sdk': 'next' });
    expect(submoduleBranchMap([])).toEqual({});
    expect(validateSubmoduleBranches([...rows, submoduleBranchRow('libs/common', 'other')])).toContain('重复');
  });

  it('validates each configured row only when Git submodule sync is enabled', () => {
    const form = createEmptyProjectForm();
    form.name = 'Example';
    form.gitUrl = 'https://git.example.com/example.git';
    for (const invalid of ['', '/libs/sdk', 'libs/../sdk', 'libs//sdk', 'C:/sdk', 'libs/\u007Fsdk']) {
      form.submoduleBranchRows = [submoduleBranchRow(invalid, 'next')];
      expect(validateCreateProjectForm(form, true).submoduleBranches).toBeTruthy();
    }
    form.submoduleBranchRows = [submoduleBranchRow('libs/sdk', '')];
    expect(validateCreateProjectForm(form, true).submoduleBranches).toBeTruthy();
    form.initSubmodules = false;
    expect(validateCreateProjectForm(form, true)).toEqual({});
  });

  it('rejects invalid remote short branch names before submitting', () => {
    for (const branch of ['HEAD', 'refs/heads/dev', '-dev', 'two words', 'old..new', 'dev@{1}', 'v1.',
      'refs:dev', 'bug?fix', 'bug*fix', 'bug[fix', 'bug\\fix', 'dev~1', 'dev^', '.topic', 'api//next', 'api/v1.lock']) {
      expect(validateSubmoduleBranches([submoduleBranchRow('libs/common', branch)]), branch).toContain('分支名无效');
    }
    expect(validateSubmoduleBranches([submoduleBranchRow('libs/common', 'feature/发布-2.0')])).toBe('');
  });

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

  it('validates knowledge notes and quick prompt rows', () => {
    const form = createEmptyProjectForm();
    form.name = 'Knowledge Demo';
    form.gitUrl = 'https://git.example.com/demo.git';
    form.knowledgeNotes = 'k'.repeat(MAX_KNOWLEDGE_NOTES_CHARS + 1);
    expect(validateCreateProjectForm(form, true).knowledgeNotes).toBeTruthy();

    form.knowledgeNotes = '业务模块说明';
    form.quickPromptRows = [quickPromptRow('仅标题', '')];
    expect(validateCreateProjectForm(form, true).quickPrompts).toBeTruthy();

    form.quickPromptRows = [
      quickPromptRow('  鉴权流程  ', '  说明登录鉴权  '),
      quickPromptRow('', '')
    ];
    expect(validateQuickPrompts(form.quickPromptRows)).toBe('');
    expect(toQuickPromptPayload(form.quickPromptRows)).toEqual([
      { title: '鉴权流程', prompt: '说明登录鉴权' }
    ]);
    expect(validateCreateProjectForm(form, true)).toEqual({});
  });
});
