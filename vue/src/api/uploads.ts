import request from './request'
import type { UploadSession } from '@/uploads/types'

export interface CleanupFailure {
  id: string
  name: string
  attempts: number
  error: string
  nextRetryAt: string | null
  canRetry: boolean
}

export const uploadApi = {
  async cleanupFailures() {
    return (await request.get<{ data: CleanupFailure[] }>('/uploads/cleanup-failures')).data.data
  },
  async retryCleanup(id: string) {
    await request.post('/uploads/' + id + '/retry-cleanup')
  },
  async list(page: number) {
    return (await request.get<{ data: UploadSession[] }>('/uploads', { params: { page } })).data.data
  },
  async get(id: string) {
    return (await request.get<{ data: UploadSession }>('/uploads/' + id)).data.data
  },
  async create(name: string, size: number, fingerprint: string) {
    return (await request.post<{ data: UploadSession }>('/uploads', { name, size, fingerprint })).data.data
  },
  async complete(id: string) {
    return (await request.post<{ data: UploadSession }>('/uploads/' + id + '/complete', undefined, { timeout: 0 })).data.data
  },
  async remove(id: string) {
    await request.delete('/uploads/' + id)
  },
  async ticket(id: string) {
    return (await request.post<{ data: string }>('/uploads/' + id + '/download-ticket')).data.data
  },
}

export function uploadApiBase() {
  return new URL((import.meta.env.VITE_API_BASE_URL || '/api').replace(/\/$/, ''), window.location.origin).href.replace(/\/$/, '')
}
