<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { uploadManager as manager, type UploadJob } from '@/uploads/manager'
import { UPLOAD_LOGIN_REQUIRED, type UploadSession } from '@/uploads/types'
import { hasInteractiveLogin } from '@/api/auth-state'
import { uploadApi, type CleanupFailure } from '@/api/uploads'

const router = useRouter()
const picker = ref<HTMLInputElement>()
const resumePicker = ref<HTMLInputElement>()
const dialog = ref<HTMLDialogElement>()
const resumeTarget = ref<UploadSession | null>(null)
const removal = ref<{ key?: string; session?: UploadSession; name: string } | null>(null)
const busy = ref(false)
const cleanupFailures = ref<CleanupFailure[]>([])
const retryingCleanup = ref<string | null>(null)
let cleanupPoll: ReturnType<typeof setInterval> | undefined
let checkingCleanup = false
const dragging = ref(false)
let dragDepth = 0
const jobs = manager.jobs
const records = manager.sessions
const listBody = ref<HTMLElement>()
const tab = ref<'records' | 'cleanup'>('records')
const currentPage = ref(1)
const pageSize = ref(4)
const loadingPage = ref(false)
let layoutObserver: ResizeObserver | undefined
const rowHeight = ref(68)
const recordJobs = computed(() => new Map(jobs.value.filter((job) => job.session).map((job) => [job.session!.id, job])))
const fullyUploaded = computed(() => new Set(records.value.filter((record) =>
  record.status === 'UPLOADING' && record.chunkCount > 0 &&
  record.uploadedParts.length === record.chunkCount &&
  new Set(record.uploadedParts.filter((index) => index >= 0 && index < record.chunkCount)).size === record.chunkCount,
).map((record) => record.id)))
const savedProgress = computed(() => {
  const progress = new Map<string, number>()
  for (const record of records.value) {
    if (record.status === 'COMPLETED') { progress.set(record.id, 100); continue }
    if (!record.size) { progress.set(record.id, 0); continue }
    let bytes = 0
    for (const index of new Set(record.uploadedParts)) {
      if (index >= 0 && index < record.chunkCount) bytes += Math.min(record.chunkSize, record.size - index * record.chunkSize)
    }
    progress.set(record.id, Math.min(100, Math.floor(bytes / record.size * 100)))
  }
  return progress
})
type FileRow = { kind: 'job'; job: UploadJob } | { kind: 'record'; record: UploadSession }
const fileRows = computed<FileRow[]>(() => [
  ...jobs.value.map((job): FileRow => ({ kind: 'job', job })),
  ...records.value.filter((record) => !recordJobs.value.has(record.id)).map((record): FileRow => ({ kind: 'record', record })),
])
const items = computed(() => tab.value === 'records' ? fileRows.value : cleanupFailures.value)
const pageCount = computed(() => Math.max(1, Math.ceil(items.value.length / pageSize.value)))
const pageStart = computed(() => (currentPage.value - 1) * pageSize.value)
const pageRows = computed(() => fileRows.value.slice(pageStart.value, pageStart.value + pageSize.value))
const pageFailures = computed(() => cleanupFailures.value.slice(pageStart.value, pageStart.value + pageSize.value))
const canNext = computed(() => currentPage.value < pageCount.value || (tab.value === 'records' && manager.hasMore.value))
const concurrency = manager.fileConcurrency
const partConcurrency = manager.partConcurrency
const activeCount = computed(() => jobs.value.filter((job) => ['hashing', 'uploading', 'completing'].includes(job.phase)).length)
const phases = { queued: '等待上传', hashing: '校验文件', uploading: '上传中', paused: '已暂停', completing: '合并校验' }

