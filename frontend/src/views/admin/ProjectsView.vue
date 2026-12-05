<template>
  <section class="projects-page">
    <header class="page-header">
      <div>
        <h1 class="sk-title page-title">工程管理</h1>
        <p class="page-sub">
          接入 Git（支持 Submodule 安全递归同步）、Zip 上传或宿主机只读目录，异步生成工程概览并绑定模型
        </p>
      </div>
      <el-button type="primary" @click="openCreate">+ 接入工程</el-button>
    </header>

    <div class="sk-table-wrap">
      <el-table v-loading="loading" :data="projects" style="width: 100%">
        <template #empty>
          <div class="empty-state">
            <p>尚未接入任何源码工程</p>
            <el-button type="primary" size="small" @click="openCreate">接入第一个工程</el-button>
          </div>
        </template>

        <el-table-column label="工程名称" min-width="220">
          <template #default="{ row }">
            <div class="name-block">
              <span class="name-cell">{{ row.name }}</span>
              <p v-if="row.description" class="desc-text">{{ row.description }}</p>
              <div class="policy-tags">
                <span :class="['sk-badge', row.citationVisibility === 'ALL' ? 'is-muted' : 'is-warn']">
                  {{ row.citationVisibility === 'ALL' ? '代码位置：全员可见' : '代码位置：仅管理员' }}
                </span>
                <span v-if="row.accessScope === 'MEMBERS'" class="sk-badge is-warn">
                  仅授权成员 ({{ row.memberUserIds?.length ?? 0 }})
                </span>
                <span v-if="row.systemPrompt" class="sk-badge is-ok">已配全局 Prompt</span>
                <span v-if="row.knowledgeNotes" class="sk-badge is-running">已配知识说明</span>
                <span v-if="row.quickPrompts?.length" class="sk-badge is-muted">
                  快捷提问 {{ row.quickPrompts.length }}
                </span>
              </div>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="接入来源" min-width="220">
          <template #default="{ row }">
            <div class="source-cell">
              <span class="sk-badge is-muted">{{ sourceLabel(row.sourceType) }}</span>
              <span v-if="row.sourceType === 'GIT' && row.initSubmodules" class="sk-badge is-running">
                Submodule
              </span>
              <span v-if="row.sourceType === 'GIT' && row.hasGitCredential" class="sk-badge is-warn">
                含凭证
              </span>
              <span v-if="row.sourceType === 'GIT' && row.hasWebhookSecret" class="sk-badge is-ok">
                Webhook
              </span>
            </div>
            <div v-if="row.sourceRef" class="mono-sub">
              {{ row.sourceRef }}<span v-if="row.gitBranch"> ({{ row.gitBranch }})</span>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="绑定模型" min-width="150">
          <template #default="{ row }">
            <span v-if="row.llmConfigId">{{ modelNameById(row.llmConfigId) }}</span>
            <span v-else class="muted-text">跟随系统默认</span>
          </template>
        </el-table-column>

        <el-table-column label="接入状态" width="135">
          <template #default="{ row }">
            <div class="status-col">
              <span :class="['sk-badge', statusBadgeClass(row.status)]">
                {{ statusLabel(row.status) }}
              </span>
              <el-button
                v-if="row.errorMessage"
                link
                size="small"
                :type="row.status === 'FAILED' ? 'danger' : 'warning'"
                @click="openOverviewDrawer(row)"
              >
                {{ row.status === 'FAILED' ? '查看原因' : '子模块告警' }}
              </el-button>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="概览分析" width="135">
          <template #default="{ row }">
            <div class="status-col">
              <span :class="['sk-badge', overviewBadgeClass(row.overviewStatus)]">
                {{ overviewLabel(row.overviewStatus) }}
              </span>
              <el-button
                v-if="row.overviewError"
                link
                size="small"
                type="danger"
                @click="openOverviewDrawer(row)"
              >
                查看异常
              </el-button>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="300" fixed="right">
          <template #default="{ row }">
            <div class="action-row">
              <el-button size="small" @click="openOverviewDrawer(row)">概览</el-button>
              <el-button
                v-if="row.sourceType === 'ZIP'"
                size="small"
                :loading="refreshingId === row.id"
                :disabled="row.status === 'PREPARING'"
                @click="triggerZipRefresh(row)"
              >
                重传刷新
              </el-button>
              <el-button
                v-else
                size="small"
                :loading="refreshingId === row.id"
                :disabled="row.status === 'PREPARING'"
                @click="handleRefresh(row, $event)"
              >
                刷新
              </el-button>
              <el-button size="small" @click="openEdit(row)">编辑</el-button>
              <el-button size="small" type="danger" plain @click="handleDelete(row)">删除</el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <input
      ref="zipRefreshInputRef"
      type="file"
      accept=".zip"
      class="hidden-file-input"
      @change="onZipRefreshSelected"
    />

    <!-- Create Project Drawer -->
    <el-drawer v-model="createVisible" title="接入新工程" size="560px" destroy-on-close>
      <el-form label-position="top" @submit.prevent="submitCreate($event)">
        <el-form-item label="接入方式">
          <el-radio-group v-model="createForm.sourceType">
            <el-radio-button value="GIT">Git 仓库</el-radio-button>
            <el-radio-button value="ZIP">Zip 压缩包</el-radio-button>
            <el-radio-button value="DIR">宿主机目录</el-radio-button>
          </el-radio-group>
        </el-form-item>

        <el-form-item label="工程名称" required :error="createErrors.name">
          <el-input v-model="createForm.name" placeholder="全局唯一工程名称" />
        </el-form-item>

        <el-form-item label="工程描述（可选）">
          <el-input
            v-model="createForm.description"
            type="textarea"
            :rows="2"
            placeholder="简要说明业务范围或模块结构，便于用户在工作台选择"
          />
        </el-form-item>

        <el-form-item label="绑定模型配置（可选）">
          <el-select v-model="createForm.llmConfigId" clearable placeholder="留空跟随系统默认模型" style="width: 100%">
            <el-option
              v-for="cfg in llmConfigs"
              :key="cfg.id"
              :label="`${cfg.name} (${cfg.modelName})${cfg.enabled ? '' : ' [已禁用]'}`"
              :value="cfg.id"
            />
          </el-select>
        </el-form-item>

        <el-form-item label="代码位置可见性">
          <el-radio-group v-model="createForm.citationVisibility">
            <el-radio-button value="ADMIN_ONLY">仅管理员可见（默认）</el-radio-button>
            <el-radio-button value="ALL">所有用户可见</el-radio-button>
          </el-radio-group>
          <p class="field-hint">
            控制问答结果中的参考源码定位、源码预览抽屉及工具路径是否对普通用户开放。
          </p>
        </el-form-item>

        <el-form-item label="可见范围（工程访问权限）">
          <el-radio-group v-model="createForm.accessScope">
            <el-radio-button value="ALL">全员可见（默认）</el-radio-button>
            <el-radio-button value="MEMBERS">仅授权成员</el-radio-button>
          </el-radio-group>
          <p class="field-hint">
            选择「仅授权成员」后，仅管理员和下方指定用户可在工作台看到或向该工程提问。
          </p>
        </el-form-item>

        <el-form-item v-if="createForm.accessScope === 'MEMBERS'" label="授权成员">
          <el-select
            v-model="createForm.memberUserIds"
            multiple
            filterable
            collapse-tags
            collapse-tags-tooltip
            placeholder="选择可访问该工程的用户"
            style="width: 100%"
          >
            <el-option
              v-for="u in users"
              :key="u.id"
              :label="`${u.username} (${u.role})`"
              :value="u.id"
            />
          </el-select>
        </el-form-item>

        <el-form-item label="单次提问的工具检索轮数上限">
          <el-input-number v-model="createForm.agentMaxIterations" :min="1" :max="2147483647"
            :precision="0" :controls="false" :value-on-clear="null" placeholder="跟随系统默认" />
          <p class="field-hint">留空使用系统默认值{{ capabilities.defaultAgentMaxIterations ? '（' + capabilities.defaultAgentMaxIterations + ' 轮）' : '' }}。</p>
        </el-form-item>

        <div class="ai-assist-banner">
          <div class="ai-assist-info">
            <span class="ai-assist-title">不想手写提示词？</span>
            <span class="field-hint">根据工程名称与描述自动生成全局 Prompt、补充知识草稿和快捷提问</span>
          </div>
          <el-button
            size="small"
            type="primary"
            plain
            @click="openPromptGenerator('create', ['SYSTEM_PROMPT', 'KNOWLEDGE_NOTES', 'QUICK_PROMPTS'])"
          >
            ✦ AI 一键生成
          </el-button>
        </div>

        <el-form-item :error="createErrors.systemPrompt">
          <template #label>
            <div class="field-label-row">
              <span>工程全局 Prompt（可选，约束文案输出）</span>
              <el-button size="small" type="primary" link @click="openPromptGenerator('create', ['SYSTEM_PROMPT'])">
                ✦ AI 生成
              </el-button>
            </div>
          </template>
          <el-input
            v-model="createForm.systemPrompt"
            type="textarea"
            :rows="4"
            maxlength="8000"
            show-word-limit
            placeholder="约束该工程问答的口径、术语风格、输出结构等，例如：面向业务人员作答，先给结论再分点说明，避免堆砌底层实现细节"
          />
        </el-form-item>

        <el-form-item :error="createErrors.knowledgeNotes">
          <template #label>
            <div class="field-label-row">
              <span>工程补充知识 / 业务说明（可选，刷新源码不覆盖）</span>
              <el-button size="small" type="primary" link @click="openPromptGenerator('create', ['KNOWLEDGE_NOTES'])">
                ✦ AI 生成
              </el-button>
            </div>
          </template>
          <el-input
            v-model="createForm.knowledgeNotes"
            type="textarea"
            :rows="4"
            maxlength="16000"
            show-word-limit
            placeholder="填写工程核心模块说明、数据字典/表关系、PC 与 APP API 对照说明等，模型检索源码时将优先参考，大幅减少盲翻步数"
          />
        </el-form-item>

        <QuickPromptsEditor
          v-model="createForm.quickPromptRows"
          :error="createErrors.quickPrompts"
          show-ai-action
          @ai-generate="openPromptGenerator('create', ['QUICK_PROMPTS'])"
        />

        <template v-if="createForm.sourceType === 'GIT'">
          <el-form-item label="Git 仓库地址（仅支持 http:// / https://）" required :error="createErrors.gitUrl">
            <el-input v-model="createForm.gitUrl" placeholder="https://git.example.com/org/repo.git" />
          </el-form-item>
          <el-form-item label="父仓库分支（可选，留空使用远端默认分支）">
            <el-input v-model="createForm.gitBranch" placeholder="main" />
          </el-form-item>
          <el-form-item label="Git Submodule 子模块处理">
            <div class="submodule-switch">
              <el-switch v-model="createForm.initSubmodules" />
              <span class="field-hint">
                自动校验 `.gitmodules` 路径/协议并递归拉取子模块（禁止 file:// 与越界路径，凭证仅对同源子模块生效）
              </span>
            </div>
          </el-form-item>
          <SubmoduleBranchesEditor
            v-if="createForm.initSubmodules"
            v-model="createForm.submoduleBranchRows"
            :error="createErrors.submoduleBranches"
          />
          <div class="cred-grid">
            <el-form-item label="用户名（使用 Gogs 令牌时可留空）">
              <el-input v-model="createForm.gitUsername" placeholder="Gogs PAT 留空；账号密码填用户名" />
            </el-form-item>
            <el-form-item label="Token / 密码（支持 PAT 令牌或密码）">
              <el-input
                v-model="createForm.gitToken"
                type="password"
                show-password
                autocomplete="new-password"
                placeholder="访问令牌（PAT）或账号密码"
              />
            </el-form-item>
          </div>
        </template>

        <template v-else-if="createForm.sourceType === 'ZIP'">
          <el-form-item label="选择 .zip 压缩包（最大 200MB）" required :error="createErrors.zipFile">
            <div class="zip-picker">
              <input
                type="file"
                accept=".zip"
                @change="onCreateZipChange"
              />
              <p v-if="createForm.zipFile" class="field-hint">
                已选择：{{ createForm.zipFile.name }}（{{ formatSize(createForm.zipFile.size) }}）
              </p>
              <p class="field-hint">
                上传后自动两遍扫描防御路径穿越、符号链接与解压炸弹。
              </p>
            </div>
          </el-form-item>
        </template>

        <template v-else>
          <el-alert
            v-if="!capabilities.hostDirEnabled"
            type="warning"
            :closable="false"
            show-icon
            title="当前未配置宿主机挂载根目录（HOST_PROJECTS_ROOT），目录类型接入不可用"
            style="margin-bottom: 12px"
          />
          <el-form-item label="挂载根目录下的子目录路径" required :error="createErrors.subPath">
            <el-input
              v-model="createForm.subPath"
              :disabled="!capabilities.hostDirEnabled"
              placeholder="例如：backend-services/order-api"
            />
            <p class="field-hint">系统仅以只读方式访问挂载根目录内存在的子目录，不复制不改写宿主机文件。</p>
          </el-form-item>
        </template>

      </el-form>

      <template #footer>
        <p v-if="createSubmitError" class="form-error" role="alert">{{ createSubmitError }}</p>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitCreate($event)">确认接入</el-button>
      </template>
    </el-drawer>

    <!-- Edit Metadata Drawer -->
    <el-drawer v-model="editVisible" title="编辑工程配置" size="560px" destroy-on-close>
      <el-form label-position="top" @submit.prevent="submitEdit">
        <el-form-item label="工程名称" required>
          <el-input v-model="editForm.name" />
        </el-form-item>
        <el-form-item label="工程描述">
          <el-input v-model="editForm.description" type="textarea" :rows="2" />
        </el-form-item>
        <el-form-item label="绑定模型配置">
          <el-select v-model="editForm.llmConfigId" clearable placeholder="留空跟随系统默认模型" style="width: 100%">
            <el-option
              v-for="cfg in llmConfigs"
              :key="cfg.id"
              :label="`${cfg.name} (${cfg.modelName})${cfg.enabled ? '' : ' [已禁用]'}`"
              :value="cfg.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="代码位置可见性">
          <el-radio-group v-model="editForm.citationVisibility">
            <el-radio-button value="ADMIN_ONLY">仅管理员可见（默认）</el-radio-button>
            <el-radio-button value="ALL">所有用户可见</el-radio-button>
          </el-radio-group>
          <p class="field-hint">
            管理员始终可查看代码位置；普通用户仅在选为「所有用户可见」时展示参考源码与位置信息。
          </p>
        </el-form-item>
        <el-form-item label="可见范围（工程访问权限）">
          <el-radio-group v-model="editForm.accessScope">
            <el-radio-button value="ALL">全员可见（默认）</el-radio-button>
            <el-radio-button value="MEMBERS">仅授权成员</el-radio-button>
          </el-radio-group>
          <p class="field-hint">
            管理员始终可访问所有工程；普通用户仅在全员可见或被纳入授权成员列表时可访问。
          </p>
        </el-form-item>
        <el-form-item v-if="editForm.accessScope === 'MEMBERS'" label="授权成员">
          <el-select
            v-model="editForm.memberUserIds"
            multiple
            filterable
            collapse-tags
            collapse-tags-tooltip
            placeholder="选择可访问该工程的用户"
            style="width: 100%"
          >
            <el-option
              v-for="u in users"
              :key="u.id"
              :label="`${u.username} (${u.role})`"
              :value="u.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="单次提问的工具检索轮数上限">
          <el-input-number v-model="editForm.agentMaxIterations" :min="1" :max="2147483647"
            :precision="0" :controls="false" :value-on-clear="null" placeholder="跟随系统默认" />
          <p class="field-hint">留空使用系统默认值{{ capabilities.defaultAgentMaxIterations ? '（' + capabilities.defaultAgentMaxIterations + ' 轮）' : '' }}。</p>
        </el-form-item>

        <div class="ai-assist-banner">
          <div class="ai-assist-info">
            <span class="ai-assist-title">✦ 提示词 AI 助手</span>
            <span class="field-hint">自动结合工程技术栈/目录概览生成或润色配置，应用后需保存修改</span>
          </div>
          <el-button
            size="small"
            type="primary"
            plain
            @click="openPromptGenerator('edit', ['SYSTEM_PROMPT', 'KNOWLEDGE_NOTES', 'QUICK_PROMPTS'])"
          >
            ✦ AI 一键生成 / 润色
          </el-button>
        </div>

        <el-form-item>
          <template #label>
            <div class="field-label-row">
              <span>工程全局 Prompt（可选，约束文案输出）</span>
              <el-button size="small" type="primary" link @click="openPromptGenerator('edit', ['SYSTEM_PROMPT'])">
                ✦ AI 生成
              </el-button>
            </div>
          </template>
          <el-input
            v-model="editForm.systemPrompt"
            type="textarea"
            :rows="4"
            maxlength="8000"
            show-word-limit
            placeholder="约束该工程问答的口径、术语风格、输出结构等，留空则不额外约束"
          />
        </el-form-item>

        <el-form-item>
          <template #label>
            <div class="field-label-row">
              <span>工程补充知识 / 业务说明（可选，刷新源码不覆盖）</span>
              <el-button size="small" type="primary" link @click="openPromptGenerator('edit', ['KNOWLEDGE_NOTES'])">
                ✦ AI 生成
              </el-button>
            </div>
          </template>
          <el-input
            v-model="editForm.knowledgeNotes"
            type="textarea"
            :rows="5"
            maxlength="16000"
            show-word-limit
            placeholder="填写工程核心模块说明、数据表关系、API 对照表等；刷新代码时不会被覆盖"
          />
        </el-form-item>

        <QuickPromptsEditor
          v-model="editForm.quickPromptRows"
          :error="editQuickPromptError"
          show-ai-action
          @ai-generate="openPromptGenerator('edit', ['QUICK_PROMPTS'])"
        />

        <template v-if="editTarget?.sourceType === 'GIT'">
          <el-form-item label="父仓库分支">
            <el-input v-model="editForm.gitBranch" placeholder="留空使用默认分支" />
          </el-form-item>
          <el-form-item label="刷新时同步 Git Submodule">
            <el-switch v-model="editForm.initSubmodules" />
          </el-form-item>
          <SubmoduleBranchesEditor
            v-if="editForm.initSubmodules"
            v-model="editForm.submoduleBranchRows"
            :error="editBranchError"
            editing
          />
          <el-form-item v-if="editTarget.hasGitCredential" label="凭据管理">
            <el-checkbox v-model="editForm.clearGitCredential">清除已保存的 Git 凭据</el-checkbox>
          </el-form-item>
          <div v-if="!editForm.clearGitCredential" class="cred-grid">
            <el-form-item label="更新用户名（留空保持不变）">
              <el-input v-model="editForm.gitUsername" placeholder="留空不修改" />
            </el-form-item>
            <el-form-item label="更新 Token（留空保持不变）">
              <el-input
                v-model="editForm.gitToken"
                type="password"
                show-password
                autocomplete="new-password"
                placeholder="留空不修改"
              />
            </el-form-item>
          </div>

          <el-form-item label="Webhook 自动同步（支持 Gogs / GitHub HMAC 或 X-Webhook-Token）">
            <div class="webhook-box">
              <div class="webhook-head">
                <span :class="['sk-badge', editTarget.hasWebhookSecret ? 'is-ok' : 'is-muted']">
                  {{ editTarget.hasWebhookSecret ? '已启用' : '未配置' }}
                </span>
                <div class="webhook-actions">
                  <el-button
                    size="small"
                    type="primary"
                    plain
                    :loading="webhookLoading"
                    @click="handleGenerateWebhookSecret"
                  >
                    {{ editTarget.hasWebhookSecret ? '重置密钥' : '生成密钥' }}
                  </el-button>
                  <el-button
                    v-if="editTarget.hasWebhookSecret"
                    size="small"
                    type="danger"
                    plain
                    :loading="webhookLoading"
                    @click="handleClearWebhookSecret"
                  >
                    关闭 Webhook
                  </el-button>
                </div>
              </div>
              <div class="webhook-url-row">
                <code class="mono-sub">{{ fullWebhookUrl(editTarget.id) }}</code>
                <el-button size="small" link @click="copyWebhookValue(fullWebhookUrl(editTarget.id), 'Webhook 地址')">
                  复制地址
                </el-button>
              </div>
              <div v-if="generatedWebhookSecret" class="webhook-secret-alert">
                <div class="webhook-secret-title">新密钥（仅本次展示，请立即复制到 Gogs / CI）</div>
                <div class="webhook-url-row">
                  <code class="mono-sub">{{ generatedWebhookSecret }}</code>
                  <el-button size="small" type="primary" link @click="copyWebhookValue(generatedWebhookSecret, 'Webhook 密钥')">
                    复制密钥
                  </el-button>
                </div>
                <p class="field-hint">
                  可在 Gogs Push Webhook 中填入上方地址与密钥，或在 CI 中携带请求头 <code>X-Webhook-Token</code> 触发自动拉取。
                </p>
              </div>
            </div>
          </el-form-item>
        </template>

      </el-form>

      <template #footer>
        <p v-if="editError" class="form-error" role="alert">{{ editError }}</p>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitEdit">保存修改</el-button>
      </template>
    </el-drawer>

    <!-- Overview & Warning Preview Drawer -->
    <el-drawer
      v-model="overviewVisible"
      :title="`工程概览 · ${overviewTarget?.name ?? ''}`"
      size="580px"
    >
      <div v-if="overviewTarget" class="overview-drawer">
        <el-alert
          v-if="overviewTarget.errorMessage"
          :type="overviewTarget.status === 'FAILED' ? 'error' : 'warning'"
          :closable="false"
          show-icon
          :title="overviewTarget.status === 'FAILED' ? '接入失败原因' : '子模块或接入告警'"
          :description="overviewTarget.errorMessage"
          style="margin-bottom: 12px"
        />
        <el-alert
          v-if="overviewTarget.overviewError"
          type="error"
          :closable="false"
          show-icon
          title="概览生成异常（不影响已就绪工程的源码问答）"
          :description="overviewTarget.overviewError"
          style="margin-bottom: 12px"
        />
        <div v-if="overviewTarget.overviewText" class="overview-md" v-html="renderedOverviewHtml" />
        <p v-else class="muted-text">
          当前概览状态：{{ overviewLabel(overviewTarget.overviewStatus) }}，暂无已生成的概览文本。
        </p>
      </div>
    </el-drawer>

    <PromptAiGeneratorDialog
      v-model="promptGenVisible"
      :project-id="promptGenMode === 'edit' ? (editTarget?.id ?? null) : null"
      :project-name="promptGenMode === 'edit' ? editForm.name : createForm.name"
      :project-description="promptGenMode === 'edit' ? editForm.description : createForm.description"
      :has-overview="promptGenMode === 'edit' && Boolean(editTarget?.overviewText)"
      :llm-config-id="(promptGenMode === 'edit' ? editForm.llmConfigId : createForm.llmConfigId) || null"
      :initial-targets="promptGenTargets"
      :current-system-prompt="promptGenMode === 'edit' ? editForm.systemPrompt : createForm.systemPrompt"
      :current-knowledge-notes="promptGenMode === 'edit' ? editForm.knowledgeNotes : createForm.knowledgeNotes"
      :current-quick-prompts="toQuickPromptPayload(promptGenMode === 'edit' ? editForm.quickPromptRows : createForm.quickPromptRows)"
      @apply="applyGeneratedPrompts"
    />
  </section>
