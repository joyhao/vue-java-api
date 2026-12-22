import { computed, ref, watch } from 'vue'
import { ElNotification } from 'element-plus'
import 'element-plus/theme-chalk/el-notification.css'
import { currentUser, hasInteractiveLogin } from '@/api/auth-state'
import { accessTokenForUpload, refreshAccess } from '@/api/request'
import { uploadApi, uploadApiBase } from '@/api/uploads'
import { MAX_FILE_SIZE, type UploadSession, type WorkerCommand, type WorkerEvent } from './types'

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
const files = new Map<string, File>()
const workers = new Map<string, Worker>()
const retried = new Set<string>()
let page = 1
let listVersion = 0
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
function stop(key: string) {
  workers.get(key)?.terminate()
  workers.delete(key)
}
function discard(key: string) {
  stop(key)
  files.delete(key)
  retried.delete(key)
  jobs.value = jobs.value.filter((job) => job.key !== key)
}
async function refreshList(nextPage = 1) {
  if (!hasInteractiveLogin()) return
  const version = ++listVersion
  const result = await uploadApi.list(nextPage)
  if (version !== listVersion || !hasInteractiveLogin()) return
  page = nextPage
  sessions.value = nextPage === 1 ? result : [...sessions.value, ...result.filter((item) => !sessions.value.some((s) => s.id === item.id))]
}
function refreshQuietly() { void refreshList().catch(() => {}) }
function fail(key: string, error: unknown) {
  stop(key)
  const job = find(key)
  if (job) { job.phase = 'paused'; job.error = message(error) }
  pump()
}
function start(key: string) {
  const job = find(key)
  const file = files.get(key)
  if (!job || !file) return
  job.phase = 'hashing'
  job.loaded = 0
  job.error = ''
  const worker = new Worker(new URL('./upload.worker.ts', import.meta.url), { type: 'module' })
  workers.set(key, worker)
  const valid = () => workers.get(key) === worker && !!find(key)
  const send = (command: WorkerCommand) => worker.postMessage(command)
  worker.onerror = () => { if (valid()) fail(key, new Error('上传线程异常')) }
  worker.onmessage = async (event: MessageEvent<WorkerEvent>) => {
    if (!valid()) return
    const data = event.data
    try {
      if (data.type === 'hash-progress' || data.type === 'progress') job.loaded = data.loaded
      else if (data.type === 'hashed') {
        let session = job.session
        if (session) {
          session = await uploadApi.get(session.id)
          if (session.fingerprint !== data.fingerprint || session.size !== file.size) {
            throw new Error('所选文件与原文件不一致，请重新选择原文件')
          }
        } else session = await uploadApi.create(file.name, file.size, data.fingerprint)
        if (!valid()) return
        job.session = session
        if (session.status === 'COMPLETED') {
          discard(key); notify(job.name); refreshQuietly(); pump(); return
        }
        if (session.status !== 'UPLOADING') throw new Error('上传任务已失效')
        const token = await accessTokenForUpload()
        if (!valid()) return
        job.phase = 'uploading'
        send({ type: 'start', id: session.id, apiBase: uploadApiBase(), token, uploadedParts: session.uploadedParts, concurrency: 1 })
        refreshQuietly()
      } else if (data.type === 'done') {
        job.phase = 'completing'
        await uploadApi.complete(job.session!.id)
        if (!valid()) return
        discard(key); notify(job.name); refreshQuietly(); pump()
      } else if (data.type === 'error') {
        if (data.status === 401 && !retried.has(key)) {
          retried.add(key)
          await refreshAccess()
          if (!valid()) return
          stop(key)
          job.phase = 'queued'
          pump()
        } else fail(key, new Error(data.message))
      }
    } catch (error) { if (valid()) fail(key, error) }
  }
  send({ type: 'hash', file })
}
function pump() {
  if (!hasInteractiveLogin()) return
  let active = jobs.value.filter((job) => ['hashing', 'uploading', 'completing'].includes(job.phase)).length
  for (const job of jobs.value) {
    if (active >= fileConcurrency.value) break
    if (job.phase === 'queued' && files.has(job.key)) { start(job.key); active++ }
  }
}
function add(file: File, session: UploadSession | null = null) {
  if (!file.size || file.size > MAX_FILE_SIZE) throw new Error('文件大小须大于 0 且不超过 20 GiB')
  const existing = session && jobs.value.find((job) => job.session?.id === session.id)
  if (existing) {
    if (existing.phase !== 'paused') return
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
  stop(key); job.phase = 'paused'; pump()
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
  if (job.session) await uploadApi.remove(job.session.id)
  discard(key); refreshQuietly(); pump()
}
async function removeSession(session: UploadSession) {
  const job = jobs.value.find((item) => item.session?.id === session.id)
  if (job) return cancel(job.key)
  await uploadApi.remove(session.id)
  refreshQuietly()
}
async function download(session: UploadSession) {
  const ticket = await uploadApi.ticket(session.id)
  const link = document.createElement('a')
  link.href = uploadApiBase() + '/uploads/download/' + encodeURIComponent(ticket)
  link.download = session.name
  document.body.appendChild(link); link.click(); link.remove()
}
watch(() => currentUser.value?.account, (account, previous) => {
  if (account === previous) return
  for (const key of workers.keys()) stop(key)
  files.clear(); retried.clear(); jobs.value = []; sessions.value = []
  listVersion++; page = 1
})

export const uploadManager = {
  jobs, sessions, fileConcurrency,
  visibleSessions: computed(() => sessions.value.filter((session) => !jobs.value.some((job) => job.session?.id === session.id))),
  hasFile: (key: string) => files.has(key),
  add, pause, resume, cancel, removeSession, download, refreshList,
  loadMore: () => refreshList(page + 1),
  setConcurrency(value: number) { fileConcurrency.value = Math.max(1, Math.min(6, Math.floor(value) || 1)); pump() },
}
