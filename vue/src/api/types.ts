/** 后端统一响应格式：Result<T> */
export interface Result<T> {
  code: number
  message: string
  data: T
  timestamp: number
}

export interface PageParams {
  /** 从 1 开始 */
  pageNumber: number
  pageSize: number
  keyword: string
}

export interface PageResult<T> {
  list: T[]
  /** 未请求统计时为 null */
  total: number | null
}

export interface DeletedCount {
  deletedCount: number
}
