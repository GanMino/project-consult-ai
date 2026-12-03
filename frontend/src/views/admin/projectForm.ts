import type { CitationVisibility, ProjectSourceType } from '@/api/projects';

export const MAX_ZIP_UPLOAD_BYTES = 200 * 1024 * 1024;
export const MAX_SYSTEM_PROMPT_CHARS = 8000;

export interface CreateProjectFormState {
  sourceType: ProjectSourceType;
  name: string;
  description: string;
  llmConfigId: string;
  systemPrompt: string;
  citationVisibility: CitationVisibility;
  subPath: string;
  gitUrl: string;
  gitBranch: string;
  initSubmodules: boolean;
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
    citationVisibility: 'ADMIN_ONLY',
    subPath: '',
    gitUrl: '',
    gitBranch: '',
    initSubmodules: true,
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