</template>

<script setup lang="ts">
import MarkdownIt from 'markdown-it';
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import type { UserProfile } from '@/api/auth';
import { listLlmConfigsApi, type LlmConfigItem } from '@/api/llmConfigs';
import { extractErrorMessage } from '@/api/http';
import { listUsersApi } from '@/api/users';
import {
  createDirProjectApi,
  createGitProjectApi,
  createZipProjectApi,
  deleteProjectApi,
  getProjectCapabilitiesApi,
  listAdminProjectsApi,
  manageProjectWebhookSecretApi,
  refreshProjectApi,
  refreshZipProjectApi,
  updateProjectApi,
  type AdminProjectItem,
  type CitationVisibility,
  type OverviewStatus,
  type ProjectAccessScope,
  type ProjectCapabilities,
  type ProjectSourceType,
  type ProjectStatus,
  type PromptGenTarget
} from '@/api/projects';
import { sakugaFx } from '@/utils/sakuga-fx';
import PromptAiGeneratorDialog, { type ApplyGeneratedPromptsEvent } from './PromptAiGeneratorDialog.vue';
import QuickPromptsEditor from './QuickPromptsEditor.vue';
import SubmoduleBranchesEditor from './SubmoduleBranchesEditor.vue';
import {
  MAX_KNOWLEDGE_NOTES_CHARS,
  createEmptyProjectForm,
  isProjectPollingNeeded,
  quickPromptRow,
  submoduleBranchMap,
  submoduleBranchRow,
  toQuickPromptPayload,
  validateCreateProjectForm,
  validateQuickPrompts,
  validateSubmoduleBranches,
  type CreateProjectFormState,
  type QuickPromptRow,
  type SubmoduleBranchRow
} from './projectForm';

