<template>
  <div class="login-page">
    <div class="login-top-actions">
      <button
        type="button"
        class="sk-icon-btn"
        :aria-label="uiStore.theme === 'light' ? '切换到暗色主题' : '切换到亮色主题'"
        :title="uiStore.theme === 'light' ? '切换到暗色主题' : '切换到亮色主题'"
        @click="uiStore.toggleTheme()"
      >
        {{ uiStore.theme === 'light' ? '🌙' : '☀️' }}
      </button>
    </div>

    <main class="login-card sk-panel">
      <header class="login-brand">
        <div class="brand-badge sk-title">AI</div>
        <div>
          <h1 class="sk-title brand-name">项目咨询 AI</h1>
          <p class="brand-sub">SAKUGA CODE WORKBENCH</p>
        </div>
      </header>

      <el-form label-position="top" @submit.prevent="handleLogin($event)">
        <el-form-item label="用户名">
          <el-input v-model="username" placeholder="请输入用户名" autocomplete="username" />
        </el-form-item>
        <el-form-item label="密码">
          <el-input
            v-model="password"
            type="password"
            show-password
            placeholder="请输入密码"
            autocomplete="current-password"
            @keyup.enter="handleLogin()"
          />
        </el-form-item>
        <p v-if="errorMsg" class="login-error">{{ errorMsg }}</p>
        <el-button
          type="primary"
          native-type="submit"
          class="login-submit"
          :loading="submitting"
        >
          登录工作台
        </el-button>
      </el-form>
    </main>
  </div>
</template>

<script setup lang="ts">
import { ref } from 'vue';
import { useRouter } from 'vue-router';
import { extractErrorMessage } from '@/api/http';
import { useAuthStore } from '@/stores/auth';
import { useUiStore } from '@/stores/ui';
import { sakugaFx } from '@/utils/sakuga-fx';

const uiStore = useUiStore();
const authStore = useAuthStore();
const router = useRouter();

const username = ref('');
const password = ref('');
const errorMsg = ref('');
const submitting = ref(false);

async function handleLogin(event?: Event): Promise<void> {
  errorMsg.value = '';
  if (!username.value.trim() || !password.value) {
    errorMsg.value = '请输入用户名和密码';
    return;
  }
  submitting.value = true;
  try {
    const profile = await authStore.login(username.value.trim(), password.value);
    const submitBtn = (event?.target as HTMLFormElement | undefined)?.querySelector(
      '.login-submit'
    ) as HTMLElement | null;
    sakugaFx.burstAt(submitBtn);
    await router.push(profile.role === 'ADMIN' ? '/admin/models' : '/chat');
  } catch (err) {
    errorMsg.value = extractErrorMessage(err, '登录失败');
  } finally {
    submitting.value = false;
  }
}
</script>

<style scoped>
.login-page {
  min-height: 100vh;
  display: grid;
  place-items: center;
  padding: 24px;
  position: relative;
}

.login-top-actions {
  position: fixed;
  top: 20px;
  right: 20px;
}

.login-card {
  width: 100%;
  max-width: 400px;
  padding: 28px 26px;
}

.login-brand {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 22px;
  padding-bottom: 16px;
  border-bottom: 2px solid var(--line);
}

.brand-badge {
  width: 42px;
  height: 42px;
  display: grid;
  place-items: center;
  background: var(--sk-pri);
  color: var(--sk-on-pri);
  border: var(--sk-bw-sm) solid var(--sk-ink);
  border-radius: 12px;
  box-shadow: 3px 3px 0 var(--sk-soft);
  font-size: 16px;
}

.brand-name {
  margin: 0;
  font-size: 20px;
  line-height: 1.2;
}

.brand-sub {
  margin: 2px 0 0;
  font-size: 11px;
  font-weight: 800;
  letter-spacing: 1.1px;
  color: var(--sk-acc);
}

.login-error {
  margin: 0 0 10px;
  color: var(--err-ink);
  font-size: 13px;
  font-weight: 700;
}

.login-submit {
  width: 100%;
  margin-top: 6px;
  height: 40px;
}
</style>
