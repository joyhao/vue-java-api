<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { hasInteractiveLogin } from '@/api/auth-state'
import { getErrorMessage } from '@/api/errors'
import { wsUploadApi, type WsCleanupFailure } from '@/ws-upload/api'
import { wsUploads as manager, type WsJob } from '@/ws-upload/manager'
import { enableWsNotifications, wsNotificationPermission } from '@/ws-upload/notifications'
import type { WsUploadRecord } from '@/ws-upload/protocol'

const router = useRouter()
const picker = ref<HTMLInputElement>()
const resumePicker = ref<HTMLInputElement>()
const listBody = ref<HTMLElement>()
const target = ref<WsUploadRecord | null>(null)
const failures = ref<WsCleanupFailure[]>([])
const tab = ref<'files' | 'cleanup'>('files')
const page = ref(1)
const pageSize = ref(3)
const loading = ref(false)
const removing = new Set<string>()
const dragging = ref(false)
const now = ref(Date.now())
let timer: ReturnType<typeof setInterval> | undefined
let observer: ResizeObserver | undefined
let polling = false
let dragDepth = 0
type Row = { kind: 'job'; job: WsJob } | { kind: 'record'; record: WsUploadRecord }
const rows = computed<Row[]>(() => {
  const ids = new Set(manager.jobs.value.flatMap((job) => job.session ? [job.session.id] : []))
  return [
    ...manager.jobs.value.map((job): Row => ({ kind: 'job', job })),
    ...manager.records.value.filter((record) => !ids.has(record.id)).map((record): Row => ({ kind: 'record', record })),
  ]
})
const count = computed(() => tab.value === 'files' ? rows.value.length : failures.value.length)
const pages = computed(() => Math.max(1, Math.ceil(count.value / pageSize.value)))
const start = computed(() => (page.value - 1) * pageSize.value)
const visible = computed(() => rows.value.slice(start.value, start.value + pageSize.value))
const visibleFailures = computed(() => failures.value.slice(start.value, start.value + pageSize.value))
const canNext = computed(() => page.value < pages.value || (tab.value === 'files' && manager.hasMore.value))
const labels = { queued: '等待上传', hashing: '校验文件', uploading: '上传中', merging: '合并校验', paused: '已暂停' }
watch(pages, (value) => { page.value = Math.min(page.value, value) })
function measure() {
  if (!listBody.value) return
  const style = getComputedStyle(listBody.value)
  const rowHeight = Number.parseFloat(style.getPropertyValue('--row-height')) || 114
  const padding = Number.parseFloat(style.paddingTop) + Number.parseFloat(style.paddingBottom)
  pageSize.value = Math.max(1, Math.floor((listBody.value.clientHeight - padding) / rowHeight))
}
function format(bytes: number) {
  if (bytes < 1024) return Math.round(bytes) + ' B'
  const units = ['KB', 'MB', 'GB', 'TB']
  let value = bytes / 1024, index = 0
  while (value >= 1024 && index < units.length - 1) { value /= 1024; index++ }
  return value.toFixed(1) + ' ' + units[index]
}
function percent(loaded: number, size: number) { return size ? Math.min(100, Math.floor(loaded * 100 / size)) : 0 }
function saved(record: WsUploadRecord) {
  if (record.status === 'COMPLETED') return record.size
  return [...new Set(record.uploadedParts)].reduce((sum, index) =>
    index >= 0 && index < record.partCount ? sum + Math.min(record.partSize, record.size - index * record.partSize) : sum, 0)
}
function full(record: WsUploadRecord) { return record.status === 'UPLOADING' && record.partCount > 0 && saved(record) === record.size }
function elapsed(job: WsJob) { return Math.max(0, Math.floor((now.value - job.startedAt) / 1000)) + ' 秒' }
function resultText(id: string) {
  const result = manager.results.value.get(id)
  return result ? '本次耗时 ' + result.seconds.toFixed(1) + ' 秒 · 平均 ' + format(result.average) + '/s' : ''
}
function loginForResume() {
  if (hasInteractiveLogin()) return true
  ElMessage.info('继续已有任务前请重新登录')
  void router.push({ name: 'login', query: { redirect: '/ws-uploads' } })
  return false
}
function selectFiles(files: FileList | File[]) {
  page.value = 1; tab.value = 'files'
  for (const file of Array.from(files)) {
    try { manager.add(file) } catch (error) { ElMessage.error(getErrorMessage(error)) }
  }
}
function selected(event: Event) {
  const input = event.target as HTMLInputElement
  if (input.files) selectFiles(input.files)
  input.value = ''
}
function chooseResume(record: WsUploadRecord) {
  if (!loginForResume()) return
  target.value = record; resumePicker.value?.click()
}
function resumed(event: Event) {
  const input = event.target as HTMLInputElement, file = input.files?.[0], record = target.value
  if (file && record) {
    if (file.size !== record.size) ElMessage.error('所选文件大小与原文件不一致')
    else try { manager.add(file, record); page.value = 1 } catch (error) { ElMessage.error(getErrorMessage(error)) }
  }
  input.value = ''; target.value = null
}
function continueJob(job: WsJob) {
  if (manager.hasFile(job.key)) manager.resume(job.key)
  else if (job.session) chooseResume(job.session)
}
async function remove(id: string, key?: string) {
  const token = key || id
  if (removing.has(token)) return
  removing.add(token)
  try {
    await manager.remove(id, key)
    ElMessage.success('已取消或删除')
  } catch (error) { ElMessage.error(getErrorMessage(error)) }
  finally { removing.delete(token) }
}
async function download(record: WsUploadRecord) {
  try {
    const url = await wsUploadApi.download(record.id)
    const link = document.createElement('a')
    link.href = url; link.download = record.name
    document.body.appendChild(link); link.click(); link.remove()
  } catch (error) { ElMessage.error(getErrorMessage(error)) }
}
function merge(record: WsUploadRecord) {
  if (loginForResume()) { manager.merge(record); page.value = 1 }
}
async function checkFailures() {
  if (tab.value !== 'cleanup' || polling) return
  polling = true
  try { failures.value = await wsUploadApi.cleanupFailures() }
  catch { /* Retry on the next poll. */ }
  finally { polling = false }
}
async function retry(id: string) {
  try { await wsUploadApi.retryCleanup(id); await checkFailures(); ElMessage.success('已加入清理队列') }
  catch (error) { ElMessage.error(getErrorMessage(error)) }
}
async function next() {
  if (!canNext.value || loading.value) return
  const nextPage = page.value + 1
  if (tab.value === 'files' && nextPage * pageSize.value > rows.value.length && manager.hasMore.value) {
    const fillCurrentPage = page.value * pageSize.value > rows.value.length
    loading.value = true
    try { await manager.loadMore() }
    catch (error) { ElMessage.error(getErrorMessage(error)); return }
    finally { loading.value = false }
    if (fillCurrentPage) return
  }
  if (nextPage <= pages.value) page.value = nextPage
}
function switchTab(value: 'files' | 'cleanup') {
  tab.value = value; page.value = 1
  if (value === 'cleanup') void checkFailures()
}
function enter(event: DragEvent) {
  if (event.dataTransfer?.types.includes('Files')) { dragDepth++; dragging.value = true }
}
function leave() { if (--dragDepth <= 0) { dragDepth = 0; dragging.value = false } }
function drop(event: DragEvent) {
  dragDepth = 0; dragging.value = false
  if (event.dataTransfer?.files) selectFiles(event.dataTransfer.files)
}
onMounted(() => {
  if ('ResizeObserver' in window && listBody.value) {
    observer = new ResizeObserver(measure); observer.observe(listBody.value)
  }
  window.addEventListener('resize', measure); measure()
  void manager.refresh().catch((error) => ElMessage.error(getErrorMessage(error)))
  timer = setInterval(() => {
    now.value = Date.now()
  }, 1000)
})
onUnmounted(() => { clearInterval(timer); observer?.disconnect(); window.removeEventListener('resize', measure) })
</script>

