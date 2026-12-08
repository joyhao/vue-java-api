import request from './request'
import type { DeletedCount, PageParams, PageResult, Result } from './types'

export interface RoleInput {
  name: string
  description: string | null
  status: 0 | 1
}

/** 新增时编码必填；编码创建后不可修改，所以修改时不传 */
export interface RoleCreateInput extends RoleInput {
  code: string
}

export interface Role extends RoleInput {
  /** 雪花 ID，按字符串处理避免精度丢失 */
  id: string
  code: string
  createdAt: string
  updatedAt: string
}

export interface RoleQuery extends PageParams {
  /** 不传表示全部 */
  status?: 0 | 1
}

export const getRoles = (params: RoleQuery & { withCount?: boolean }) =>
  request
    .post<Result<PageResult<Role>>>('/roles/page', {
      pageIndex: params.pageNumber,
      pageSize: params.pageSize,
      keyword: params.keyword,
      status: params.status,
      withCount: params.withCount ?? true,
    })
    .then((response) => response.data.data)

/** 全部角色（含已停用的），用于勾选 */
export const getAllRoles = () =>
  request.get<Result<Role[]>>('/roles/all').then((response) => response.data.data)

/** 角色当前拥有的功能 ID；超级管理员角色返回全部功能 */
export const getRolePermissions = (id: string) =>
  request.get<Result<string[]>>(`/roles/${id}/permissions`).then((response) => response.data.data)

/** 传入完整的功能 ID 列表（不是增量），空数组表示清空 */
export const assignRolePermissions = (id: string, permissionIds: string[]) =>
  request
    .put<Result<string[]>>(`/roles/${id}/permissions`, { permissionIds })
    .then((response) => response.data.data)

export const createRole = (input: RoleCreateInput) =>
  request.post<Result<Role>>('/roles', input).then((response) => response.data.data)

export const updateRole = (id: string, input: RoleInput) =>
  request.put<Result<Role>>(`/roles/${id}`, input).then((response) => response.data.data)

export const deleteRole = (id: string) =>
  request.delete<Result<DeletedCount>>(`/roles/${id}`).then((response) => response.data.data)

export const deleteRoles = (ids: string[]) =>
  request
    .post<Result<DeletedCount>>('/roles/batch-delete', { ids })
    .then((response) => response.data.data)