const md = new MarkdownIt({ html: false, linkify: true, breaks: true });

const projects = ref<AdminProjectItem[]>([]);
const llmConfigs = ref<LlmConfigItem[]>([]);
const users = ref<UserProfile[]>([]);
const capabilities = ref<ProjectCapabilities>({ hostDirEnabled: false, maxUploadSizeMb: 200 });
const loading = ref(false);
const saving = ref(false);
const webhookLoading = ref(false);
const generatedWebhookSecret = ref('');
const refreshingId = ref<string | null>(null);

const promptGenVisible = ref(false);
const promptGenMode = ref<'create' | 'edit'>('edit');
const promptGenTargets = ref<PromptGenTarget[]>(['SYSTEM_PROMPT', 'KNOWLEDGE_NOTES', 'QUICK_PROMPTS']);

const createVisible = ref(false);
const createForm = reactive<CreateProjectFormState>(createEmptyProjectForm());
const createErrors = ref<Record<string, string>>({});
const createSubmitError = ref('');

const editVisible = ref(false);
const editTarget = ref<AdminProjectItem | null>(null);
const editError = ref('');
const editBranchError = ref('');
const editQuickPromptError = ref('');
const editForm = reactive({
  name: '',
  description: '',
  llmConfigId: '',
  systemPrompt: '',
  knowledgeNotes: '',
  quickPromptRows: [] as QuickPromptRow[],
  agentMaxIterations: null as number | null,
  citationVisibility: 'ADMIN_ONLY' as CitationVisibility,
  accessScope: 'ALL' as ProjectAccessScope,
  memberUserIds: [] as string[],
  gitBranch: '',
  initSubmodules: true,
  submoduleBranchRows: [] as SubmoduleBranchRow[],
  gitUsername: '',
  gitToken: '',
  clearGitCredential: false
});

