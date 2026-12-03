import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createPinia, setActivePinia } from 'pinia';
import { useAuthStore } from './auth';
import * as authApi from '@/api/auth';

vi.mock('@/api/auth', () => ({
  loginApi: vi.fn(),
  fetchMeApi: vi.fn(),
  changePasswordApi: vi.fn()
}));

describe('useAuthStore', () => {
  beforeEach(() => {
    localStorage.clear();
    setActivePinia(createPinia());
    vi.clearAllMocks();
  });

  it('persists token on login and identifies ADMIN role', async () => {
    vi.mocked(authApi.loginApi).mockResolvedValue({
      token: 'jwt-123',
      user: {
        id: 'u1',
        username: 'admin',
        role: 'ADMIN',
        status: 'ACTIVE',
        createdAt: '2026-12-02T00:00:00Z'
      }
    });

    const store = useAuthStore();
    await store.login('admin', 'secret');

    expect(store.isAuthenticated).toBe(true);
    expect(store.isAdmin).toBe(true);
    expect(localStorage.getItem('consult-ai.token')).toBe('jwt-123');
  });

  it('clears state and token on logout or fetchMe failure', async () => {
    localStorage.setItem('consult-ai.token', 'stale-token');
    vi.mocked(authApi.fetchMeApi).mockRejectedValue(new Error('401'));

    const store = useAuthStore();
    const res = await store.fetchMe();

    expect(res).toBeNull();
    expect(store.isAuthenticated).toBe(false);
    expect(store.token).toBeNull();
    expect(localStorage.getItem('consult-ai.token')).toBeNull();
  });
});
