import request from './request'
import type { Role } from './roles'

export interface UserInput {
  name: string
  avatarUrl: string | null
  email: string | null
  phone: string | null
  status: 0 | 1
}

export interface User extends UserInput {
  id: string
  /** 登录账号；后台新建时必填，创建后不可修改 */
  account: string
  createdAt: string
  updatedAt: string
  /** 用户分页接口返回的角色，含已停用的角色 */
  roles: Role[]
}

/** 新增用户：资料之外还要给出登录账号和初始密码，规则与自助注册一致 */
export interface UserCreateInput extends UserInput {
  account: string
  password: string
}

export interface UserPage {
  list: User[]
  /** 未请求统计时为 null */
  total: number | null
}

interface Result<T> {
  code: number
  message: string
  data: T
  timestamp: number
}

export const getUser = (id: string) =>
  request.get<Result<User>>(`/users/${id}`).then((response) => response.data.data)

export const getUsers = (params: {
  pageNumber: number
  pageSize: number
  keyword: string
  /** 为 false 时不统计总数，响应的 total 为 null；仅用于总数已知的翻页 */
  withCount?: boolean
}) =>
  request
    .post<Result<UserPage>>('/users/page', {
      pageIndex: params.pageNumber,
      pageSize: params.pageSize,
      keyword: params.keyword,
      withCount: params.withCount ?? true,
    })
    .then((response) => response.data.data)
/** 修改资料不涉及账号和密码 */
export const createUser = (input: UserCreateInput) =>
  request.post<Result<User>>('/users', input).then((response) => response.data.data)
export const updateUser = (id: string, input: UserInput) =>
  request.put<Result<User>>(`/users/${id}`, input).then((response) => response.data.data)
export const deleteUser = (id: string) =>
  request
    .delete<Result<{ deletedCount: number }>>(`/users/${id}`)
    .then((response) => response.data.data)
export const deleteUsers = (ids: string[]) =>
  request
    .post<Result<{ deletedCount: number }>>('/users/batch-delete', { ids })
    .then((response) => response.data.data)
export const deleteAllUsers = (confirmation: string) =>
  request
    .post<Result<{ deletedCount: number }>>('/users/delete-all', { confirmation })
    .then((response) => response.data.data)
/** 用户当前的角色（含已停用的） */
export const getUserRoles = (id: string) =>
  request.get<Result<Role[]>>(`/users/${id}/roles`).then((response) => response.data.data)
/** 传入完整的角色 ID 列表（不是增量），空数组表示清空；成功后该用户需要重新登录 */
export const assignUserRoles = (id: string, roleIds: string[]) =>
  request
    .put<Result<Role[]>>(`/users/${id}/roles`, { roleIds })
    .then((response) => response.data.data)
