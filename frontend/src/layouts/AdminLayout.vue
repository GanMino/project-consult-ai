<template>
  <div class="admin-shell">
    <aside class="admin-sidebar">
      <div class="admin-brand">
        <span class="sk-title brand-title">管理后台</span>
        <span class="brand-sub">ADMIN CONSOLE</span>
      </div>

      <nav class="admin-nav">
        <router-link to="/admin/models" class="nav-link" active-class="is-active">
          模型配置
        </router-link>
        <router-link to="/admin/projects" class="nav-link" active-class="is-active">
          工程管理
        </router-link>
        <router-link to="/admin/users" class="nav-link" active-class="is-active">
          用户管理
        </router-link>
        <router-link to="/admin/logs" class="nav-link" active-class="is-active">
          调用日志
        </router-link>
      </nav>

      <div class="admin-user-bar">
        <span class="admin-username">{{ authStore.user?.username ?? '-' }}</span>
        <div class="admin-user-actions">
          <el-button link size="small" @click="pwdDialogOpen = true">改密</el-button>
          <el-button link size="small" type="danger" @click="handleLogout">退出</el-button>
        </div>
      </div>

      <footer class="admin-footer">
        <button
          type="button"
          class="sk-icon-btn"
          :aria-label="uiStore.theme === 'light' ? '切换到暗色主题' : '切换到亮色主题'"
          @click="uiStore.toggleTheme()"
        >
          {{ uiStore.theme === 'light' ? '🌙' : '☀️' }}
        </button>
        <button
          type="button"
          class="sk-icon-btn"
          :aria-label="uiStore.vfxEnabled ? '关闭 Sakuga 特效' : '开启 Sakuga 特效'"
          @click="uiStore.toggleVfx()"
        >
          {{ uiStore.vfxEnabled ? '✦' : '✧' }}
        </button>
        <el-button size="small" @click="router.push('/chat')">返回问答</el-button>
      </footer>
    </aside>

    <main class="admin-content">
      <router-view />
    </main>

    <ChangePasswordDialog v-model="pwdDialogOpen" />
  </div>
</template>

<script setup lang="ts">
import { ref } from 'vue';
import { useRouter } from 'vue-router';
import ChangePasswordDialog from '@/components/ChangePasswordDialog.vue';
import { useAuthStore } from '@/stores/auth';
import { useUiStore } from '@/stores/ui';

const uiStore = useUiStore();
const authStore = useAuthStore();
const router = useRouter();
const pwdDialogOpen = ref(false);

async function handleLogout(): Promise<void> {
  authStore.logout();
  await router.push('/login');
}
</script>

<style scoped>
.admin-shell {
  display: flex;
  height: 100vh;
  width: 100%;
  overflow: hidden;
}

.admin-sidebar {
  width: 220px;
  flex: 0 0 220px;
  background: var(--panel);
  border-right: var(--sk-bw-sm) solid var(--sk-ink);
  box-shadow: 4px 0 0 var(--sk-soft);
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.admin-brand {
  padding: 18px 16px;
  border-bottom: 2px solid var(--line);
  display: flex;
  flex-direction: column;
}

.brand-title {
  font-size: 18px;
}

.brand-sub {
  font-size: 10px;
  font-weight: 800;
  letter-spacing: 1px;
  color: var(--sk-acc);
  margin-top: 2px;
}

.admin-nav {
  flex: 1;
  padding: 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  overflow-y: auto;
}

.nav-link {
  display: block;
  padding: 9px 12px;
  border-radius: 11px;
  border: 2px solid transparent;
  text-decoration: none;
  color: var(--sk-ink);
  font-weight: 700;
  transition: transform 0.14s var(--sk-ease), background 0.14s, border-color 0.14s;
}

.nav-link:hover {
  background: var(--panel-alt);
  border-color: var(--sk-soft);
  transform: translateX(2px);
}

.nav-link.is-active {
  background: var(--sk-pri);
  color: var(--sk-on-pri);
  border-color: var(--sk-ink);
  box-shadow: 3px 3px 0 var(--sk-soft);
}

.admin-user-bar {
  padding: 10px 12px;
  border-top: 2px solid var(--line);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}

.admin-username {
  font-size: 13px;
  font-weight: 700;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.admin-user-actions {
  display: flex;
  align-items: center;
  gap: 2px;
}

.admin-footer {
  padding: 12px;
  border-top: 2px solid var(--line);
  background: var(--panel-alt);
  display: flex;
  align-items: center;
  gap: 8px;
}

.admin-footer :last-child {
  margin-left: auto;
}

.admin-content {
  flex: 1;
  min-width: 0;
  min-height: 0;
  overflow-y: auto;
  padding: 24px;
}
</style>
