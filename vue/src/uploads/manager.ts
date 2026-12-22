import { ref, watch } from 'vue'
import { ElNotification } from 'element-plus'
import 'element-plus/theme-chalk/el-notification.css'
import { currentUser, hasInteractiveLogin } from '@/api/auth-state'
import { accessTokenForUpload, refreshAccess } from '@/api/request'
import { uploadApi, uploadApiBase } from '@/api/uploads'
import { MAX_FILE_SIZE, UPLOAD_LOGIN_REQUIRED, type UploadSession, type WorkerCommand, type WorkerEvent } from './types'
import { requestSlot, releaseSlot } from './upload-slots'

export type UploadPhase = 'queued' | 'hashing' | 'uploading' | 'paused' | 'completing'
export interface UploadJob {
  key: string
  name: string
  size: number
  phase: UploadPhase
  loaded: number
  session: UploadSession | null
  error: string
}

const jobs = ref<UploadJob[]>([])
const sessions = ref<UploadSession[]>([])
const fileConcurrency = ref(3)
const partConcurrency = ref(3)
const hasMore = ref(false)
const loadingMore = ref(false)
const PAGE_SIZE = 50
const files = new Map<string, File>()
const workers = new Map<string, Worker>()
const ready = new Set<string>()
const attempts = new Map<string, number>()
const retried = new Set<string>()
let page = 1
let listVersion = 0
let listRefreshTimer: ReturnType<typeof setTimeout> | undefined
let titleTimer: ReturnType<typeof setTimeout> | undefined
const originalTitle = document.title

function message(error: unknown) {
  if (typeof error === 'object' && error !== null && 'response' in error) {
    const response = (error as { response?: { data?: { message?: string } } }).response
    if (response?.data?.message) return response.data.message
  }
  return error instanceof Error ? error.message : '操作失败，请稍后重试'
}

function notify(name: string) {
  ElNotification.success({ title: '上传完成', message: name })
  if (document.hidden) {
    document.title = '上传完成 · ' + originalTitle
    clearTimeout(titleTimer)
    titleTimer = setTimeout(() => { document.title = originalTitle }, 15000)
    if ('Notification' in window && Notification.permission === 'granted') {
      try { new Notification('上传完成', { body: name }) } catch { /* unavailable */ }
    }
  }
}
document.addEventListener('visibilitychange', () => {
  if (!document.hidden) document.title = originalTitle
})