function size(bytes: number) {
  if (bytes < 1024) return bytes + ' B'
  const units = ['KB', 'MB', 'GB', 'TB']
  let value = bytes / 1024, index = 0
  while (value >= 1024 && index < units.length - 1) { value /= 1024; index++ }
  return value.toFixed(value >= 100 ? 0 : 1) + ' ' + units[index]
}
function percent(job: UploadJob) { return job.size ? Math.min(100, Math.floor(job.loaded / job.size * 100)) : 0 }
function recordPercent(record: UploadSession) {
  if (record.status === 'COMPLETED') return 100
  const job = recordJobs.value.get(record.id)
  if (job?.phase === 'completing') return 100
  if (job?.phase === 'uploading') return percent(job)
  return savedProgress.value.get(record.id) || 0
}
function recordStatus(record: UploadSession) {
  if (record.status === 'COMPLETED') return '已完成'
  const job = recordJobs.value.get(record.id)
  return job ? phases[job.phase] : allPartsUploaded(record) ? '待合并' : '未完成'
}
function allPartsUploaded(record: UploadSession) {
  return fullyUploaded.value.has(record.id)
}
function resumeRecord(record: UploadSession) {
  const job = recordJobs.value.get(record.id)
  if (job && manager.hasFile(job.key)) manager.resume(job.key)
  else chooseResume(record)
}
function measureList() {
  rowHeight.value = window.innerHeight < 550 ? 52 : 68
  if (listBody.value) pageSize.value = Math.max(1, Math.floor(listBody.value.clientHeight / rowHeight.value))
}
async function nextPage() {
  if (!canNext.value || loadingPage.value) return
  const target = currentPage.value + 1
  const fillCurrentPage = tab.value === 'records' && currentPage.value * pageSize.value > fileRows.value.length
  if (tab.value === 'records' && target * pageSize.value > fileRows.value.length && manager.hasMore.value) {
    loadingPage.value = true
    try { await manager.loadMore() }
    catch (error) { ElMessage.error(errorText(error)); return }
    finally { loadingPage.value = false }
  }
  if (fillCurrentPage) return
  if (target <= pageCount.value) currentPage.value = target
}
function selectTab(value: 'records' | 'cleanup') {
  tab.value = value
  currentPage.value = 1
}
async function checkCleanup() {
  if (checkingCleanup) return
  checkingCleanup = true
  try { cleanupFailures.value = await uploadApi.cleanupFailures() }
  catch { /* Keep the last known status until the next poll. */ }
  finally { checkingCleanup = false }
}
async function retryCleanup(id: string) {
  if (retryingCleanup.value) return
  retryingCleanup.value = id
  try {
    await uploadApi.retryCleanup(id)
    cleanupFailures.value = cleanupFailures.value.filter((item) => item.id !== id)
    ElMessage.success('已加入后台清理队列')
    void checkCleanup()
  } catch (error) { ElMessage.error(errorText(error)) }
  finally { retryingCleanup.value = null }
}
function retryTime(value: string | null) {
  return value ? new Date(value).toLocaleString() : ''
}
watch(pageCount, (count) => { currentPage.value = Math.min(currentPage.value, count) })
function errorText(error: unknown) {
  const response = (error as { response?: { data?: { message?: string } } })?.response
  return response?.data?.message || (error instanceof Error ? error.message : '操作失败，请稍后重试')
}
async function run(action: () => Promise<unknown>) {
  try { await action() } catch (error) { ElMessage.error(errorText(error)) }
}
function downloadRecord(record: UploadSession) { void run(() => manager.download(record)) }
function requireResumeLogin() {
  if (hasInteractiveLogin()) return true
  ElMessage.info('继续已有上传任务前请重新登录')
  void router.push({ name: 'login', query: { redirect: router.currentRoute.value.fullPath } })
  return false
}
function finishRecord(record: UploadSession) {
  if (requireResumeLogin()) void run(() => manager.finishUploaded(record))
}
function continueJob(job: UploadJob) {
  if (job.error === UPLOAD_LOGIN_REQUIRED && !requireResumeLogin()) return
  if (manager.hasFile(job.key)) manager.resume(job.key)
  else if (job.session) chooseResume(job.session)
}
function addFiles(list: FileList | File[]) {
  selectTab('records')
  for (const file of Array.from(list)) {
    try { manager.add(file) } catch (error) { ElMessage.error(file.name + ' · ' + errorText(error)) }
  }
}
function selected(event: Event) {
  const input = event.target as HTMLInputElement
  if (input.files) addFiles(input.files)
  input.value = ''
}
function chooseResume(session: UploadSession) {
  if (!requireResumeLogin()) return
  resumeTarget.value = session
  resumePicker.value?.click()
}
function resumed(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0], target = resumeTarget.value
  if (file && target) {
    try {
      if (file.size !== target.size) throw new Error('文件大小与原文件不一致')
      manager.add(file, target)
    } catch (error) { ElMessage.error(errorText(error)) }
  }
  input.value = ''; resumeTarget.value = null
}
function dragEnter(event: DragEvent) {
  if (!event.dataTransfer?.types.includes('Files')) return
  dragDepth++; dragging.value = true
}
function dragLeave() { if (--dragDepth <= 0) { dragDepth = 0; dragging.value = false } }
function drop(event: DragEvent) {
  dragDepth = 0; dragging.value = false
  if (event.dataTransfer?.files) addFiles(event.dataTransfer.files)
}
function askRemove(item: { key?: string; session?: UploadSession; name: string }) {
  removal.value = item
  dialog.value?.showModal()
}
async function confirmRemove() {
  if (!removal.value) return
  busy.value = true
  try {
    if (removal.value.key) await manager.cancel(removal.value.key)
    else if (removal.value.session) await manager.removeSession(removal.value.session)
    dialog.value?.close()
    ElMessage.success('已删除')
  } catch (error) { ElMessage.error(errorText(error)) }
  finally { busy.value = false }
}
async function enableNotifications() {
  if (!('Notification' in window)) { ElMessage.info('当前浏览器不支持桌面通知'); return }
  const permission = await Notification.requestPermission()
  ElMessage[permission === 'granted' ? 'success' : 'info'](permission === 'granted' ? '桌面通知已开启' : '请在浏览器设置中允许通知')
}
onMounted(() => {
  window.addEventListener('resize', measureList)
  if ('ResizeObserver' in window) {
    layoutObserver = new ResizeObserver(measureList)
    if (listBody.value) layoutObserver.observe(listBody.value)
  }
  measureList()
  void run(() => manager.refreshList())
  void checkCleanup()
  cleanupPoll = setInterval(() => { void checkCleanup() }, 30000)
})
onUnmounted(() => {
  clearInterval(cleanupPoll)
  window.removeEventListener('resize', measureList)
  layoutObserver?.disconnect()
})
</script>

