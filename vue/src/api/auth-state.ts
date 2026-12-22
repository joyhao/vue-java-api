import { shallowRef } from 'vue'

/** 超级管理员角色编码：拥有全部权限，不依赖 permissions 列表 */
export const SUPER_ADMIN_ROLE = 'super_admin'

export interface LoginUser {
  account: string
  name: string
  clientType: 'WEB' | 'APP'
  /** 启用中的角色编码 */
  roles: string[]
  /** 实际拥有的权限编码，例如 user:list */
  permissions: string[]
}

export const currentUser = shallowRef<LoginUser | null>(null)

const INTERACTIVE_LOGIN = 'joykit:interactive-login'

export function markInteractiveLogin() {
  if (currentUser.value) sessionStorage.setItem(INTERACTIVE_LOGIN, currentUser.value.account)
}

export function hasInteractiveLogin() {
  return !!currentUser.value && sessionStorage.getItem(INTERACTIVE_LOGIN) === currentUser.value.account
}

export function clearInteractiveLogin() {
  sessionStorage.removeItem(INTERACTIVE_LOGIN)
}

/**
 * 前端是否显示某个菜单或按钮。只影响展示：后端对每个接口都会再校验一次，
 * 这里返回 false 时用户仍然可以直接调接口，但会被后端以 403 拒绝。
 */
export function hasPermission(code: string): boolean {
  const user = currentUser.value
  if (!user) return false
  return user.roles.includes(SUPER_ADMIN_ROLE) || user.permissions.includes(code)
}

export function isSuperAdmin(): boolean {
  return currentUser.value?.roles.includes(SUPER_ADMIN_ROLE) ?? false
}
