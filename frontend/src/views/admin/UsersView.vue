<template>
  <section class="users-page">
    <header class="page-header">
      <div>
        <h1 class="sk-title page-title">用户管理</h1>
        <p class="page-sub">由管理员统一创建并维护平台访问账号（禁用或改密后旧令牌立即失效）</p>
      </div>
      <el-button type="primary" @click="openCreate">+ 新建用户</el-button>
    </header>

    <div class="sk-table-wrap">
      <el-table v-loading="loading" :data="users" style="width: 100%">
        <template #empty>
          <div class="empty-state">
            <p>暂无用户数据</p>
            <el-button type="primary" size="small" @click="openCreate">创建第一个用户</el-button>
          </div>
        </template>

        <el-table-column prop="username" label="用户名" min-width="150">
          <template #default="{ row }">
            <span class="username-cell">{{ row.username }}</span>
            <span v-if="row.id === authStore.user?.id" class="sk-badge is-running self-tag">当前</span>
          </template>
        </el-table-column>

        <el-table-column prop="role" label="角色" width="120">
          <template #default="{ row }">
            <span :class="['sk-badge', row.role === 'ADMIN' ? 'is-warn' : 'is-muted']">
              {{ row.role }}
            </span>
          </template>
        </el-table-column>

        <el-table-column prop="status" label="状态" width="120">
          <template #default="{ row }">
            <span :class="['sk-badge', row.status === 'ACTIVE' ? 'is-ok' : 'is-danger']">
              {{ row.status === 'ACTIVE' ? '启用' : '已禁用' }}
            </span>
          </template>
        </el-table-column>

        <el-table-column prop="createdAt" label="创建时间" min-width="180">
          <template #default="{ row }">
            <span class="tabular-nums">{{ formatTime(row.createdAt) }}</span>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="210" fixed="right">
          <template #default="{ row }">
            <el-button
              size="small"
              :type="row.status === 'ACTIVE' ? 'danger' : 'success'"
              plain
              :disabled="row.status === 'ACTIVE' && row.id === authStore.user?.id"
              @click="handleToggleStatus(row)"
            >
              {{ row.status === 'ACTIVE' ? '禁用' : '启用' }}
            </el-button>
            <el-button size="small" @click="openResetPassword(row)">重置密码</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog v-model="createVisible" title="新建用户" width="420px">
      <el-form label-position="top" @submit.prevent="submitCreate">
        <el-form-item label="用户名">
          <el-input v-model="createForm.username" placeholder="2–64 位，全局唯一" />
        </el-form-item>
        <el-form-item label="初始密码">
          <el-input
            v-model="createForm.password"
            type="password"
            show-password
            placeholder="至少 6 位"
          />
        </el-form-item>
        <el-form-item label="角色">
          <el-select v-model="createForm.role" style="width: 100%">
            <el-option label="普通用户 (USER)" value="USER" />
            <el-option label="管理员 (ADMIN)" value="ADMIN" />
          </el-select>
        </el-form-item>
        <p v-if="createError" class="form-error">{{ createError }}</p>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitCreate">创建</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="resetVisible" :title="`重置密码 · ${resetTarget?.username ?? ''}`" width="400px">
      <el-form label-position="top" @submit.prevent="submitReset">
        <el-form-item label="新密码">
          <el-input
            v-model="resetPasswordVal"
            type="password"
            show-password
            placeholder="至少 6 位（重置后原密码与旧令牌立即失效）"
          />
        </el-form-item>
        <p v-if="resetError" class="form-error">{{ resetError }}</p>
      </el-form>
      <template #footer>
        <el-button @click="resetVisible = false">取消</el-button>
        <el-button type="danger" :loading="saving" @click="submitReset">确认重置</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import type { UserProfile, UserRole } from '@/api/auth';
import { extractErrorMessage } from '@/api/http';
import {
  createUserApi,
  listUsersApi,
  resetUserPasswordApi,
  updateUserStatusApi
} from '@/api/users';
import { useAuthStore } from '@/stores/auth';
import { sakugaFx } from '@/utils/sakuga-fx';