<template>
  <main class="upload-page">
    <div class="page-inner">
      <header class="page-heading">
        <button class="back" type="button" @click="router.push('/')">← 返回首页</button>
      </header>

      <section class="panel upload-panel">
        <div class="drop-zone" :class="{ dragging }" @dragenter.prevent="dragEnter" @dragover.prevent
             @dragleave.prevent="dragLeave" @drop.prevent="drop">
          <div class="upload-icon" aria-hidden="true">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
              <path d="M7 17H5.5a4.5 4.5 0 0 1-.5-9A7 7 0 0 1 18.4 9a4 4 0 0 1 .1 8H17"/>
              <path d="M12 20V11m-3 3 3-3 3 3"/>
            </svg>
          </div>
          <h2>拖放文件到这里</h2>
          <p>支持一次选择多个文件，单个文件最大 20 GiB</p>
          <button type="button" class="primary" @click="picker?.click()">选择文件</button>
          <input ref="picker" class="hidden" type="file" multiple @change="selected" />
          <input ref="resumePicker" class="hidden" type="file" @change="resumed" />
        </div>
        <div class="settings">
          <label>同时上传文件
            <select :value="concurrency" @change="manager.setConcurrency(Number(($event.target as HTMLSelectElement).value))">
              <option v-for="n in 6" :key="n" :value="n">{{ n }} 个</option>
            </select>
          </label>
          <label>每个文件分片并发
            <select :value="partConcurrency" @change="manager.setPartConcurrency(Number(($event.target as HTMLSelectElement).value))">
              <option v-for="n in 6" :key="n" :value="n">{{ n }} 个</option>
            </select>
          </label>
          <span class="hint">每个标签页最多同时上传 3 个分片，其他接口请求优先</span>
          <button class="secondary" type="button" @click="run(enableNotifications)">开启桌面通知</button>
        </div>
      </section>

      <section class="panel list-panel workspace-list">
        <nav class="list-tabs" aria-label="文件管理">
          <button type="button" :class="{ selected: tab === 'records' }" @click="selectTab('records')">文件记录 {{ activeCount ? '· 上传中 ' + activeCount : '' }}</button>
          <button type="button" :class="{ selected: tab === 'cleanup' }" @click="selectTab('cleanup')">清理异常 {{ cleanupFailures.length ? '· ' + cleanupFailures.length : '' }}</button>
        </nav>
        <div ref="listBody" class="list-body">
        <template v-if="tab === 'records'">
        <p v-if="!fileRows.length" class="empty">暂无文件记录，选择文件后将在这里显示进度。</p>
        <template v-for="row in pageRows" :key="row.kind === 'job' ? 'job-' + row.job.key : 'record-' + row.record.id">
        <article v-if="row.kind === 'job'" class="file-row">
          <div class="file-icon" aria-hidden="true">↑</div>
          <div class="file-info">
            <div class="filename" :title="row.job.name">{{ row.job.name }}</div>
            <div class="meta">{{ size(row.job.size) }} · {{ phases[row.job.phase] }} · {{ percent(row.job) }}%</div>
            <div class="track"><div :style="{ width: percent(row.job) + '%' }"></div></div>
            <div v-if="row.job.error" class="error">{{ row.job.error }}</div>
          </div>
          <div class="actions">
            <button v-if="row.job.phase === 'paused'" type="button" @click="continueJob(row.job)">继续</button>
            <button v-else-if="row.job.phase !== 'completing'" type="button" @click="manager.pause(row.job.key)">暂停</button>
            <button v-if="row.job.phase !== 'completing'" class="danger-link" type="button" @click="askRemove({ key: row.job.key, name: row.job.name })">取消</button>
          </div>
        </article>
            <article v-else class="file-row">
              <div class="file-icon" aria-hidden="true">▤</div>
              <div class="file-info">
                <div class="filename" :title="row.record.name">{{ row.record.name }}</div>
                <div class="meta">{{ size(row.record.size) }} · {{ recordStatus(row.record) }} · {{ recordPercent(row.record) }}%</div>
                <div class="track" role="progressbar" :aria-valuenow="recordPercent(row.record)" aria-valuemin="0" aria-valuemax="100">
                  <div :style="{ width: recordPercent(row.record) + '%' }"></div>
                </div>
              </div>
              <div class="actions">
                <button v-if="row.record.status === 'COMPLETED'" type="button" @click="downloadRecord(row.record)">下载</button>
                <button v-else-if="allPartsUploaded(row.record)" type="button" @click="finishRecord(row.record)">手动合并</button>
                <button v-else-if="row.record.status === 'UPLOADING'" type="button" @click="resumeRecord(row.record)">续传</button>
                <button class="danger-link" type="button" @click="askRemove({ session: row.record, name: row.record.name })">删除</button>
              </div>
            </article>
        </template>
        </template>
        <template v-else>
        <p v-if="!cleanupFailures.length" class="empty">暂无清理异常</p>
        <article v-for="item in pageFailures" :key="item.id" class="file-row">
          <div class="file-info">
            <div class="filename" :title="item.name">{{ item.name }}</div>
            <div class="error">{{ item.error }} · 已尝试 {{ item.attempts }}/3 次</div>
            <div class="meta">{{ item.canRetry ? '自动重试已停止' : item.nextRetryAt ? '下次处理时间 ' + retryTime(item.nextRetryAt) : '等待后台处理' }}</div>
          </div>
          <button v-if="item.canRetry" class="secondary" type="button" :disabled="!!retryingCleanup"
                  @click="retryCleanup(item.id)">重新清理</button>
        </article>
        </template>
        </div>
        <footer class="pagination">
          <span>{{ tab === 'records' ? '文件记录' : '最多尝试 3 次' }}</span>
          <div class="page-controls">
            <button class="secondary" type="button" :disabled="currentPage <= 1 || loadingPage" @click="currentPage--">上一页</button>
            <span>{{ currentPage }} / {{ pageCount }}{{ tab === 'records' && manager.hasMore.value ? '+' : '' }}</span>
            <button class="secondary" type="button" :disabled="!canNext || loadingPage" @click="nextPage">{{ loadingPage ? '加载中' : '下一页' }}</button>
          </div>
        </footer>
      </section>
    </div>

    <dialog ref="dialog" class="confirm-dialog" @close="removal = null">
      <div class="dialog-icon" aria-hidden="true">!</div>
      <h2>{{ removal?.key ? '取消上传？' : '删除文件？' }}</h2>
      <p>“{{ removal?.name }}”及其服务器上的分片或文件将被删除。此操作无法撤销。</p>
      <div class="dialog-actions">
        <button class="secondary" type="button" :disabled="busy" autofocus @click="dialog?.close()">返回</button>
        <button class="destructive" type="button" :disabled="busy" @click="confirmRemove">{{ busy ? '处理中…' : '确认删除' }}</button>
      </div>
    </dialog>
  </main>