<template>
  <main class="ws-page">
    <div class="ws-inner">
      <button class="back" type="button" @click="router.push('/')">← 返回工作台</button>
      <section class="ws-panel setup">
        <div class="drop" :class="{ dragging }" @dragenter.prevent="enter" @dragover.prevent
             @dragleave.prevent="leave" @drop.prevent="drop">
          <div><h1>WebSocket 文件上传</h1><p>拖放文件或一次选择多个文件，单文件最大 20 GiB</p></div>
          <button class="primary" type="button" @click="picker?.click()">选择文件</button>
          <input ref="picker" type="file" multiple hidden @change="selected" />
          <input ref="resumePicker" type="file" hidden @change="resumed" />
        </div>
        <div class="options">
          <label>同时上传文件
            <select :value="manager.concurrency.value" @change="manager.setConcurrency(Number(($event.target as HTMLSelectElement).value))">
              <option v-for="n in 5" :key="n" :value="n">{{ n }} 个</option>
            </select>
          </label>
          <label>每个文件分片并发
            <select :value="manager.partConcurrency.value" @change="manager.setPartConcurrency(Number(($event.target as HTMLSelectElement).value))">
              <option v-for="n in 6" :key="n" :value="n">{{ n }} 个</option>
            </select>
          </label>
          <span>每个并发分片使用独立 WS 连接，设置在开始或续传时生效</span>
          <button type="button" class="notify" @click="enableWsNotifications">
            {{ wsNotificationPermission === 'granted' ? '桌面通知已开启' : '开启桌面通知' }}
          </button>
        </div>
      </section>
      <section class="ws-panel records">
        <nav class="tabs" aria-label="WebSocket 文件管理">
          <button type="button" :class="{ selected: tab === 'files' }" @click="switchTab('files')">文件记录</button>
          <button type="button" :class="{ selected: tab === 'cleanup' }" @click="switchTab('cleanup')">清理异常 {{ failures.length ? '· ' + failures.length : '' }}</button>
        </nav>
        <div ref="listBody" class="body">
          <template v-if="tab === 'files'">
            <p v-if="!rows.length" class="empty">暂无文件记录</p>
            <article v-for="row in visible" :key="row.kind === 'job' ? row.job.key : row.record.id" class="row"
                     :class="'state-' + (row.kind === 'job' ? row.job.phase : row.record.status === 'COMPLETED' ? 'completed' : full(row.record) ? 'merging' : 'paused')">
              <template v-if="row.kind === 'job'">
                <div class="info">
                  <strong :title="row.job.name">{{ row.job.name }}</strong>
                  <small>{{ format(row.job.size) }} · <span class="state-label">{{ labels[row.job.phase] }}</span> · {{ percent(row.job.loaded, row.job.size) }}%
                    <template v-if="row.job.phase === 'uploading' && row.job.rate"> · {{ format(row.job.rate) }}/s</template>
                    · {{ elapsed(row.job) }}
                  </small>
                  <div class="bar"><i :style="{ width: percent(row.job.loaded, row.job.size) + '%' }"></i></div>
                  <div v-if="row.job.phase === 'uploading' && row.job.lanes?.length" class="lanes">
                    <div v-for="(lane, index) in row.job.lanes" :key="index" class="lane">
                      <span>WS {{ index + 1 }} · {{ percent(lane.loaded, lane.total) }}%</span>
                      <div class="lane-track" role="progressbar" :aria-label="'WS ' + (index + 1)"
                           :aria-valuenow="percent(lane.loaded, lane.total)" aria-valuemin="0" aria-valuemax="100">
                        <i :style="{ width: percent(lane.loaded, lane.total) + '%' }"></i>
                      </div>
                    </div>
                  </div>
                  <small v-if="row.job.error" class="error">{{ row.job.error }}</small>
                </div>
                <div class="actions">
                  <button v-if="row.job.phase === 'paused'" @click="continueJob(row.job)">继续</button>
                  <button v-else-if="row.job.phase !== 'merging'" @click="manager.pause(row.job.key)">暂停</button>
                  <button v-if="row.job.phase !== 'merging' && row.job.error && row.job.session" @click="chooseResume(row.job.session)">重选文件</button>
                  <button v-if="row.job.phase !== 'merging'" class="danger" @click="remove(row.job.session?.id || '', row.job.key)">取消</button>
                </div>
              </template>
              <template v-else>
                <div class="info">
                  <strong :title="row.record.name">{{ row.record.name }}</strong>
                  <small>{{ format(row.record.size) }} · <span class="state-label">{{ row.record.status === 'COMPLETED' ? '已完成' : full(row.record) ? '待合并' : '未完成' }}</span> · {{ percent(saved(row.record), row.record.size) }}%</small>
                  <div class="bar"><i :style="{ width: percent(saved(row.record), row.record.size) + '%' }"></i></div>
                  <small v-if="manager.results.value.has(row.record.id)">{{ resultText(row.record.id) }}</small>
                </div>
                <div class="actions">
                  <button v-if="row.record.status === 'COMPLETED'" @click="download(row.record)">下载</button>
                  <button v-else-if="full(row.record)" @click="merge(row.record)">手动合并</button>
                  <button v-else @click="chooseResume(row.record)">续传</button>
                  <button class="danger" @click="remove(row.record.id)">删除</button>
                </div>
              </template>
            </article>
          </template>
          <template v-else>
            <p v-if="!failures.length" class="empty">暂无清理异常</p>
            <article v-for="item in visibleFailures" :key="item.id" class="row">
              <div class="info"><strong>{{ item.name }}</strong><small class="error">清理失败，已尝试 {{ item.attempts }} 次</small></div>
              <div class="actions"><button @click="retry(item.id)">重新清理</button></div>
            </article>
          </template>
        </div>
        <footer>
          <span>{{ tab === 'files' ? 'WebSocket 传输' : '后台最多尝试 3 次' }}</span>
          <button v-if="tab === 'cleanup'" type="button" @click="checkFailures">刷新异常</button>
          <div class="controls">
            <button :disabled="page <= 1 || loading" @click="page--">上一页</button>
            <span>{{ page }} / {{ pages }}{{ tab === 'files' && manager.hasMore.value ? '+' : '' }}</span>
            <button :disabled="!canNext || loading" @click="next">下一页</button>
          </div>
        </footer>
      </section>
    </div>
  </main>
