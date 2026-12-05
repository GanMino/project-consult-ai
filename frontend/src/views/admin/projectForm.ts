import type { CitationVisibility, ProjectAccessScope, ProjectSourceType, QuickPromptItem } from '@/api/projects';

export const MAX_ZIP_UPLOAD_BYTES = 200 * 1024 * 1024;
export const MAX_SYSTEM_PROMPT_CHARS = 8000;
export const MAX_KNOWLEDGE_NOTES_CHARS = 16000;
export const MAX_QUICK_PROMPTS = 8;

export interface QuickPromptRow {
  key: symbol;
  title: string;
  prompt: string;
}

export function quickPromptRow(title = '', prompt = ''): QuickPromptRow {
  return { key: Symbol(), title, prompt };
}

export function validateQuickPrompts(rows: QuickPromptRow[]): string {
  const active = rows.filter(r => r.title.trim() || r.prompt.trim());
  if (active.length > MAX_QUICK_PROMPTS) {
    return `快捷提问模板最多配置 ${MAX_QUICK_PROMPTS} 条`;
  }
  for (const [i, row] of rows.entries()) {
    const t = row.title.trim();
    const p = row.prompt.trim();
    if (!t && !p) continue;
    if (!t || !p) return `第 ${i + 1} 条快捷提问请同时填写标题和问题内容，或删除该行`;
    if (t.length > 40) return `第 ${i + 1} 条快捷提问标题不能超过 40 个字符`;
    if (p.length > 2000) return `第 ${i + 1} 条快捷提问内容不能超过 2000 个字符`;
  }
  return '';
}

export function toQuickPromptPayload(rows: QuickPromptRow[]): QuickPromptItem[] {
  return rows
    .map(r => ({ title: r.title.trim(), prompt: r.prompt.trim() }))
    .filter(r => r.title && r.prompt);
}

export interface SubmoduleBranchRow {
  key: symbol;
  path: string;
  branch: string;
}

export function submoduleBranchRow(path = '', branch = ''): SubmoduleBranchRow {
  return { key: Symbol(), path, branch };
}

export function submoduleBranchMap(rows: SubmoduleBranchRow[]): Record<string, string> {
  return Object.fromEntries(rows.map(row => [row.path.trim(), row.branch.trim()]));
}

