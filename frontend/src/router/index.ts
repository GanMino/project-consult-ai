import { createRouter, createWebHistory, type Router } from 'vue-router';
import { useAuthStore } from '@/stores/auth';
import { registerUnauthorizedHandler } from '@/api/http';

export function setupRouterGuards(router: Router): void {
  registerUnauthorizedHandler(() => {
    const authStore = useAuthStore();
    authStore.logout();
    if (router.currentRoute.value.path !== '/login') {
      void router.push('/login');
    }
  });

  router.beforeEach(async (to) => {
    const authStore = useAuthStore();

    if (authStore.token && !authStore.loaded) {
      await authStore.fetchMe();
    }

    if (to.path === '/login') {
      if (authStore.isAuthenticated) {
        return authStore.isAdmin ? '/admin/models' : '/chat';
      }
      return true;
    }

    if (!authStore.isAuthenticated) {
      return '/login';
    }

    if (to.meta.requiresAdmin && !authStore.isAdmin) {
      return '/chat';
    }

    return true;
  });
}

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', redirect: '/chat' },
    {
      path: '/login',
      name: 'login',
      component: () => import('@/views/LoginView.vue')
    },
    {
      path: '/chat',
      name: 'chat',
      meta: { requiresAuth: true },
      component: () => import('@/layouts/ChatLayout.vue')
    },
    {
      path: '/admin',
      meta: { requiresAuth: true, requiresAdmin: true },
      component: () => import('@/layouts/AdminLayout.vue'),
      redirect: '/admin/models',
      children: [
        {
          path: 'models',
          name: 'admin-models',
          component: () => import('@/views/admin/ModelsView.vue')
        },
        {
          path: 'projects',
          name: 'admin-projects',
          component: () => import('@/views/admin/ProjectsView.vue')
        },
        {
          path: 'users',
          name: 'admin-users',
          component: () => import('@/views/admin/UsersView.vue')
        },
        {
          path: 'logs',
          name: 'admin-logs',
          component: () => import('@/views/admin/LogsView.vue')
        }
      ]
    }
  ]
});

setupRouterGuards(router);

export default router;
