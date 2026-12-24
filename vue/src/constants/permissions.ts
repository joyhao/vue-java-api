/**
 * 功能权限编码，与后端 `Permissions` 常量、数据库 permission.code 一一对应。
 * 路由守卫和页面按钮都引用这里的常量，不要手写字符串。
 */
export const PERMISSION = {
  USER_LIST: 'user:list',
  USER_CREATE: 'user:create',
  USER_UPDATE: 'user:update',
  USER_DELETE: 'user:delete',
  USER_ASSIGN: 'user:assign',

  ROLE_LIST: 'role:list',
  ROLE_CREATE: 'role:create',
  ROLE_UPDATE: 'role:update',
  ROLE_DELETE: 'role:delete',
  ROLE_ASSIGN: 'role:assign',

  PERMISSION_LIST: 'permission:list',
  PERMISSION_CREATE: 'permission:create',
  PERMISSION_UPDATE: 'permission:update',
  PERMISSION_DELETE: 'permission:delete',

  VIDEO_LIST: 'video:list',
  VIDEO_SYNC: 'video:sync',
  WS_FILE_MANAGE: 'ws_file:manage',

  IMAGE_LIST: 'image:list',
  IMAGE_SYNC: 'image:sync',
} as const