function isValidBranchShortName(branch: string): boolean {
  if (branch === 'HEAD' || branch.startsWith('refs/') || branch.startsWith('-')) return false;
  if (branch.includes('..') || branch.includes('@{') || branch.endsWith('.')) return false;
  if (/[\x00-\x20\x7f~^:?*\[\\]/.test(branch)) return false;
  return branch.split('/').every(part => part && !part.startsWith('.') && !part.endsWith('.lock'));
}

export function validateSubmoduleBranches(rows: SubmoduleBranchRow[]): string {
  const paths = new Set<string>();
  for (const [i, row] of rows.entries()) {
    const path = row.path.trim();
    const branch = row.branch.trim();
    const label = `第 ${i + 1} 行`;
    if (!path || !branch) return `${label}请填写子模块路径和分支，或移除该行`;
    if (/^[a-z]:/i.test(path) || /[\\\x00-\x1f\x7f-\x9f]/.test(path) ||
        path.split('/').some(part => !part || part === '.' || part === '..' || part.toLowerCase() === '.git')) {
      return `${label}请使用相对工程根目录的子模块路径，例如 libs/common`;
    }
    if (paths.has(path)) return `${label}的子模块路径重复：${path}`;
    if (!isValidBranchShortName(branch)) return `${label}的远端分支名无效，请填写分支短名，例如 release/2.x`;
    paths.add(path);
  }
  return '';
}

export interface CreateProjectFormState {
  sourceType: ProjectSourceType;
  name: string;
  description: string;
  llmConfigId: string;
  systemPrompt: string;
  knowledgeNotes: string;
  quickPromptRows: QuickPromptRow[];
  agentMaxIterations: number | null;
  citationVisibility: CitationVisibility;
  accessScope: ProjectAccessScope;
  memberUserIds: string[];
  subPath: string;
  gitUrl: string;
  gitBranch: string;
  initSubmodules: boolean;
  submoduleBranchRows: SubmoduleBranchRow[];
  gitUsername: string;
  gitToken: string;
  zipFile: File | null;
}

export function createEmptyProjectForm(): CreateProjectFormState {
  return {
    sourceType: 'GIT',
    name: '',
    description: '',
    llmConfigId: '',
    systemPrompt: '',
    knowledgeNotes: '',
    quickPromptRows: [],
    agentMaxIterations: null,
    citationVisibility: 'ADMIN_ONLY',
    accessScope: 'ALL',
    memberUserIds: [],
    subPath: '',
    gitUrl: '',
    gitBranch: '',
    initSubmodules: true,
    submoduleBranchRows: [],
    gitUsername: '',
    gitToken: '',
    zipFile: null
  };
}

export function validateCreateProjectForm(
  form: CreateProjectFormState,
  hostDirEnabled: boolean
): Record<string, string> {
  const errors: Record<string, string> = {};
  const trimmedName = form.name.trim();

  if (!trimmedName) {
    errors.name = '工程名称不能为空';
  } else if (trimmedName.length > 128) {
    errors.name = '工程名称不能超过 128 个字符';
  }

  if (form.systemPrompt.trim().length > MAX_SYSTEM_PROMPT_CHARS) {
    errors.systemPrompt = `工程全局 Prompt 不能超过 ${MAX_SYSTEM_PROMPT_CHARS} 个字符`;
  }

  if (form.knowledgeNotes.trim().length > MAX_KNOWLEDGE_NOTES_CHARS) {
    errors.knowledgeNotes = `工程补充知识不能超过 ${MAX_KNOWLEDGE_NOTES_CHARS} 个字符`;
  }

  const quickPromptErr = validateQuickPrompts(form.quickPromptRows);
  if (quickPromptErr) {
    errors.quickPrompts = quickPromptErr;
  }

  if (form.sourceType === 'DIR') {
    if (!hostDirEnabled) {
      errors.subPath = '未配置宿主机挂载根目录 HOST_PROJECTS_ROOT，目录接入不可用';
    } else {
      const sub = form.subPath.trim().replace(/\\/g, '/');
      if (!sub || sub === '.') {
        errors.subPath = '请填写挂载根目录下的子目录路径';
      } else if (sub.startsWith('/') || sub.split('/').includes('..')) {
        errors.subPath = '子目录必须为相对路径且不能包含 .. 越界片段';
      }
    }
  } else if (form.sourceType === 'GIT') {
    const url = form.gitUrl.trim();
    const lower = url.toLowerCase();
    if (!url) {
      errors.gitUrl = 'Git 地址不能为空';
    } else if (!lower.startsWith('http://') && !lower.startsWith('https://')) {
      errors.gitUrl = '仅支持 http:// 或 https:// 协议的 Git 地址';
    }
    if (form.initSubmodules) {
      const message = validateSubmoduleBranches(form.submoduleBranchRows);
      if (message) errors.submoduleBranches = message;
    }
  } else if (form.sourceType === 'ZIP') {
    if (!form.zipFile) {
      errors.zipFile = '请选择要上传的 .zip 压缩包';
    } else if (!form.zipFile.name.toLowerCase().endsWith('.zip')) {
      errors.zipFile = '仅支持上传 .zip 格式压缩包';
    } else if (form.zipFile.size > MAX_ZIP_UPLOAD_BYTES) {
      errors.zipFile = '压缩包大小不能超过 200MB';
    }
  }

  return errors;
}

export function isProjectPollingNeeded(
  items: Array<{ status: string; overviewStatus: string }>
): boolean {
  return items.some(
    (item) => item.status === 'PREPARING' || item.overviewStatus === 'ANALYZING'
  );
}