</template>

<style scoped>
.ws-page { height: 100vh; height: 100dvh; overflow: hidden; padding: 20px; background: #f1f5fa; color: #24364d; }
.ws-inner { height: 100%; max-width: 1000px; margin: auto; display: flex; flex-direction: column; gap: 12px; }
button, select { font: inherit; }
button { cursor: pointer; }
button:disabled { opacity: .55; cursor: default; }
.back { align-self: flex-start; border: 0; background: none; color: #42658b; padding: 0; font-size: 14px; }
.ws-panel { background: white; border: 1px solid #d8e3ef; border-radius: 16px; padding: 14px; box-shadow: 0 4px 18px #263e6010; }
.setup { flex-shrink: 0; }
.drop { display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 16px; border: 1.5px dashed #9bb7d8; border-radius: 12px; background: #f1f7ff; }
.drop.dragging { background: #dfecff; border-color: #437cb8; }
h1, h2, p { margin: 0; }
h1 { font-size: 20px; }
.drop p, .options, small, footer { font-size: 13px; color: #63768b; }
.primary { border: 0; border-radius: 8px; background: #346ca8; color: white; padding: 9px 16px; white-space: nowrap; }
.options { display: flex; align-items: center; flex-wrap: wrap; gap: 10px 16px; padding-top: 12px; }
select, .controls button, .actions button { border: 1px solid #d2dfec; border-radius: 7px; background: white; color: #365b81; padding: 5px 9px; }
select { margin-left: 6px; }
.notify { border: 1px solid #d2dfec; border-radius: 7px; background: white; color: #365b81; padding: 5px 9px; }
.records { flex: 1; min-height: 0; display: flex; flex-direction: column; }
.tabs { display: flex; gap: 6px; border-bottom: 1px solid #e0e8f1; padding-bottom: 8px; }
.tabs button { border: 0; background: transparent; border-radius: 8px; color: #526a84; padding: 8px 12px; }
.tabs .selected { background: #e5effc; color: #285b98; font-weight: 600; }
.body { --row-height: 114px; flex: 1; min-height: 0; overflow: hidden; padding: 6px 0 10px; }
.row { height: var(--row-height); display: flex; align-items: center; gap: 10px; border-bottom: 1px solid #e5ebf2; }
.row:last-child { border-bottom: 0; }
.info { flex: 1; min-width: 0; }
.info strong, .info small { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.info small { margin-top: 3px; }
.bar { height: 5px; background: #e2eaf4; border-radius: 8px; margin-top: 6px; overflow: hidden; }
.bar i { display: block; height: 100%; background: #407cbe; border-radius: inherit; }
.state-completed { --state-color: #27845d; }
.state-hashing { --state-color: #aa7118; }
.state-merging { --state-color: #8055ae; }
.state-paused, .state-queued { --state-color: #748294; }
.state-label { color: var(--state-color, #407cbe); }
.row .bar i { background: var(--state-color, #407cbe); }
.lanes { display: flex; gap: 8px; margin-top: 6px; }
.lane { flex: 1; min-width: 0; color: #63768b; font-size: 11px; line-height: 1.2; }
.lane span { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.lane-track { height: 3px; margin-top: 3px; border-radius: 4px; background: #e2eaf4; overflow: hidden; }
.lane-track i { display: block; height: 100%; background: #6195ce; border-radius: inherit; }
.actions, .controls { display: flex; align-items: center; gap: 6px; }
.actions button, .controls button { white-space: nowrap; font-size: 13px; }
.danger, .actions .danger, .error { color: #b84343; }
footer { display: flex; align-items: center; justify-content: space-between; padding-top: 8px; flex-shrink: 0; }
footer > button { border: 1px solid #d2dfec; border-radius: 7px; background: white; color: #365b81; padding: 5px 9px; }
.empty { padding: 18px 8px; text-align: center; color: #73869b; font-size: 14px; }
@media (max-width: 600px) {
  .ws-page { padding: 10px; }
  .ws-inner { gap: 8px; }
  .ws-panel, .drop { padding: 10px; }
  .drop p, .options span, footer > span { display: none; }
  h1 { font-size: 16px; }
  footer { justify-content: flex-end; }
  .actions { gap: 3px; }
  .actions button { padding: 4px 5px; }
  .lanes { gap: 3px; }
}
@media (max-height: 549px) {
  .ws-page { padding: 6px 10px; }
  .ws-inner { gap: 6px; }
  .ws-panel, .drop { padding: 6px 9px; }
  .drop p, .options span { display: none; }
  .options { padding-top: 4px; }
  .body { --row-height: 102px; padding: 3px 0 6px; }
  .tabs { padding-bottom: 3px; }
  .tabs button { padding: 4px 8px; }
  footer { padding-top: 3px; }
}
</style>