const overviewVisible = ref(false);
const overviewTarget = ref<AdminProjectItem | null>(null);

const zipRefreshInputRef = ref<HTMLInputElement | null>(null);
const zipRefreshTargetId = ref<string | null>(null);

let pollTimer: number | null = null;

const renderedOverviewHtml = computed(() =>
  overviewTarget.value?.overviewText ? md.render(overviewTarget.value.overviewText) : ''
);

function sourceLabel(type: ProjectSourceType): string {
  switch (type) {
    case 'GIT':
      return 'GIT';
    case 'ZIP':
      return 'ZIP';
    case 'DIR':
      return '目录';
  }
}

function statusLabel(status: ProjectStatus): string {
  switch (status) {
    case 'READY':
      return '就绪';
    case 'PREPARING':
      return '准备中';
    case 'FAILED':
      return '失败';
  }
}

function statusBadgeClass(status: ProjectStatus): string {
  switch (status) {
    case 'READY':
      return 'is-ok';
    case 'PREPARING':
      return 'is-running';
    case 'FAILED':
      return 'is-danger';
  }
}

function overviewLabel(status: OverviewStatus): string {
  switch (status) {
    case 'READY':
      return '已就绪';
    case 'ANALYZING':
      return '分析中';
    case 'PENDING':
      return '待分析';
    case 'FAILED':
      return '分析失败';
  }
}

