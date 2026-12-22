<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { uploadManager as manager, type UploadJob } from '@/uploads/manager'
import type { UploadSession } from '@/uploads/types'

const router = useRouter()
const picker = ref<HTMLInputElement>()
const resumePicker = ref<HTMLInputElement>()
const dialog = ref<HTMLDialogElement>()
const resumeTarget = ref<UploadSession | null>(null)
const removal = ref<{ key?: string; session?: UploadSession; name: string } | null>(null)
const busy = ref(false)
const dragging = ref(false)
let dragDepth = 0
const jobs = manager.jobs
const records = manager.visibleSessions
const concurrency = manager.fileConcurrency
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
function errorText(error: unknown) {
  const response = (error as { response?: { data?: { message?: string } } })?.response
  return response?.data?.message || (error instanceof Error ? error.message : '操作失败，请稍后重试')
}
async function run(action: () => Promise<unknown>) {
  try { await action() } catch (error) { ElMessage.error(errorText(error)) }
}
function downloadRecord(record: UploadSession) { void run(() => manager.download(record)) }
function addFiles(list: FileList | File[]) {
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
onMounted(() => { void run(() => manager.refreshList()) })
</script>

<template>
  <main class="upload-page">
    <div class="page-inner">
      <header class="page-heading">
        <button class="back" type="button" @click="router.push('/')">← 返回首页</button>
        <div class="eyebrow">FILE WORKSPACE</div>
        <h1>文件上传</h1>
        <p>集中管理文件上传、续传与下载。</p>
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
          <span class="hint">每个文件按顺序上传分片，多个文件可同时上传</span>
          <button class="secondary" type="button" @click="run(enableNotifications)">开启桌面通知</button>
        </div>
      </section>

      <section class="panel list-panel">
        <div class="section-heading"><div><h2>上传队列</h2><p>正在处理 {{ activeCount }} 个文件</p></div><span class="count">{{ jobs.length }}</span></div>
        <p v-if="!jobs.length" class="empty">暂无上传任务，选择文件后将在这里显示进度。</p>
        <article v-for="job in jobs" :key="job.key" class="file-row">
          <div class="file-icon" aria-hidden="true">↑</div>
          <div class="file-info">
            <div class="filename" :title="job.name">{{ job.name }}</div>
            <div class="meta">{{ size(job.size) }} · {{ phases[job.phase] }} · {{ percent(job) }}%</div>
            <div class="track"><div :style="{ width: percent(job) + '%' }"></div></div>
            <div v-if="job.error" class="error">{{ job.error }}</div>
          </div>
          <div class="actions">
            <button v-if="job.phase === 'paused'" type="button" @click="manager.hasFile(job.key) ? manager.resume(job.key) : job.session && chooseResume(job.session)">继续</button>
            <button v-else-if="job.phase !== 'completing'" type="button" @click="manager.pause(job.key)">暂停</button>
            <button v-if="job.phase !== 'completing'" class="danger-link" type="button" @click="askRemove({ key: job.key, name: job.name })">取消</button>
          </div>
        </article>
      </section>

      <section class="panel list-panel">
        <div class="section-heading"><div><h2>文件记录</h2><p>重新登录后可选择原文件继续上传</p></div></div>
        <p v-if="!records.length" class="empty">暂无文件记录</p>
        <article v-for="record in records" :key="record.id" class="file-row">
          <div class="file-icon" aria-hidden="true">▤</div>
          <div class="file-info">
            <div class="filename" :title="record.name">{{ record.name }}</div>
            <div class="meta">{{ size(record.size) }} · {{ record.status === 'COMPLETED' ? '已完成' : '未完成' }}</div>
          </div>
          <div class="actions">
            <button v-if="record.status === 'COMPLETED'" type="button" @click="downloadRecord(record)">下载</button>
            <button v-else-if="record.status === 'UPLOADING'" type="button" @click="chooseResume(record)">续传</button>
            <button class="danger-link" type="button" @click="askRemove({ session: record, name: record.name })">删除</button>
          </div>
        </article>
        <button v-if="records.length >= 50" class="secondary more" type="button" @click="run(manager.loadMore)">加载更多</button>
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
.upload-page { min-height: 100vh; background: #f3f6f5; color: #20332e; padding: 36px 20px 64px; box-sizing: border-box; }
.page-inner { max-width: 1000px; margin: 0 auto; }
.page-heading { margin-bottom: 26px; }
.back { padding: 0; border: 0; color: #48685d; background: none; cursor: pointer; margin-bottom: 24px; font-size: 14px; }
.eyebrow { color: #407361; font-size: 11px; font-weight: 700; letter-spacing: .18em; }
h1, h2, p { margin: 0; }
h1 { font-size: 34px; letter-spacing: -.04em; margin: 6px 0; }
.page-heading p, .section-heading p, .drop-zone p { color: #63766e; font-size: 14px; }
.panel { background: white; border: 1px solid #dce5e0; border-radius: 18px; box-shadow: 0 4px 18px #243e3010; margin-bottom: 18px; overflow: hidden; }
.upload-panel { padding: 20px; }
.drop-zone { display: flex; align-items: center; flex-direction: column; justify-content: center; padding: 34px 16px; border: 1.5px dashed #9bb8aa; border-radius: 13px; background: #f5faf7; text-align: center; transition: background .15s, border-color .15s; }
.drop-zone.dragging { background: #e0f2e8; border-color: #237353; }
.upload-icon { width: 54px; height: 54px; display: grid; place-items: center; border-radius: 16px; background: #dcefe4; color: #216b4e; margin-bottom: 15px; }
.upload-icon svg { width: 30px; height: 30px; }
.drop-zone h2 { font-size: 21px; margin-bottom: 6px; }
button, select { font: inherit; }
button { cursor: pointer; }
.primary, .destructive { border: 0; border-radius: 9px; padding: 10px 21px; color: white; font-weight: 600; }
.primary { background: #236c50; margin-top: 18px; }
.primary:hover { background: #18553d; }
.hidden { display: none; }
.settings { display: flex; align-items: center; flex-wrap: wrap; gap: 12px 18px; padding: 18px 2px 0; font-size: 14px; }
.settings label { display: flex; align-items: center; gap: 9px; font-weight: 600; }
select, .secondary { background: white; border: 1px solid #cedbd3; border-radius: 8px; padding: 7px 12px; color: #315346; }
.hint { color: #65796f; font-size: 12px; flex: 1; }
.list-panel { padding: 22px; }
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
  .upload-page { padding: 20px 12px 40px; }
  .upload-panel, .list-panel { padding: 14px; }
  .file-row { flex-wrap: wrap; }
  .actions { margin-left: auto; }
}
</style>
