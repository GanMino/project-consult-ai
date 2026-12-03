<template>
  <el-dialog
    :model-value="modelValue"
    title="修改自身密码"
    width="420px"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <el-form label-position="top" @submit.prevent="submit">
      <el-form-item label="当前密码">
        <el-input
          v-model="oldPassword"
          type="password"
          show-password
          placeholder="请输入原密码"
          autocomplete="current-password"
        />
      </el-form-item>
      <el-form-item label="新密码">
        <el-input
          v-model="newPassword"
          type="password"
          show-password
          placeholder="至少 6 位"
          autocomplete="new-password"
        />
      </el-form-item>
      <el-form-item label="确认新密码">
        <el-input
          v-model="confirmPassword"
          type="password"
          show-password
          placeholder="再次输入新密码"
          autocomplete="new-password"
        />
      </el-form-item>
      <p v-if="errorMsg" class="dialog-error">{{ errorMsg }}</p>
    </el-form>

    <template #footer>
      <el-button @click="emit('update:modelValue', false)">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="submit">确认修改</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import { changePasswordApi } from '@/api/auth';
import { extractErrorMessage } from '@/api/http';
import { useAuthStore } from '@/stores/auth';

const props = defineProps<{ modelValue: boolean }>();
const emit = defineEmits<{ (e: 'update:modelValue', val: boolean): void }>();

const router = useRouter();
const authStore = useAuthStore();

const oldPassword = ref('');
const newPassword = ref('');
const confirmPassword = ref('');
const errorMsg = ref('');
const submitting = ref(false);

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      oldPassword.value = '';
      newPassword.value = '';
      confirmPassword.value = '';
      errorMsg.value = '';
    }
  }
);

async function submit(): Promise<void> {
  errorMsg.value = '';
  if (!oldPassword.value || newPassword.value.length < 6) {
    errorMsg.value = '请填写原密码且新密码不少于 6 位';
    return;
  }
  if (newPassword.value !== confirmPassword.value) {
    errorMsg.value = '两次输入的新密码不一致';
    return;
  }

  submitting.value = true;
  try {
    await changePasswordApi(oldPassword.value, newPassword.value);
    ElMessage.success('密码已修改，请使用新密码重新登录');
    emit('update:modelValue', false);
    authStore.logout();
    await router.push('/login');
  } catch (err) {
    errorMsg.value = extractErrorMessage(err, '修改密码失败');
  } finally {
    submitting.value = false;
  }
}
</script>

<style scoped>
.dialog-error {
  margin: 4px 0 0;
  color: var(--err-ink);
  font-size: 13px;
  font-weight: 700;
}
</style>