function overviewBadgeClass(status: OverviewStatus): string {
  switch (status) {
    case 'READY':
      return 'is-ok';
    case 'ANALYZING':
      return 'is-running';
    case 'PENDING':
      return 'is-muted';
    case 'FAILED':
      return 'is-danger';
  }
}

function modelNameById(id: string): string {
  const found = llmConfigs.value.find((item) => item.id === id);
  return found ? `${found.name} (${found.modelName})` : id;
}

function formatSize(bytes: number): string {
  if (bytes < 1024 * 1024) {
    return `${Math.max(1, Math.round(bytes / 1024))} KB`;
  }
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

function syncPolling(): void {
  if (isProjectPollingNeeded(projects.value)) {
    if (pollTimer === null) {
      pollTimer = window.setInterval(() => {
        void loadProjects(true);
      }, 3000);
    }
  } else if (pollTimer !== null) {
    window.clearInterval(pollTimer);
    pollTimer = null;
  }
}

async function loadProjects(silent = false): Promise<void> {
  if (!silent) {
    loading.value = true;
  }
  try {
    projects.value = await listAdminProjectsApi();
    if (overviewTarget.value) {
      const updated = projects.value.find((p) => p.id === overviewTarget.value?.id);
      if (updated) {
        overviewTarget.value = updated;
      }
    }
    syncPolling();
  } catch (err) {
    if (!silent) {
      ElMessage.error(extractErrorMessage(err, '加载工程列表失败'));
    }
  } finally {
    if (!silent) {
      loading.value = false;
    }
  }
}

async function loadInitial(): Promise<void> {
  await Promise.all([
    loadProjects(),
    listLlmConfigsApi().then((list) => {
      llmConfigs.value = list;
    }).catch(() => {}),
    getProjectCapabilitiesApi().then((cap) => {
      capabilities.value = cap;
    }).catch(() => {}),
    listUsersApi().then((list) => {
      users.value = list;
    }).catch(() => {})
  ]);
}

function openCreate(): void {
  Object.assign(createForm, createEmptyProjectForm());
  createErrors.value = {};
  createSubmitError.value = '';
  createVisible.value = true;
}

function onCreateZipChange(event: Event): void {
  const input = event.target as HTMLInputElement;
  createForm.zipFile = input.files?.[0] ?? null;
}

async function submitCreate(event?: MouseEvent): Promise<void> {
  createSubmitError.value = '';
  const errors = validateCreateProjectForm(createForm, capabilities.value.hostDirEnabled);
  createErrors.value = errors;
  if (Object.keys(errors).length > 0) {
    return;
  }

  saving.value = true;
  try {
    const llmConfigId = createForm.llmConfigId || null;
    const systemPrompt = createForm.systemPrompt.trim() || null;
    const knowledgeNotes = createForm.knowledgeNotes.trim() || null;
    const quickPrompts = toQuickPromptPayload(createForm.quickPromptRows);
    const citationVisibility = createForm.citationVisibility;
    if (createForm.sourceType === 'DIR') {
      await createDirProjectApi({
        name: createForm.name.trim(),
        description: createForm.description.trim() || null,
        subPath: createForm.subPath.trim(),
        llmConfigId,
        agentMaxIterations: createForm.agentMaxIterations ?? null,
        systemPrompt,
        citationVisibility,
        knowledgeNotes,
        quickPrompts,
        accessScope: createForm.accessScope,
        memberUserIds: createForm.memberUserIds
      });
    } else if (createForm.sourceType === 'GIT') {
      await createGitProjectApi({
        name: createForm.name.trim(),
        description: createForm.description.trim() || null,
        gitUrl: createForm.gitUrl.trim(),
        gitBranch: createForm.gitBranch.trim() || null,
        initSubmodules: createForm.initSubmodules,
        submoduleBranches: createForm.initSubmodules ? submoduleBranchMap(createForm.submoduleBranchRows) : {},
        gitUsername: createForm.gitUsername.trim() || null,
        gitToken: createForm.gitToken || null,
        llmConfigId,
        agentMaxIterations: createForm.agentMaxIterations ?? null,
        systemPrompt,
        citationVisibility,
        knowledgeNotes,
        quickPrompts,
        accessScope: createForm.accessScope,
        memberUserIds: createForm.memberUserIds
      });
    } else if (createForm.zipFile) {
      const fd = new FormData();
      fd.append('name', createForm.name.trim());
      if (createForm.description.trim()) {
        fd.append('description', createForm.description.trim());
      }
      if (llmConfigId) {
        fd.append('llmConfigId', llmConfigId);
      }
      if (systemPrompt) {
        fd.append('systemPrompt', systemPrompt);
      }
      if (knowledgeNotes) {
        fd.append('knowledgeNotes', knowledgeNotes);
      }
      if (createForm.agentMaxIterations != null) fd.append('agentMaxIterations', String(createForm.agentMaxIterations));
      fd.append('citationVisibility', citationVisibility);
      fd.append('file', createForm.zipFile);
      const createdZip = await createZipProjectApi(fd);
      if (
        quickPrompts.length > 0 ||
        createForm.accessScope !== 'ALL' ||
        createForm.memberUserIds.length > 0
      ) {
        await updateProjectApi(createdZip.id, {
          name: createdZip.name,
          description: createdZip.description,
          llmConfigId: createdZip.llmConfigId,
          systemPrompt: createdZip.systemPrompt,
          agentMaxIterations: createdZip.agentMaxIterations,
          citationVisibility: createdZip.citationVisibility,
          knowledgeNotes: createdZip.knowledgeNotes,
          quickPrompts,
          accessScope: createForm.accessScope,
          memberUserIds: createForm.memberUserIds
        });
      }
    }

    if (event?.currentTarget instanceof HTMLElement) {
      sakugaFx.burstAt(event.currentTarget);
    }
    ElMessage.success('工程已提交接入');
    createVisible.value = false;
    await loadProjects();
  } catch (err) {
    createSubmitError.value = extractErrorMessage(err, '工程接入失败');
  } finally {
    saving.value = false;
  }
}

function openEdit(row: AdminProjectItem): void {
  editTarget.value = row;
  editForm.name = row.name;
  editForm.description = row.description ?? '';
  editForm.llmConfigId = row.llmConfigId ?? '';
  editForm.agentMaxIterations = row.agentMaxIterations ?? null;
  editForm.systemPrompt = row.systemPrompt ?? '';
  editForm.knowledgeNotes = row.knowledgeNotes ?? '';
  editForm.quickPromptRows = (row.quickPrompts ?? []).map((item) => quickPromptRow(item.title, item.prompt));
  editForm.citationVisibility = row.citationVisibility ?? 'ADMIN_ONLY';
  editForm.accessScope = row.accessScope ?? 'ALL';
  editForm.memberUserIds = [...(row.memberUserIds ?? [])];
  generatedWebhookSecret.value = '';
  editForm.gitBranch = row.gitBranch ?? '';
  editForm.initSubmodules = row.initSubmodules;
  editForm.submoduleBranchRows = Object.entries(row.submoduleBranches ?? {})
    .map(([path, branch]) => submoduleBranchRow(path, branch));
  editForm.gitUsername = '';
  editForm.gitToken = '';
  editForm.clearGitCredential = false;
  editError.value = '';
  editBranchError.value = '';
  editQuickPromptError.value = '';
  editVisible.value = true;
}

async function submitEdit(): Promise<void> {
  if (!editTarget.value) return;
  editError.value = '';
  editBranchError.value = '';
  editQuickPromptError.value = '';
  if (!editForm.name.trim()) {
    editError.value = '工程名称不能为空';
    return;
  }
  if (editForm.systemPrompt.trim().length > 8000) {
    editError.value = '工程全局 Prompt 不能超过 8000 个字符';
    return;
  }
  if (editForm.knowledgeNotes.trim().length > MAX_KNOWLEDGE_NOTES_CHARS) {
    editError.value = `工程补充知识不能超过 ${MAX_KNOWLEDGE_NOTES_CHARS} 个字符`;
    return;
  }
  editQuickPromptError.value = validateQuickPrompts(editForm.quickPromptRows);
  if (editQuickPromptError.value) return;
  const syncBranches = editTarget.value.sourceType === 'GIT' && editForm.initSubmodules;
  if (syncBranches) {
    editBranchError.value = validateSubmoduleBranches(editForm.submoduleBranchRows);
    if (editBranchError.value) return;
  }
  saving.value = true;
  try {
    await updateProjectApi(editTarget.value.id, {
      name: editForm.name.trim(),
      description: editForm.description.trim() || null,
      llmConfigId: editForm.llmConfigId || null,
      agentMaxIterations: editForm.agentMaxIterations ?? null,
      systemPrompt: editForm.systemPrompt.trim() || null,
      knowledgeNotes: editForm.knowledgeNotes.trim() || null,
      quickPrompts: toQuickPromptPayload(editForm.quickPromptRows),
      citationVisibility: editForm.citationVisibility,
      accessScope: editForm.accessScope,
      memberUserIds: editForm.memberUserIds,
      gitBranch: editForm.gitBranch.trim() || null,
      initSubmodules: editForm.initSubmodules,
      submoduleBranches: syncBranches ? submoduleBranchMap(editForm.submoduleBranchRows) : undefined,
      gitUsername: editForm.gitUsername.trim() || null,
      gitToken: editForm.gitToken || null,
      clearGitCredential: editForm.clearGitCredential
    });
    ElMessage.success('工程配置已保存');
    editVisible.value = false;
    await loadProjects();
  } catch (err) {
    editError.value = extractErrorMessage(err, '保存工程配置失败');
  } finally {
    saving.value = false;
  }
}

function fullWebhookUrl(projectId: string): string {
  const origin = typeof window !== 'undefined' ? window.location.origin : '';
  return `${origin}/api/webhooks/projects/${projectId}/refresh`;
}

async function copyWebhookValue(value: string, label: string): Promise<void> {
  try {
    await navigator.clipboard.writeText(value);
    ElMessage.success(`${label}已复制`);
  } catch {
    ElMessage.warning('请手动选中复制');
  }
}

async function handleGenerateWebhookSecret(): Promise<void> {
  if (!editTarget.value) return;
  webhookLoading.value = true;
  try {
    const res = await manageProjectWebhookSecretApi(editTarget.value.id, false);
    generatedWebhookSecret.value = res.secret ?? '';
    editTarget.value = { ...editTarget.value, hasWebhookSecret: res.hasWebhookSecret };
    ElMessage.success('已生成新的 Webhook 密钥');
    await loadProjects(true);
  } catch (err) {
    ElMessage.error(extractErrorMessage(err, '生成 Webhook 密钥失败'));
  } finally {
    webhookLoading.value = false;
  }
}

async function handleClearWebhookSecret(): Promise<void> {
  if (!editTarget.value) return;
  webhookLoading.value = true;
  try {
    await manageProjectWebhookSecretApi(editTarget.value.id, true);
    generatedWebhookSecret.value = '';
    editTarget.value = { ...editTarget.value, hasWebhookSecret: false };
    ElMessage.success('已关闭该工程的 Webhook 自动同步');
    await loadProjects(true);
  } catch (err) {
    ElMessage.error(extractErrorMessage(err, '关闭 Webhook 失败'));
  } finally {
    webhookLoading.value = false;
  }
}

async function handleRefresh(row: AdminProjectItem, event?: MouseEvent): Promise<void> {
  refreshingId.value = row.id;
  const triggerEl = event?.currentTarget instanceof HTMLElement ? event.currentTarget : null;
  try {
    await refreshProjectApi(row.id);
    if (triggerEl) {
      sakugaFx.burstAt(triggerEl);
    }
    ElMessage.success(`已触发「${row.name}」刷新`);
    await loadProjects();
  } catch (err) {
    ElMessage.error(extractErrorMessage(err, '刷新工程失败'));
  } finally {
    refreshingId.value = null;
  }
}

function triggerZipRefresh(row: AdminProjectItem): void {
  zipRefreshTargetId.value = row.id;
  if (zipRefreshInputRef.value) {
    zipRefreshInputRef.value.value = '';
    zipRefreshInputRef.value.click();
  }
}

async function onZipRefreshSelected(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  const projectId = zipRefreshTargetId.value;
  if (!file || !projectId) return;

  refreshingId.value = projectId;
  try {
    const fd = new FormData();
    fd.append('file', file);
    await refreshZipProjectApi(projectId, fd);
    ElMessage.success('Zip 工程已上传新版本并原子切换');
    await loadProjects();
  } catch (err) {
    ElMessage.error(extractErrorMessage(err, '重传 Zip 刷新失败'));
  } finally {
    refreshingId.value = null;
    zipRefreshTargetId.value = null;
  }
}

function openOverviewDrawer(row: AdminProjectItem): void {
  overviewTarget.value = row;
  overviewVisible.value = true;
}

function openPromptGenerator(mode: 'create' | 'edit', targets: PromptGenTarget[]): void {
  promptGenMode.value = mode;
  promptGenTargets.value = [...targets];
  promptGenVisible.value = true;
}

function applyGeneratedPrompts(payload: ApplyGeneratedPromptsEvent): void {
  const targetForm = promptGenMode.value === 'edit' ? editForm : createForm;
  if (payload.systemPrompt !== undefined) {
    targetForm.systemPrompt = payload.systemPrompt;
  }
  if (payload.knowledgeNotes !== undefined) {
    targetForm.knowledgeNotes = payload.knowledgeNotes;
  }
  if (payload.quickPrompts !== undefined) {
    const incoming = payload.quickPrompts.map(item => quickPromptRow(item.title, item.prompt));
    if (payload.quickPromptMode === 'append') {
      const existing = targetForm.quickPromptRows.filter(r => r.title.trim() || r.prompt.trim());
      targetForm.quickPromptRows = [...existing, ...incoming].slice(0, 8);
    } else {
      targetForm.quickPromptRows = incoming.slice(0, 8);
    }
  }
  ElMessage.success('AI 生成的提示词已填入表单，请检查并点击保存');
}

async function handleDelete(row: AdminProjectItem): Promise<void> {
  const detail =
    row.sourceType === 'DIR'
      ? `确定删除工程「${row.name}」吗？仅解除平台注册，不会修改或删除宿主机目录文件；历史会话将变为只读保留且调用日志保留。`
      : `确定删除工程「${row.name}」吗？系统将清理受管存储中的源码副本，历史会话将变为只读可见且调用日志保留。`;

  try {
    await ElMessageBox.confirm(detail, '删除工程', {
      confirmButtonText: '确认删除',
      cancelButtonText: '取消',
      type: 'warning'
    });
    await deleteProjectApi(row.id);
    ElMessage.success(`已删除工程「${row.name}」`);
    await loadProjects();
  } catch (err) {
    if (err !== 'cancel' && err !== 'close') {
      ElMessage.error(extractErrorMessage(err, '删除工程失败'));
    }
  }
}

onMounted(() => {
  void loadInitial();
});

onUnmounted(() => {
  if (pollTimer !== null) {
    window.clearInterval(pollTimer);
    pollTimer = null;
  }
});
</script>

<style scoped>
.projects-page {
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

.name-block {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.name-cell {
  font-weight: 700;
}

.desc-text {
  margin: 0;
  font-size: 12px;
  color: var(--muted);
}

.policy-tags {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px;
  margin-top: 4px;
}

.source-cell {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.mono-sub {
  margin-top: 4px;
  font-family: var(--font-mono);
  font-size: 12px;
  color: var(--muted);
  word-break: break-all;
}

.status-col {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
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

.muted-text {
  color: var(--muted);
  font-size: 12.5px;
}

.field-hint {
  margin: 4px 0 0;
  color: var(--muted);
  font-size: 12px;
  line-height: 1.45;
}

.ai-assist-banner {
  margin-bottom: 14px;
  padding: 10px 12px;
  border: 1.5px solid var(--line);
  border-radius: 10px;
  background: var(--panel-alt);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}

.ai-assist-info {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  flex: 1 1 220px;
}

.ai-assist-title {
  font-size: 13px;
  font-weight: 800;
}

.field-label-row {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.submodule-switch {
  display: flex;
  align-items: flex-start;
  gap: 10px;
}

.cred-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}

.webhook-box {
  width: 100%;
  padding: 12px;
  border: 1.5px solid var(--line);
  border-radius: 10px;
  background: var(--panel-alt);
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.webhook-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.webhook-actions {
  display: flex;
  gap: 6px;
}

.webhook-url-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.webhook-secret-alert {
  padding: 10px;
  border-radius: 8px;
  border: 1.5px solid var(--line);
  background: var(--panel);
}

.webhook-secret-title {
  font-size: 12px;
  font-weight: 800;
  margin-bottom: 4px;
}

.zip-picker {
  width: 100%;
  padding: 12px;
  border: 2px dashed var(--line);
  border-radius: 10px;
  background: var(--panel-alt);
}

.hidden-file-input {
  display: none;
}

.form-error {
  margin: 0 0 8px;
  overflow-wrap: anywhere;
  text-align: start;
  color: var(--err-ink);
  font-size: 13px;
  font-weight: 700;
}

.overview-md {
  padding: 14px;
  border: 1.5px solid var(--line);
  border-radius: 10px;
  background: var(--panel-alt);
  font-size: 13.5px;
  line-height: 1.6;
  overflow-x: auto;
}

.overview-md :deep(pre) {
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--code-bg);
  border: 1px solid var(--line);
  font-family: var(--font-mono);
  font-size: 12px;
  overflow-x: auto;
}
</style>