const authStore = useAuthStore();
const users = ref<UserProfile[]>([]);
const loading = ref(false);
const saving = ref(false);

const createVisible = ref(false);
const createError = ref('');
const createForm = reactive<{ username: string; password: string; role: UserRole }>({
  username: '',
  password: '',
  role: 'USER'
});

const resetVisible = ref(false);
const resetError = ref('');
const resetTarget = ref<UserProfile | null>(null);
const resetPasswordVal = ref('');

function formatTime(iso: string): string {
  return iso ? new Date(iso).toLocaleString('zh-CN', { hour12: false }) : '-';
}

async function loadUsers(): Promise<void> {
  loading.value = true;
  try {
    users.value = await listUsersApi();
  } catch (err) {
    ElMessage.error(extractErrorMessage(err, '加载用户列表失败'));
  } finally {
    loading.value = false;
  }
}

function openCreate(): void {
  createForm.username = '';
  createForm.password = '';
  createForm.role = 'USER';
  createError.value = '';
  createVisible.value = true;
}

async function submitCreate(event?: MouseEvent): Promise<void> {
  createError.value = '';
  if (!createForm.username.trim() || createForm.password.length < 6) {
    createError.value = '请填写合法用户名且初始密码不少于 6 位';
    return;
  }
  saving.value = true;
  try {
    await createUserApi({
      username: createForm.username.trim(),
      password: createForm.password,
      role: createForm.role
    });
    if (event?.currentTarget instanceof HTMLElement) {
      sakugaFx.kiraAt(event.currentTarget);
    }
    ElMessage.success('用户已创建');
    createVisible.value = false;
    await loadUsers();
  } catch (err) {
    createError.value = extractErrorMessage(err, '创建用户失败');
  } finally {
    saving.value = false;
  }
}

async function handleToggleStatus(row: UserProfile): Promise<void> {
  const nextStatus = row.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE';
  const actionLabel = nextStatus === 'DISABLED' ? '禁用' : '启用';
  const detail =
    nextStatus === 'DISABLED'
      ? `确定禁用用户「${row.username}」吗？禁用后该用户已登录的令牌将立即失效。`
      : `确定重新启用用户「${row.username}」吗？`;

  try {
    await ElMessageBox.confirm(detail, `${actionLabel}用户`, {
      confirmButtonText: `确认${actionLabel}`,
      cancelButtonText: '取消',
      type: nextStatus === 'DISABLED' ? 'warning' : 'info'
    });
    await updateUserStatusApi(row.id, nextStatus);
    ElMessage.success(`已${actionLabel}用户 ${row.username}`);
    await loadUsers();
  } catch (err) {
    if (err !== 'cancel' && err !== 'close') {
      ElMessage.error(extractErrorMessage(err, `${actionLabel}失败`));
    }
  }
}

function openResetPassword(row: UserProfile): void {
  resetTarget.value = row;
  resetPasswordVal.value = '';
  resetError.value = '';
  resetVisible.value = true;
}

async function submitReset(): Promise<void> {
  resetError.value = '';
  if (!resetTarget.value || resetPasswordVal.value.length < 6) {
    resetError.value = '新密码长度不能少于 6 位';
    return;
  }
  saving.value = true;
  try {
    await resetUserPasswordApi(resetTarget.value.id, resetPasswordVal.value);
    ElMessage.success(`已重置 ${resetTarget.value.username} 的密码`);
    resetVisible.value = false;
  } catch (err) {
    resetError.value = extractErrorMessage(err, '重置密码失败');
  } finally {
    saving.value = false;
  }
}

onMounted(loadUsers);
</script>

<style scoped>
.users-page {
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

.username-cell {
  font-weight: 700;
}

.self-tag {
  margin-left: 8px;
}

.empty-state {
  padding: 28px 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  color: var(--muted);
}

.form-error {
  margin: 4px 0 0;
  color: var(--err-ink);
  font-size: 13px;
  font-weight: 700;
}
</style>
