import { http } from './http';

export type ProjectSourceType = 'DIR' | 'GIT' | 'ZIP';
export type ProjectStatus = 'PREPARING' | 'READY' | 'FAILED';
export type OverviewStatus = 'PENDING' | 'ANALYZING' | 'READY' | 'FAILED';
export type CitationVisibility = 'ADMIN_ONLY' | 'ALL';
export type ProjectAccessScope = 'ALL' | 'MEMBERS';
export type PromptGenTarget = 'SYSTEM_PROMPT' | 'KNOWLEDGE_NOTES' | 'QUICK_PROMPTS';
export type PromptGenPreset = 'BALANCED' | 'BUSINESS' | 'DEVELOPER' | 'MIGRATION';

export interface QuickPromptItem {
  title: string;
  prompt: string;
}

export interface GenerateProjectPromptsPayload {
  llmConfigId?: string | null;
  targets?: PromptGenTarget[];
  preset?: PromptGenPreset;
  instruction?: string | null;
  refineExisting?: boolean;
  currentSystemPrompt?: string | null;
  currentKnowledgeNotes?: string | null;
  currentQuickPrompts?: QuickPromptItem[];
  draftName?: string | null;
  draftDescription?: string | null;
}

export interface GenerateProjectPromptsResult {
  systemPrompt: string | null;
  knowledgeNotes: string | null;
  quickPrompts: QuickPromptItem[] | null;
  modelName: string;
  latencyMs: number;
}

export interface WebhookSecretResponse {
  projectId: string;
  hasWebhookSecret: boolean;
  secret: string | null;
  webhookPath: string;
}

export interface AdminProjectItem {
  id: string;
  name: string;
  description: string | null;
  sourceType: ProjectSourceType;
  sourceRef: string | null;
  gitBranch: string | null;
  initSubmodules: boolean;
  submoduleBranches: Record<string, string>;
  hasGitCredential: boolean;
  status: ProjectStatus;
  errorMessage: string | null;
  overviewStatus: OverviewStatus;
  overviewText: string | null;
  overviewError: string | null;
  llmConfigId: string | null;
  systemPrompt: string | null;
  agentMaxIterations: number | null;
  citationVisibility: CitationVisibility;
  knowledgeNotes: string | null;
  quickPrompts: QuickPromptItem[];
  accessScope: ProjectAccessScope;
  memberUserIds: string[];
  hasWebhookSecret: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface UserProjectItem {
  id: string;
  name: string;
  description: string | null;
  overviewStatus: OverviewStatus;
  canViewCode: boolean;
  quickPrompts: QuickPromptItem[];
  updatedAt: string;
}

export interface ProjectCapabilities {
  hostDirEnabled: boolean;
  maxUploadSizeMb: number;
  defaultAgentMaxIterations?: number;
}

export interface CreateDirProjectPayload {
  name: string;
  description?: string | null;
  subPath: string;
  llmConfigId?: string | null;
  systemPrompt?: string | null;
  agentMaxIterations?: number | null;
  citationVisibility?: CitationVisibility;
  knowledgeNotes?: string | null;
  quickPrompts?: QuickPromptItem[];
  accessScope?: ProjectAccessScope;
  memberUserIds?: string[];
}

export interface CreateGitProjectPayload {
  name: string;
  description?: string | null;
  gitUrl: string;
  gitBranch?: string | null;
  initSubmodules: boolean;
  submoduleBranches?: Record<string, string>;
  gitUsername?: string | null;
  gitToken?: string | null;
  llmConfigId?: string | null;
  systemPrompt?: string | null;
  agentMaxIterations?: number | null;
  citationVisibility?: CitationVisibility;
  knowledgeNotes?: string | null;
  quickPrompts?: QuickPromptItem[];
  accessScope?: ProjectAccessScope;
  memberUserIds?: string[];
}

export interface UpdateProjectPayload {
  name: string;
  description?: string | null;
  gitBranch?: string | null;
  initSubmodules?: boolean;
  submoduleBranches?: Record<string, string>;
  gitUsername?: string | null;
  gitToken?: string | null;
  clearGitCredential?: boolean;
  llmConfigId?: string | null;
  systemPrompt?: string | null;
  agentMaxIterations?: number | null;
  citationVisibility?: CitationVisibility;
  knowledgeNotes?: string | null;
  quickPrompts?: QuickPromptItem[];
  accessScope?: ProjectAccessScope;
  memberUserIds?: string[];
}

export async function listAdminProjectsApi(): Promise<AdminProjectItem[]> {
  const { data } = await http.get<AdminProjectItem[]>('/admin/projects');
  return data;
}

export async function getProjectCapabilitiesApi(): Promise<ProjectCapabilities> {
  const { data } = await http.get<ProjectCapabilities>('/admin/projects/capabilities');
  return data;
}

export async function createDirProjectApi(
  payload: CreateDirProjectPayload
): Promise<AdminProjectItem> {
  const { data } = await http.post<AdminProjectItem>('/admin/projects/dir', payload);
  return data;
}

export async function createGitProjectApi(
  payload: CreateGitProjectPayload
): Promise<AdminProjectItem> {
  const { data } = await http.post<AdminProjectItem>('/admin/projects/git', payload);
  return data;
}

export async function createZipProjectApi(
  formData: FormData
): Promise<AdminProjectItem> {
  const { data } = await http.post<AdminProjectItem>('/admin/projects/zip', formData, {
    timeout: 120000
  });
  return data;
}

export async function updateProjectApi(
  id: string,
  payload: UpdateProjectPayload
): Promise<AdminProjectItem> {
  const { data } = await http.put<AdminProjectItem>(`/admin/projects/${id}`, payload);
  return data;
}

export async function refreshProjectApi(id: string): Promise<AdminProjectItem> {
  const { data } = await http.post<AdminProjectItem>(`/admin/projects/${id}/refresh`);
  return data;
}

export async function refreshZipProjectApi(
  id: string,
  formData: FormData
): Promise<AdminProjectItem> {
  const { data } = await http.post<AdminProjectItem>(
    `/admin/projects/${id}/refresh-zip`,
    formData,
    { timeout: 120000 }
  );
  return data;
}

export async function deleteProjectApi(id: string): Promise<void> {
  await http.delete(`/admin/projects/${id}`);
}

export async function manageProjectWebhookSecretApi(
  id: string,
  clear = false
): Promise<WebhookSecretResponse> {
  const { data } = await http.post<WebhookSecretResponse>(
    `/admin/projects/${id}/webhook-secret`,
    null,
    { params: clear ? { clear: true } : undefined }
  );
  return data;
}

export async function listReadyProjectsApi(): Promise<UserProjectItem[]> {
  const { data } = await http.get<UserProjectItem[]>('/projects');
  return data;
}

export async function generateProjectPromptsApi(
  projectId: string | null,
  payload: GenerateProjectPromptsPayload
): Promise<GenerateProjectPromptsResult> {
  const url = projectId
    ? `/admin/projects/${projectId}/generate-prompts`
    : '/admin/projects/generate-prompts-draft';
  const { data } = await http.post<GenerateProjectPromptsResult>(url, payload, {
    timeout: 120000
  });
  return data;
}