function find(key: string) { return jobs.value.find((job) => job.key === key) }
function invalidate(key: string) {
  const attempt = (attempts.get(key) || 0) + 1
  attempts.set(key, attempt)
  return attempt
}
function stop(key: string) {
  invalidate(key)
  ready.delete(key)
  const worker = workers.get(key)
  if (worker) { worker.terminate(); releaseSlot(worker) }
  workers.delete(key)
}
function halt(key: string) {
  if (!ready.has(key)) { stop(key); return }
  invalidate(key)
  const worker = workers.get(key)
  if (worker) {
    worker.postMessage({ type: 'pause' } satisfies WorkerCommand)
    releaseSlot(worker)
  }
}
function discard(key: string) {
  stop(key)
  files.delete(key)
  retried.delete(key)
  attempts.delete(key)
  jobs.value = jobs.value.filter((job) => job.key !== key)
}
async function refreshList(nextPage = 1) {
  if (!currentUser.value) return
  const version = ++listVersion
  const result = await uploadApi.list(nextPage)
  if (version !== listVersion || !currentUser.value) return
  if (nextPage === 1 && page > 1) {
    const ids = new Set(result.map((item) => item.id))
    sessions.value = [...result, ...sessions.value.filter((item) => !ids.has(item.id))]
  } else {
    page = 1
    hasMore.value = result.length === PAGE_SIZE
    sessions.value = result
  }
}
async function loadMore() {
  if (loadingMore.value || !hasMore.value || !currentUser.value) return
  loadingMore.value = true
  const version = listVersion
  const nextPage = page + 1
  try {
    const result = await uploadApi.list(nextPage)
    if (version !== listVersion || !currentUser.value) return
    const ids = new Set(sessions.value.map((item) => item.id))
    sessions.value.push(...result.filter((item) => !ids.has(item.id)))
    page = nextPage
    hasMore.value = result.length === PAGE_SIZE && page < 100000
  } finally { loadingMore.value = false }
}
function refreshQuietly() {
  clearTimeout(listRefreshTimer)
  listRefreshTimer = setTimeout(() => { void refreshList().catch(() => {}) }, 300)
}
function fail(key: string, error: unknown) {
  halt(key)
  const job = find(key)
  if (job) { job.phase = 'paused'; job.error = message(error) }
  pump()
}
async function restart(job: UploadJob, worker: Worker) {
  const attempt = invalidate(job.key)
  const valid = () => workers.get(job.key) === worker && attempts.get(job.key) === attempt
  job.phase = 'uploading'
  job.error = ''
  try {
    const session = await uploadApi.get(job.session!.id)
    if (!valid()) return
    job.session = session
    if (session.status === 'COMPLETED') {
      discard(job.key); notify(job.name); refreshQuietly(); pump(); return
    }
    if (session.status !== 'UPLOADING') throw new Error('上传任务已失效')
    const token = await accessTokenForUpload()
    if (!valid()) return
    worker.postMessage({
      type: 'start', id: session.id, apiBase: uploadApiBase(), token,
      uploadedParts: session.uploadedParts, concurrency: partConcurrency.value,
    } satisfies WorkerCommand)
    refreshQuietly()
  } catch (error) { if (valid()) fail(job.key, error) }
}
function start(key: string) {
  const job = find(key)
  const file = files.get(key)
  if (!job || !file) return
  const cachedWorker = workers.get(key)
  if (cachedWorker && ready.has(key) && job.session) {
    void restart(job, cachedWorker)
    return
  }
  job.phase = 'hashing'
  job.loaded = 0
  job.error = ''
  const worker = new Worker(new URL('./upload.worker.ts', import.meta.url), { type: 'module' })
  workers.set(key, worker)
  const valid = () => workers.get(key) === worker && !!find(key)
  const send = (command: WorkerCommand) => worker.postMessage(command)
  worker.onerror = () => { if (valid()) { stop(key); fail(key, new Error('上传线程异常')) } }
  worker.onmessage = async (event: MessageEvent<WorkerEvent>) => {
    if (!valid()) return
    const data = event.data
    try {
      if (data.type === 'slot-request') {
        if (job.phase === 'uploading') requestSlot(worker, data.requestId)
      } else if (data.type === 'slot-release') releaseSlot(worker, data.requestId)
      else if (data.type === 'hash-progress' && job.phase === 'hashing') job.loaded = data.loaded
      else if (data.type === 'progress' && job.phase === 'uploading') job.loaded = data.loaded
      else if (data.type === 'hashed') {
        let session = job.session
        if (session) {
          session = await uploadApi.get(session.id)
          if (session.fingerprint !== data.fingerprint || session.size !== file.size) {
            throw new Error('所选文件与原文件不一致，请重新选择原文件')
          }
        } else {
          session = await uploadApi.create(file.name, file.size, data.fingerprint)
          if (session.uploadedParts.length && !hasInteractiveLogin()) {
            throw new Error(UPLOAD_LOGIN_REQUIRED)
          }
        }
        if (!valid()) return
        job.session = session
        if (session.status === 'COMPLETED') {
          discard(key); notify(job.name); refreshQuietly(); pump(); return
        }
        if (session.status !== 'UPLOADING') throw new Error('上传任务已失效')
        const token = await accessTokenForUpload()
        if (!valid()) return
        job.phase = 'uploading'
        ready.add(key)
        send({ type: 'start', id: session.id, apiBase: uploadApiBase(), token, uploadedParts: session.uploadedParts, concurrency: partConcurrency.value })
        refreshQuietly()
        pump()
      } else if (data.type === 'done') {
        if (job.phase !== 'uploading') return
        job.loaded = job.size
        job.phase = 'completing'
        await uploadApi.complete(job.session!.id)
        if (!valid()) return
        discard(key); notify(job.name); refreshQuietly(); pump()
      } else if (data.type === 'error') {
        if (job.phase === 'paused' || job.phase === 'queued') return
        if (data.status === 401 && !retried.has(key)) {
          retried.add(key)
          const attempt = invalidate(key)
          await refreshAccess()
          if (!valid() || attempts.get(key) !== attempt) return
          halt(key)
          job.phase = 'queued'
          pump()
        } else fail(key, new Error(data.message))
      }
    } catch (error) { if (valid() && job.phase !== 'paused') fail(key, error) }
  }
  send({ type: 'hash', file })
}
function pump() {
  if (!currentUser.value) return
  let active = jobs.value.filter((job) => ['hashing', 'uploading', 'completing'].includes(job.phase)).length
  let hashing = jobs.value.some((job) => job.phase === 'hashing')
  for (const job of jobs.value) {
    if (active >= fileConcurrency.value) break
    if (job.phase !== 'queued' || !files.has(job.key)) continue
    const cached = ready.has(job.key) && !!job.session
    if (hashing && !cached) continue
    start(job.key)
    active++
    if (!cached) hashing = true
  }
}
function add(file: File, session: UploadSession | null = null) {
  if (session && !hasInteractiveLogin()) throw new Error(UPLOAD_LOGIN_REQUIRED)
  if (!file.size || file.size > MAX_FILE_SIZE) throw new Error('文件大小须大于 0 且不超过 20 GiB')
  const existing = session && jobs.value.find((job) => job.session?.id === session.id)
  if (existing) {
    if (existing.phase !== 'paused') return
    stop(existing.key)
    files.set(existing.key, file)
    existing.phase = 'queued'; existing.error = ''; retried.delete(existing.key)
  } else {
    const key = crypto.randomUUID()
    files.set(key, file)
    jobs.value.push({ key, name: session?.name || file.name, size: file.size, phase: 'queued', loaded: 0, session, error: '' })
  }
  pump()
}
function pause(key: string) {
  const job = find(key)
  if (!job || job.phase === 'completing') return
  halt(key); job.phase = 'paused'; refreshQuietly(); pump()
}
function resume(key: string) {
  const job = find(key)
  if (!job || !files.has(key)) return
  retried.delete(key); job.error = ''; job.phase = 'queued'; pump()
}
async function cancel(key: string) {
  const job = find(key)
  if (!job) return
  if (job.phase === 'completing') throw new Error('文件正在合并，请稍后操作')
  pause(key)
  if (job.session) {
    await uploadApi.remove(job.session.id)
    sessions.value = sessions.value.filter((item) => item.id !== job.session?.id)
  }
  discard(key); refreshQuietly(); pump()
}
async function removeSession(session: UploadSession) {
  const job = jobs.value.find((item) => item.session?.id === session.id)
  if (job) return cancel(job.key)
  await uploadApi.remove(session.id)
  sessions.value = sessions.value.filter((item) => item.id !== session.id)
  refreshQuietly()
}
async function download(session: UploadSession) {
  const ticket = await uploadApi.ticket(session.id)
  const link = document.createElement('a')
  link.href = uploadApiBase() + '/uploads/download/' + encodeURIComponent(ticket)
  link.download = session.name
  document.body.appendChild(link); link.click(); link.remove()
}
async function finishUploaded(session: UploadSession) {
  if (!hasInteractiveLogin()) throw new Error('合并已有上传任务前请重新登录')
  if (jobs.value.some((job) => job.session?.id === session.id)) return
  const key = crypto.randomUUID()
  jobs.value.unshift({ key, name: session.name, size: session.size, phase: 'completing', loaded: session.size, session, error: '' })
  try {
    await uploadApi.complete(session.id)
    if (find(key)) { discard(key); notify(session.name) }
  } finally {
    if (find(key)) discard(key)
    refreshQuietly()
    pump()
  }
}
watch(() => currentUser.value?.account, (account, previous) => {
  if (account === previous) return
  for (const key of workers.keys()) stop(key)
  files.clear(); retried.clear(); attempts.clear(); ready.clear(); jobs.value = []; sessions.value = []
  clearTimeout(listRefreshTimer)
  listVersion++; page = 1; hasMore.value = false
})

export const uploadManager = {
  jobs, sessions, fileConcurrency, partConcurrency, hasMore, loadingMore,
  hasFile: (key: string) => files.has(key),
  add, pause, resume, cancel, removeSession, download, finishUploaded, refreshList,
  loadMore,
  setConcurrency(value: number) { fileConcurrency.value = Math.max(1, Math.min(6, Math.floor(value) || 1)); pump() },
  setPartConcurrency(value: number) {
    partConcurrency.value = Math.max(1, Math.min(6, Math.floor(value) || 1))
    for (const job of jobs.value) {
      if (job.phase === 'uploading') {
        workers.get(job.key)?.postMessage({ type: 'concurrency', value: partConcurrency.value } satisfies WorkerCommand)
      }
    }
  },
}
