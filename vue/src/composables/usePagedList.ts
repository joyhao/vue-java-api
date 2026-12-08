import { ref, shallowRef } from 'vue'
import { getErrorMessage } from '@/api/errors'
import type { PageParams, PageResult } from '@/api/types'

/**
 * 管理页面共用的分页加载：请求序号丢弃过期响应，纯翻页不重复统计总数。
 *
 * @param fetchPage 取一页数据；withCount 为 false 时服务端不统计总数
 * @param query     查询条件（reactive 对象），翻页时由本函数回写 pageNumber
 */
export function usePagedList<T>(
  fetchPage: (params: PageParams, withCount: boolean) => Promise<PageResult<T>>,
  query: PageParams,
) {
  const rows = shallowRef<T[]>([])
  const total = ref(0)
  const loading = ref(false)
  const error = ref('')
  let requestSeq = 0

  async function load(withCount = true) {
    const seq = ++requestSeq
    loading.value = true
    error.value = ''
    try {
      let page = await fetchPage(query, withCount)
      if (seq !== requestSeq) return
      if (withCount) {
        // 删除最后一页的最后一条后会落到空页，退回最后一页
        const lastPage = Math.max(1, Math.ceil((page.total ?? 0) / query.pageSize))
        if (query.pageNumber > lastPage) {
          query.pageNumber = lastPage
          page = await fetchPage(query, withCount)
          if (seq !== requestSeq) return
        }
        if (page.total === null) throw new Error('分页响应缺少总数')
        total.value = page.total
      }
      rows.value = page.list
    } catch (exception) {
      if (seq !== requestSeq) return
      error.value = getErrorMessage(exception)
    } finally {
      if (seq === requestSeq) loading.value = false
    }
  }

  /** 回到第一页并重新统计总数：搜索、新增、删除后用 */
  function reload() {
    query.pageNumber = 1
    return load(true)
  }

  /** 仅切换页码：总数已知，跳过统计 */
  function changePage() {
    return load(false)
  }

  function resizePage() {
    return reload()
  }

  return { rows, total, loading, error, load, reload, changePage, resizePage }
}
