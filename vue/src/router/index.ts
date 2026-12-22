import { createRouter, createWebHistory } from 'vue-router'
import { ensureCurrentUser } from '@/api/auth'
import { hasPermission } from '@/api/auth-state'
import { PERMISSION } from '@/constants/permissions'

declare module 'vue-router' {
  interface RouteMeta {
    /** 进入这个页面所需的功能权限；不填表示登录即可 */
    permission?: string
  }
}

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes: [
    { path: '/', name: 'home', component: () => import('@/views/HomeView.vue') },
    { path: '/login', name: 'login', component: () => import('@/views/LoginView.vue') },
    { path: '/register', name: 'register', component: () => import('@/views/LoginView.vue') },
    {
      path: '/users',
      name: 'users',
      component: () => import('@/views/UsersView.vue'),
      meta: { permission: PERMISSION.USER_LIST },
    },
    {
      path: '/roles',
      name: 'roles',
      component: () => import('@/views/RolesView.vue'),
      meta: { permission: PERMISSION.ROLE_LIST },
    },
    {
      path: '/permissions',
      name: 'permissions',
      component: () => import('@/views/PermissionsView.vue'),
      meta: { permission: PERMISSION.PERMISSION_LIST },
    },
    {
      path: '/uploads',
      name: 'uploads',
      component: () => import('@/views/UploadsView.vue'),
      meta: { permission: PERMISSION.FILE_MANAGE },
    },
    {
      path: '/ws-uploads',
      name: 'ws-uploads',
      component: () => import('@/views/WsUploadsView.vue'),
      meta: { permission: PERMISSION.WS_FILE_MANAGE },
    },
    {
      path: '/videos',
      name: 'videos',
      component: () => import('@/views/VideosView.vue'),
      meta: { permission: PERMISSION.VIDEO_LIST },
    },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})

router.beforeEach(async (to) => {
  if (to.name === 'login' || to.name === 'register') return true
  try {
    await ensureCurrentUser()
  } catch {
    return { name: 'login', query: { redirect: to.fullPath } }
  }
  // 这里只是把没有权限的入口挡在门外；真正的校验在后端，直接调接口仍会被 403 拒绝
  if (to.meta.permission && !hasPermission(to.meta.permission)) {
    return { name: 'home', query: { denied: to.meta.permission }, replace: true }
  }
  return true
})

export default router
