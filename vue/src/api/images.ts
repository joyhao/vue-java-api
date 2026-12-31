import request from './request'
import type { PageParams, PageResult, Result } from './types'

export interface ImageItem {
  id: string
  name: string
  /** 相对图片根目录的路径 */
  relativePath: string
  /** 图片文件的绝对路径 */
  absolutePath: string
  /** 文件大小（字节） */
  size: number
  /** 像素宽度；读不出图片头时为 null */
  width: number | null
  /** 像素高度；读不出图片头时为 null */
  height: number | null
  /** 缩略图地址 */
  thumbnailUrl: string
  /** 原图地址，由后端接口返回 */
  contentUrl: string
  /** Nginx 静态托管的原图地址；后端未配置时为 null，此时使用 contentUrl */
  publicUrl: string | null
}

export interface ImageSyncResult {
  scanned: number
  inserted: number
  updated: number
  removed: number
  total: number
}

export const getImages = (
  params: PageParams & {
    /** 为 false 时不统计总数，响应的 total 为 null；仅用于总数已知的翻页 */
    withCount?: boolean
  },
) =>
  request
    .post<Result<PageResult<ImageItem>>>('/images/page', {
      pageIndex: params.pageNumber,
      pageSize: params.pageSize,
      keyword: params.keyword,
      withCount: params.withCount ?? true,
    })
    .then((response) => response.data.data)

/** 一次同步的进度：进行中、已完成、失败 */
export interface ImageSyncState {
  /** 本次同步的编号 */
  id: string
  status: 'RUNNING' | 'DONE' | 'FAILED'
  /** 仅 status 为 DONE 时有值 */
  result?: ImageSyncResult | null
  /** 仅 status 为 FAILED 时有值，是可以直接展示给使用者的原因 */
  message?: string | null
}

/** 发起一次同步。接口立即返回本次同步的编号，不等待扫描结束；结果通过 getImageSyncState 查询 */
export const syncImages = () =>
  request.post<Result<string>>('/images/sync').then((response) => response.data.data)

/** 查询最近一次同步的状态；服务启动后还没有同步过时返回 null */
export const getImageSyncState = () =>
  request.get<Result<ImageSyncState | null>>('/images/sync/status').then((response) => response.data.data)

/**
 * 在同步进行期间每隔一段时间查询一次状态，同步结束后把结果交给 onState，然后停止查询。
 * 平时页面不会发起与同步有关的请求。查询失败时以 null 调用 onState。
 * 返回停止查询的函数，页面卸载时调用。
 */
export function watchImageSync(onState: (state: ImageSyncState | null) => void, intervalMs = 2000) {
  let stopped = false
  let timer: ReturnType<typeof setTimeout> | undefined

  async function check() {
    try {
      const state = await getImageSyncState()
      if (stopped) return
      if (state?.status === 'RUNNING') {
        timer = setTimeout(check, intervalMs)
      } else {
        onState(state ?? null)
      }
    } catch {
      if (!stopped) onState(null)
    }
  }

  void check()
  return () => {
    stopped = true
    clearTimeout(timer)
  }
}
