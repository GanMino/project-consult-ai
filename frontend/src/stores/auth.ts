import { computed, ref } from 'vue';
import { defineStore } from 'pinia';
import { fetchMeApi, loginApi, type UserProfile } from '@/api/auth';
import { getStoredToken, setStoredToken } from '@/api/http';

export const useAuthStore = defineStore('auth', () => {
  const token = ref<string | null>(getStoredToken());
  const user = ref<UserProfile | null>(null);
  const loaded = ref<boolean>(false);

  const isAuthenticated = computed(() => Boolean(token.value && user.value));
  const isAdmin = computed(() => user.value?.role === 'ADMIN');

  async function login(username: string, password: string): Promise<UserProfile> {
    const res = await loginApi(username, password);
    token.value = res.token;
    user.value = res.user;
    loaded.value = true;
    setStoredToken(res.token);
    return res.user;
  }

  async function fetchMe(): Promise<UserProfile | null> {
    if (!token.value) {
      user.value = null;
      loaded.value = true;
      return null;
    }
    try {
      const profile = await fetchMeApi();
      user.value = profile;
      loaded.value = true;
      return profile;
    } catch {
      logout();
      return null;
    }
  }

  function logout(): void {
    token.value = null;
    user.value = null;
    loaded.value = true;
    setStoredToken(null);
  }

  return {
    token,
    user,
    loaded,
    isAuthenticated,
    isAdmin,
    login,
    fetchMe,
    logout
  };
});
