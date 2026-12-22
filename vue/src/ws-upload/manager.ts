import { ref, watch } from 'vue'
import { ElMessage, ElNotification } from 'element-plus'
import { currentUser } from '@/api/auth-state'
import { wsUploadApi } from './api'
import { notifyWsInBackground } from './notifications'
import { WS_MAX_SIZE, type WsCommand, type WsEvent, type WsUploadRecord, type WsLaneProgress } from './protocol'

export type WsPhase = 'queued' | 'hashing' | 'uploading' | 'merging' | 'paused'
export interface WsJob {
  key: string
  name: string
  size: number
  phase: WsPhase
  loaded: number
  rate: number
  lanes?: WsLaneProgress[]
  session: WsUploadRecord | null
  error: string
  startedAt: number
}
const jobs = ref<WsJob[]>([])
const records = ref<WsUploadRecord[]>([])
const results = ref(new Map<string, { seconds: number; average: number }>())
const files = new Map<string, File>()
const workers = new Map<string, Worker>()
const hashed = new Set<string>()
const versions = new Map<string, number>()
const retries = new Map<string, number>()
const concurrency = ref(5)
const partConcurrency = ref(3)
const hasMore = ref(false)
let serverPage = 1
let listVersion = 0
const find = (key: string) => jobs.value.find((job) => job.key === key)
function invalidate(key: string) {
  const value = (versions.get(key) || 0) + 1
  versions.set(key, value)
  return value
}
function stop(key: string, terminate: boolean) {
  invalidate(key)
  const worker = workers.get(key)
  if (!worker) return
  if (terminate) { worker.terminate(); workers.delete(key); hashed.delete(key) }
  else worker.postMessage({ type: 'pause' } satisfies WsCommand)
}
function discard(key: string) {
  stop(key, true)
  files.delete(key); versions.delete(key)
  retries.delete(key)
  jobs.value = jobs.value.filter((job) => job.key !== key)
}
function fail(key: string, message: string) {
  const job = find(key)
  if (!job) return
  stop(key, !hashed.has(key))
  job.phase = 'paused'; job.error = message; job.rate = 0
  pump()
}
async function refresh() {
  if (!currentUser.value) return
  const version = ++listVersion
  const result = await wsUploadApi.list(1)
  if (version !== listVersion || !currentUser.value) return
  if (serverPage > 1) {
    const ids = new Set(result.map((item) => item.id))
    records.value = [...result, ...records.value.filter((item) => !ids.has(item.id))]
  } else { records.value = result; hasMore.value = result.length === 50 }
}
async function loadMore() {
  if (!hasMore.value) return
  const version = listVersion
  const result = await wsUploadApi.list(serverPage + 1)
  if (version !== listVersion || !currentUser.value) return
  const ids = new Set(records.value.map((item) => item.id))
  records.value.push(...result.filter((item) => !ids.has(item.id)))
  serverPage++; hasMore.value = result.length === 50
}
function refreshQuietly() { void refresh().catch(() => {}) }
async function connect(key: string, mergeOnly = false) {
  const job = find(key), worker = workers.get(key)
  if (!job?.session || !worker) return
  const version = invalidate(key)
  const valid = () => versions.get(key) === version && workers.get(key) === worker
  job.phase = mergeOnly ? 'merging' : 'uploading'; job.error = ''; job.rate = 0
  job.lanes = []
  try {
    const session = await wsUploadApi.get(job.session.id)
    if (!valid()) return
    job.session = session
    if (session.status === 'COMPLETED') { discard(key); refreshQuietly(); pump(); return }
    if (session.status !== 'UPLOADING') throw new Error('上传任务已取消')
    if (!mergeOnly) {
      job.loaded = [...new Set(session.uploadedParts)].reduce((total, index) =>
        total + (index >= 0 && index < session.partCount
          ? Math.min(session.partSize, session.size - index * session.partSize) : 0), 0)
    }
    const missing = session.partCount - new Set(session.uploadedParts).size
    const count = mergeOnly ? 1 : Math.max(1, Math.min(partConcurrency.value, missing))
    const urls = await Promise.all(Array.from({ length: count }, () => wsUploadApi.socketUrl(session.id)))
    if (!valid()) return
    worker.postMessage(mergeOnly ? { type: 'merge', url: urls[0]! } : {
      type: 'upload', urls, uploadedParts: session.uploadedParts,
    } satisfies WsCommand)
    refreshQuietly()
    pump()
  } catch (error) { if (valid()) fail(key, error instanceof Error ? error.message : '连接失败') }
}
function createWorker(job: WsJob) {
  const worker = new Worker(new URL('./worker.ts', import.meta.url), { type: 'module' })
  workers.set(job.key, worker)
  let lastTime = 0, lastBytes = 0
  const valid = () => workers.get(job.key) === worker && !!find(job.key)
  worker.onerror = () => {
    if (!valid()) return
    if (job.phase === 'merging') {
      ElMessage.error('合并线程异常，可在文件记录中手动合并')
      discard(job.key); refreshQuietly(); pump()
    } else {
      stop(job.key, true); fail(job.key, '上传线程异常')
    }
  }
  worker.onmessage = async (event: MessageEvent<WsEvent>) => {
    if (!valid()) return
    const data = event.data
    try {
      if (data.type === 'hash-progress' && job.phase === 'hashing') job.loaded = data.loaded
      else if (data.type === 'hashed' && job.phase === 'hashing') {
        const version = invalidate(job.key)
        let session = job.session
        if (session) {
          session = await wsUploadApi.get(session.id)
          if (session.fingerprint !== data.fingerprint || session.size !== job.size) throw new Error('所选文件与原文件不一致')
        } else session = await wsUploadApi.create(job.name, job.size, data.fingerprint)
        if (!valid() || versions.get(job.key) !== version) return
        job.session = session
        hashed.add(job.key)
        await connect(job.key)
      } else if (data.type === 'progress' && job.phase === 'uploading') {
        const now = performance.now()
        if (data.lanes) job.lanes = data.lanes
        if (data.reset) {
          lastTime = now; lastBytes = data.loaded; job.loaded = data.loaded; job.rate = 0
          return
        }
        if (data.loaded > lastBytes) retries.delete(job.key)
        if (lastTime && data.loaded >= lastBytes) job.rate = (data.loaded - lastBytes) * 1000 / Math.max(1, now - lastTime)
        lastTime = now; lastBytes = data.loaded; job.loaded = data.loaded
      } else if (data.type === 'merging' && job.phase === 'uploading') {
        job.phase = 'merging'; job.loaded = job.size; job.rate = 0
      } else if (data.type === 'uploaded' && job.session) {
        const session = job.session
        const seconds = Math.max(0.001, (Date.now() - job.startedAt) / 1000)
        results.value.set(session.id, { seconds, average: job.size / seconds })
        const uploaded = { ...session, uploadedParts: Array.from({ length: session.partCount }, (_, i) => i) }
        records.value = [uploaded, ...records.value.filter((item) => item.id !== session.id)]
        discard(job.key)
        merge(uploaded)
        refreshQuietly(); pump()
      } else if (data.type === 'done') {
        ElNotification.success({ title: 'WebSocket 合并完成', message: job.name })
        notifyWsInBackground('WebSocket 合并完成', job.name)
        discard(job.key); refreshQuietly(); pump()
      } else if (data.type === 'error') {
        if (job.phase === 'paused') return
        if (job.phase === 'merging' && data.retryable && (retries.get(job.key) || 0) < 3) {
          const attempt = (retries.get(job.key) || 0) + 1
          retries.set(job.key, attempt)
          const version = invalidate(job.key)
          job.error = '合并连接中断，正在重试（' + attempt + '/3）'
          setTimeout(() => {
            if (versions.get(job.key) === version && workers.get(job.key) === worker) void sendMerge(job, worker)
          }, 1000 * 2 ** (attempt - 1))
        } else if (!files.has(job.key)) {
          ElMessage.error('合并失败，可在文件记录中手动合并。' + data.message)
          discard(job.key); refreshQuietly(); pump()
        }
        else if (data.retryable && hashed.has(job.key) && (retries.get(job.key) || 0) < 3) {
          const attempt = (retries.get(job.key) || 0) + 1
          retries.set(job.key, attempt)
          const version = invalidate(job.key)
          job.phase = 'uploading'; job.rate = 0; job.error = '连接中断，正在重连（' + attempt + '/3）'
          setTimeout(() => {
            if (versions.get(job.key) === version && workers.get(job.key) === worker) void connect(job.key)
          }, 1000 * 2 ** (attempt - 1))
        } else fail(job.key, data.message)
      }
    } catch (error) {
      if (valid() && job.phase !== 'paused') fail(job.key, error instanceof Error ? error.message : '上传失败')
    }
  }
  return worker
}
function start(job: WsJob) {
  if (hashed.has(job.key) && workers.has(job.key) && job.session) { void connect(job.key); return }
  const file = files.get(job.key)
  if (!file) return
  job.phase = 'hashing'; job.loaded = 0; job.error = ''
  createWorker(job).postMessage({ type: 'hash', file } satisfies WsCommand)
}
function pump() {
  if (!currentUser.value) return
  let active = jobs.value.filter((job) => ['hashing', 'uploading', 'merging'].includes(job.phase)).length
  for (const job of jobs.value) {
    if (active >= concurrency.value) break
    if (job.phase !== 'queued') continue
    start(job); active++
  }
}
function add(file: File, session: WsUploadRecord | null = null) {
  if (file.size < 1 || file.size > WS_MAX_SIZE) throw new Error('文件大小须大于 0 且不超过 20 GiB')
  const existing = session && jobs.value.find((job) => job.session?.id === session.id)
  if (existing && existing.phase !== 'paused') return
  const key = existing?.key || crypto.randomUUID()
  if (existing) stop(key, true)
  files.set(key, file)
  if (existing) { existing.phase = 'queued'; existing.error = '' }
  else jobs.value.push({ key, name: session?.name || file.name, size: file.size, phase: 'queued', loaded: 0, rate: 0, session, error: '', startedAt: Date.now() })
  pump()
}
function pause(key: string) {
  const job = find(key)
  if (!job || job.phase === 'merging') return
  stop(key, !hashed.has(key)); job.phase = 'paused'; job.rate = 0; pump()
}
function resume(key: string) {
  const job = find(key)
  if (!job || !files.has(key)) return
  job.phase = 'queued'; job.error = ''; pump()
}
async function remove(id: string, key?: string) {
  if (key) pause(key)
  if (id) await wsUploadApi.remove(id)
  if (key) discard(key)
  records.value = records.value.filter((item) => item.id !== id)
  refreshQuietly(); pump()
}
function merge(session: WsUploadRecord) {
  if (jobs.value.some((job) => job.session?.id === session.id)) return
  const key = crypto.randomUUID()
  const job: WsJob = { key, name: session.name, size: session.size, phase: 'merging', loaded: session.size, rate: 0, session, error: '', startedAt: Date.now() }
  jobs.value.unshift(job)
  const current = find(key)!
  void connectMerge(current)
}
async function connectMerge(job: WsJob) {
  const worker = createWorker(job)
  await sendMerge(job, worker)
}
async function sendMerge(job: WsJob, worker: Worker) {
  try {
    const url = await wsUploadApi.socketUrl(job.session!.id)
    if (workers.get(job.key) !== worker) return
    job.error = ''
    worker.postMessage({ type: 'merge', url } satisfies WsCommand)
  } catch (error) {
    if (workers.get(job.key) !== worker) return
    discard(job.key); refreshQuietly()
    ElMessage.error('合并失败，可在文件记录中手动合并。' + (error instanceof Error ? error.message : ''))
  }
}
watch(() => currentUser.value?.account, (account, previous) => {
  if (account === previous) return
  for (const key of workers.keys()) stop(key, true)
  files.clear(); hashed.clear(); versions.clear(); retries.clear(); jobs.value = []; records.value = []; results.value.clear()
  listVersion++; serverPage = 1; hasMore.value = false
})
export const wsUploads = {
  jobs, records, results, concurrency, partConcurrency, hasMore, add, pause, resume, remove, merge, refresh, loadMore,
  setConcurrency(value: number) { concurrency.value = Math.max(1, Math.min(5, Math.floor(value) || 1)); pump() },
  setPartConcurrency(value: number) { partConcurrency.value = Math.max(1, Math.min(6, Math.floor(value) || 1)) },
  hasFile: (key: string) => files.has(key),
}
