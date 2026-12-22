import axios from 'axios'
import { accessTokenForRequest, refreshAccess } from '@/api/request'
import type { WsUploadRecord } from './protocol'

export interface WsCleanupFailure { id: string; name: string; attempts: number }
const request = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || '/api',
  timeout: 15000,
  headers: { 'X-Requested-With': 'joykit' },
})
request.interceptors.request.use(async (config) => {
  config.headers.set('Authorization', 'Bearer ' + await accessTokenForRequest())
  return config
})
request.interceptors.response.use((response) => response, async (error) => {
  const config = error.config as (import('axios').InternalAxiosRequestConfig & { _retried?: boolean }) | undefined
  if (error.response?.status === 401 && config && !config._retried) {
    config._retried = true
    await refreshAccess()
    return request(config)
  }
  return Promise.reject(error)
})
export const wsUploadApi = {
  async cleanupFailures() {
    return (await request.get<{ data: WsCleanupFailure[] }>('/ws-uploads/cleanup-failures')).data.data
  },
  async retryCleanup(id: string) { await request.post('/ws-uploads/' + id + '/retry-cleanup') },
  async create(name: string, size: number, fingerprint: string) {
    return (await request.post<{ data: WsUploadRecord }>('/ws-uploads', { name, size, fingerprint })).data.data
  },
  async get(id: string) {
    return (await request.get<{ data: WsUploadRecord }>('/ws-uploads/' + id)).data.data
  },
  async list(page: number) {
    return (await request.get<{ data: WsUploadRecord[] }>('/ws-uploads', { params: { page } })).data.data
  },
  async socketUrl(id: string) {
    const ticket = (await request.post<{ data: string }>('/ws-uploads/' + id + '/socket-ticket')).data.data
    const url = new URL('/ws/file-upload', window.location.origin)
    url.protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
    url.searchParams.set('ticket', ticket)
    return url.href
  },
  async remove(id: string) { await request.delete('/ws-uploads/' + id) },
  async download(id: string) {
    const ticket = (await request.post<{ data: string }>('/ws-uploads/' + id + '/download-ticket')).data.data
    const base = (import.meta.env.VITE_API_BASE_URL || '/api').replace(/\/$/, '')
    return new URL(base + '/ws-uploads/download/' + encodeURIComponent(ticket), window.location.origin).href
  },
}
