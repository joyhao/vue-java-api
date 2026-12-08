import request from './request'
import type { DeletedCount, PageParams, PageResult, Result } from './types'

export interface PermissionInput {
  name: string
  description: string | null
  status: 0 | 1
}

/** 新增时编码必填；编码创建后不可修改，所以修改时不传 */
export interface PermissionCreateInput extends PermissionInput {
  code: string
}

export interface Permission extends PermissionInput {
  /** 雪花 ID，按字符串处理避免精度丢失 */
  id: string
  code: string
  createdAt: string
  updatedAt: string
}

export interface PermissionQuery extends PageParams {
  /** 不传表示全部 */
  status?: 0 | 1
}

export const getPermissions = (params: PermissionQuery & { withCount?: boolean }) =>
  request
    .post<Result<PageResult<Permission>>>('/permissions/page', {
      pageIndex: params.pageNumber,
      pageSize: params.pageSize,
      keyword: params.keyword,
      status: params.status,
      withCount: params.withCount ?? true,
    })
    .then((response) => response.data.data)

/** 全部功能（含已停用的），用于勾选 */
export const getAllPermissions = () =>
  request.get<Result<Permission[]>>('/permissions/all').then((response) => response.data.data)

export const createPermission = (input: PermissionCreateInput) =>
  request.post<Result<Permission>>('/permissions', input).then((response) => response.data.data)

export const updatePermission = (id: string, input: PermissionInput) =>
  request
    .put<Result<Permission>>(`/permissions/${id}`, input)
    .then((response) => response.data.data)

export const deletePermission = (id: string) =>
  request.delete<Result<DeletedCount>>(`/permissions/${id}`).then((response) => response.data.data)

export const deletePermissions = (ids: string[]) =>
  request
    .post<Result<DeletedCount>>('/permissions/batch-delete', { ids })
    .then((response) => response.data.data)