</template>

<style scoped>
.upload-page { height: 100vh; height: 100dvh; overflow: hidden; background: #f3f6f5; color: #20332e; padding: 20px; box-sizing: border-box; }
.page-inner { max-width: 1000px; height: 100%; margin: 0 auto; display: flex; flex-direction: column; gap: 12px; min-height: 0; }
.page-heading { flex-shrink: 0; }
.back { padding: 0; border: 0; color: #48685d; background: none; cursor: pointer; font-size: 14px; }
h2, p { margin: 0; }
.section-heading p, .drop-zone p { color: #63766e; font-size: 14px; }
.panel { background: white; border: 1px solid #dce5e0; border-radius: 16px; box-shadow: 0 4px 18px #243e3010; overflow: hidden; }
.upload-panel { padding: 14px; flex-shrink: 0; }
.drop-zone { display: grid; grid-template-columns: auto 1fr auto; align-items: center; column-gap: 14px; padding: 14px; border: 1.5px dashed #9bb8aa; border-radius: 13px; background: #f5faf7; transition: background .15s, border-color .15s; }
.drop-zone.dragging { background: #e0f2e8; border-color: #237353; }
.upload-icon { width: 44px; height: 44px; display: grid; place-items: center; border-radius: 13px; background: #dcefe4; color: #216b4e; grid-row: span 2; }
.upload-icon svg { width: 30px; height: 30px; }
.drop-zone h2 { font-size: 18px; }
.drop-zone p { grid-column: 2; }
.drop-zone .primary { grid-column: 3; grid-row: 1 / 3; }
button, select { font: inherit; }
button { cursor: pointer; }
.primary, .destructive { border: 0; border-radius: 9px; padding: 10px 21px; color: white; font-weight: 600; }
.primary { background: #236c50; }
.primary:hover { background: #18553d; }
.hidden { display: none; }
.settings { display: flex; align-items: center; flex-wrap: wrap; gap: 8px 14px; padding: 12px 2px 0; font-size: 14px; }
.settings label { display: flex; align-items: center; gap: 9px; font-weight: 600; }
select, .secondary { background: white; border: 1px solid #cedbd3; border-radius: 8px; padding: 7px 12px; color: #315346; }
.hint { color: #65796f; font-size: 12px; flex: 1; }
.list-panel { padding: 14px; }
.workspace-list { flex: 1; min-height: 0; display: flex; flex-direction: column; }
.list-tabs { display: flex; flex-shrink: 0; gap: 6px; border-bottom: 1px solid #e3ebe6; padding-bottom: 9px; }
.list-tabs button { border: 0; border-radius: 8px; padding: 8px 12px; background: transparent; color: #557064; }
.list-tabs button.selected { background: #e4f1e9; color: #216348; font-weight: 600; }
.list-body { flex: 1; min-height: 0; overflow: hidden; }
.list-body .file-row { height: 68px; padding: 6px 2px; flex-wrap: nowrap; }
.pagination, .page-controls { display: flex; align-items: center; gap: 8px; }
.pagination { justify-content: space-between; flex-shrink: 0; border-top: 1px solid #e3ebe6; padding-top: 8px; font-size: 13px; color: #65786f; }
.page-controls .secondary { padding: 5px 9px; }
.section-heading { display: flex; align-items: center; justify-content: space-between; margin-bottom: 14px; }
.section-heading h2 { font-size: 20px; margin-bottom: 4px; }
.count { background: #e6f2eb; color: #286348; border-radius: 20px; padding: 4px 11px; font-size: 13px; font-weight: 700; }
.empty { padding: 24px 8px; color: #73837b; text-align: center; font-size: 14px; background: #f8faf9; border-radius: 10px; }
.file-row { display: flex; align-items: center; gap: 13px; padding: 15px 0; border-top: 1px solid #e7ede9; }
.file-icon { width: 38px; height: 42px; border-radius: 9px; display: grid; place-items: center; background: #e8f3ec; color: #327151; font-size: 21px; flex-shrink: 0; }
.file-info { flex: 1; min-width: 0; }
.filename { font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.meta, .error { font-size: 12px; margin-top: 4px; color: #65786f; }
.error, .actions .danger-link { color: #b43c37; }
.track { height: 5px; border-radius: 8px; background: #e4ece7; margin-top: 9px; overflow: hidden; }
.track div { height: 100%; background: #33835f; border-radius: inherit; transition: width .2s; }
.actions { display: flex; gap: 8px; }
.actions button { border: 0; background: #f0f5f2; border-radius: 7px; color: #286448; padding: 7px 11px; font-size: 13px; }
.more { display: block; margin: 12px auto 0; }
.confirm-dialog { border: 1px solid #dae4dd; border-radius: 18px; background: white; color: #20332e; padding: 26px; width: min(390px, calc(100vw - 48px)); box-sizing: border-box; box-shadow: 0 18px 60px #152d2540; }
.confirm-dialog::backdrop { background: #172a2280; }
.dialog-icon { width: 38px; height: 38px; border-radius: 12px; display: grid; place-items: center; font-weight: 700; background: #fce8e5; color: #b43c37; margin-bottom: 14px; }
.confirm-dialog h2 { font-size: 21px; margin-bottom: 8px; }
.confirm-dialog p { font-size: 14px; color: #62736a; line-height: 1.6; overflow-wrap: anywhere; }
.dialog-actions { display: flex; justify-content: flex-end; gap: 9px; margin-top: 22px; }
.destructive { background: #b43c37; }
button:disabled { opacity: .6; cursor: wait; }
@media (max-width: 600px) {
  .upload-page { padding: 10px; }
  .page-inner { gap: 8px; }
  .upload-panel, .list-panel { padding: 10px; }
  .drop-zone { column-gap: 8px; padding: 9px; }
  .upload-icon { width: 32px; height: 32px; }
  .upload-icon svg { width: 21px; height: 21px; }
  .drop-zone p, .hint, .pagination > span { display: none; }
  .drop-zone h2 { grid-row: span 2; font-size: 15px; }
  .primary { padding: 8px 10px; }
  .settings { gap: 6px 9px; padding-top: 8px; font-size: 12px; }
  .settings select, .settings .secondary { padding: 5px 7px; }
  .list-body .file-row { gap: 7px; }
  .file-icon { width: 26px; height: 32px; }
  .actions { gap: 3px; }
  .actions button { padding: 6px 5px; }
  .list-tabs button { padding: 6px 8px; }
  .pagination { justify-content: flex-end; }
}
@media (max-height: 549px) {
  .upload-page { padding: 6px 12px; }
  .page-inner { gap: 6px; }
  .upload-panel, .list-panel { padding: 7px 10px; }
  .drop-zone { padding: 6px 10px; }
  .upload-icon, .drop-zone p, .hint { display: none; }
  .drop-zone h2 { grid-column: 1 / 3; grid-row: 1 / 3; }
  .settings { padding-top: 5px; gap: 5px 10px; }
  .settings select, .settings .secondary, .page-controls .secondary { padding: 3px 7px; }
  .list-tabs { padding-bottom: 4px; }
  .list-tabs button { padding: 4px 8px; }
  .list-body .file-row { height: 52px; }
  .pagination { padding-top: 4px; }
}
</style>
