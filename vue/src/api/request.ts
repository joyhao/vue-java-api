import axios, { type InternalAxiosRequestConfig } from 'axios'
import { clearInteractiveLogin, currentUser } from './auth-state'
import { beginForegroundRequest, endForegroundRequest } from '@/uploads/upload-slots'

type TrackedRequest = InternalAxiosRequestConfig & { _foregroundTracked?: boolean; _retried?: boolean }
function finishTracking(config?: TrackedRequest) {
  if (config?._foregroundTracked) {
    config._foregroundTracked = false
    endForegroundRequest()
  }
}

const options = {
  baseURL: import.meta.env.VITE_API_BASE_URL || '/api',
  timeout: 15000,
  headers: { 'X-Requested-With': 'joykit' },
}
const request = axios.create(options)
const refreshClient = axios.create(options)
let refreshing: Promise<unknown> | null = null
let accessToken: string | null = null

request.interceptors.request.use(async (config) => {
  const publicRequest = /\/auth\/(login|register|refresh)(?:\?|$)/.test(config.url || '')
  if (!accessToken && !publicRequest) await refreshAccess()
  if (accessToken) config.headers.set('Authorization', `Bearer ${accessToken}`)
  else config.headers.delete('Authorization')
  if (!/\/uploads(?:\/|\?|$)/.test(config.url || '')) {
    ;(config as TrackedRequest)._foregroundTracked = true
    beginForegroundRequest()
  }
  return config
})

request.interceptors.response.use(
  (response) => {
    finishTracking(response.config as TrackedRequest)
    if (/\/auth\/(login|refresh)(?:\?|$)/.test(response.config.url || '')) {
      accessToken = response.data?.data?.accessToken || null
      currentUser.value = response.data?.data?.user || null
    }
    if (/\/auth\/logout(?:\?|$)/.test(response.config.url || '')) {
      clearInteractiveLogin()
      accessToken = null
      currentUser.value = null
    }
    return response
  },
  async (error) => {
    const config = error.config as TrackedRequest | undefined
    finishTracking(config)
    const publicRequest = /\/auth\/(login|register|refresh)(?:\?|$)/.test(config?.url || '')
    if (error.response?.status !== 401 || !config || publicRequest) return Promise.reject(error)
    if (!config._retried) {
      config._retried = true
      try {
        await refreshAccess()
      } catch (refreshError) {
        if (axios.isAxiosError(refreshError) && refreshError.response?.status === 401) redirectToLogin()
        return Promise.reject(refreshError)
      }
      return request(config)
    }
    redirectToLogin()
    return Promise.reject(error)
  },
)

async function rotateRefreshToken() {
  const response = await refreshClient.post('/auth/refresh')
  accessToken = response.data?.data?.accessToken || null
  if (!accessToken) throw new Error('刷新响应缺少访问凭证')
  currentUser.value = response.data?.data?.user || null
}

export function refreshAccess() {
  if (!refreshing) {
    // 刷新令牌是一次性的：同一个令牌被提交两次，服务端会判定为泄露并吊销整个会话。
    // refreshing 只能拦住当前标签页；多个标签页同时刷新时用 Web Locks 跨标签页排队，
    // 后到的标签页拿到锁时 cookie 已经换成了新令牌，不会再提交旧的那一个。
    const request = 'locks' in navigator ? navigator.locks.request('joykit:auth-refresh', rotateRefreshToken) : rotateRefreshToken()
    refreshing = request.catch((error) => {
      accessToken = null
      throw error
    }).finally(() => { refreshing = null })
  }
  return refreshing
}

/** Worker 上传只在内存中使用访问令牌。 */
export async function accessTokenForUpload(): Promise<string> {
  if (!accessToken) await refreshAccess()
  if (!accessToken) throw new Error('请重新登录')
  return accessToken
}
/** 供独立客户端获取当前访问令牌。 */
export const accessTokenForRequest = accessTokenForUpload

function redirectToLogin() {
  clearInteractiveLogin()
  currentUser.value = null
  accessToken = null
  if (['/login', '/register'].includes(window.location.pathname)) return
  const redirect = window.location.pathname + window.location.search + window.location.hash
  window.location.replace(`/login?redirect=${encodeURIComponent(redirect)}`)
}

export default request
