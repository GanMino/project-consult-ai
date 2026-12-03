import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createPinia, setActivePinia } from 'pinia';
import { createMemoryHistory, createRouter } from 'vue-router';
import { defineComponent } from 'vue';
import { setupRouterGuards } from './index';
import { useAuthStore } from '@/stores/auth';

const Dummy = defineComponent({ template: '<div />' });

function makeTestRouter() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/login', component: Dummy },
      { path: '/chat', component: Dummy, meta: { requiresAuth: true } },
      {
        path: '/admin/users',
        component: Dummy,
        meta: { requiresAuth: true, requiresAdmin: true }
      },
      {
        path: '/admin/models',
        component: Dummy,
        meta: { requiresAuth: true, requiresAdmin: true }
      }
    ]
  });
  setupRouterGuards(router);
  return router;
}

describe('router auth guards', () => {
  beforeEach(() => {
    localStorage.clear();
    setActivePinia(createPinia());
    vi.clearAllMocks();
  });

  it('redirects unauthenticated users to /login', async () => {
    const router = makeTestRouter();
    await router.push('/chat');
    expect(router.currentRoute.value.path).toBe('/login');
  });

  it('redirects USER role away from /admin/users to /chat', async () => {
    const store = useAuthStore();
    store.token = 't-user';
    store.user = {
      id: 'u2',
      username: 'dev',
      role: 'USER',
      status: 'ACTIVE',
      createdAt: '2026-12-02T00:00:00Z'
    };
    store.loaded = true;

    const router = makeTestRouter();
    await router.push('/admin/users');
    expect(router.currentRoute.value.path).toBe('/chat');
  });

  it('allows ADMIN role to access /admin/users', async () => {
    const store = useAuthStore();
    store.token = 't-admin';
    store.user = {
      id: 'u1',
      username: 'admin',
      role: 'ADMIN',
      status: 'ACTIVE',
      createdAt: '2026-12-02T00:00:00Z'
    };
    store.loaded = true;

    const router = makeTestRouter();
    await router.push('/admin/users');
    expect(router.currentRoute.value.path).toBe('/admin/users');
  });
});
