import { CHUNK_SIZE, type WorkerCommand, type WorkerEvent } from './types'

const scope = globalThis as unknown as {
  onmessage: (event: MessageEvent<WorkerCommand>) => void
  postMessage: (event: WorkerEvent) => void
}
let file: File | null = null
let hashes: string[] = []
let generation = 0
let concurrency = 3
const requests = new Set<XMLHttpRequest>()

function stop() {
  generation++
  for (const request of requests) request.abort()
  requests.clear()
}

function hex(bytes: Uint8Array) {
  return Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('')
}

async function hashFile(selected: File) {
  if (!globalThis.crypto?.subtle) throw new Error('文件校验需要 HTTPS 或 localhost')
  file = selected
  hashes = []
  const count = Math.ceil(selected.size / CHUNK_SIZE)
  const combined = new Uint8Array(count * 32)
  for (let index = 0; index < count; index++) {
    const end = Math.min(selected.size, (index + 1) * CHUNK_SIZE)
    const bytes = await selected.slice(index * CHUNK_SIZE, end).arrayBuffer()
    const digest = new Uint8Array(await crypto.subtle.digest('SHA-256', bytes))
    combined.set(digest, index * 32)
    hashes.push(hex(digest))
    scope.postMessage({ type: 'hash-progress', loaded: end })
  }
  scope.postMessage({ type: 'hashed', fingerprint: hex(new Uint8Array(await crypto.subtle.digest('SHA-256', combined))) })
}

function sendPart(command: Extract<WorkerCommand, { type: 'start' }>, index: number,
                  selected: File, onProgress: (loaded: number) => void): Promise<void> {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest()
    requests.add(xhr)
    const finish = () => requests.delete(xhr)
    xhr.open('PUT', command.apiBase + '/uploads/' + command.id + '/parts/' + index)
    xhr.timeout = 120000
    xhr.setRequestHeader('Authorization', 'Bearer ' + command.token)
    xhr.setRequestHeader('X-Requested-With', 'joykit')
    xhr.setRequestHeader('Content-Type', 'application/octet-stream')
    xhr.setRequestHeader('X-Chunk-SHA256', hashes[index] || '')
    xhr.upload.onprogress = (event) => onProgress(event.loaded)
    xhr.onload = () => {
      finish()
      if (xhr.status >= 200 && xhr.status < 300) resolve()
      else {
        let message = '分片上传失败'
        try { message = JSON.parse(xhr.responseText).message || message } catch { /* non JSON response */ }
        reject({ status: xhr.status, message })
      }
    }
    xhr.onerror = xhr.ontimeout = xhr.onabort = () => {
      finish()
      reject({ status: 0, message: '网络中断或请求超时' })
    }
    xhr.send(selected.slice(index * CHUNK_SIZE, Math.min(selected.size, (index + 1) * CHUNK_SIZE)))
  })
}

function start(command: Extract<WorkerCommand, { type: 'start' }>) {
  stop()
  const run = generation
  const selected = file
  if (!selected) throw new Error('请先选择文件')
  concurrency = Math.max(1, Math.min(6, command.concurrency))
  const uploaded = new Set(command.uploadedParts)
  const sizeOf = (index: number) => Math.min(CHUNK_SIZE, selected.size - index * CHUNK_SIZE)
  let acknowledged = [...uploaded].reduce((sum, index) => sum + sizeOf(index), 0)
  const pending = hashes.map((_, index) => index).filter((index) => !uploaded.has(index))
  const progress = new Map<number, number>()
  let active = 0
  let failed = false
  const report = () => scope.postMessage({
    type: 'progress', loaded: Math.min(selected.size, acknowledged + [...progress.values()].reduce((a, b) => a + b, 0)),
  })
  async function upload(index: number) {
    for (let attempt = 0; ; attempt++) {
      try {
        await sendPart(command, index, selected!, (loaded) => {
          if (generation !== run) return
          progress.set(index, loaded)
          report()
        })
        return
      } catch (error) {
        const status = (error as { status?: number }).status ?? 0
        if (generation !== run || attempt >= 3 || (status !== 0 && status !== 408 && status !== 429 && status < 500)) throw error
        progress.delete(index)
        report()
        await new Promise((resolve) => setTimeout(resolve, 500 * 2 ** attempt))
        if (generation !== run) throw error
      }
    }
  }
  function pump() {
    if (generation !== run || failed) return
    while (active < concurrency && pending.length) {
      const index = pending.shift()!
      active++
      void upload(index).then(() => {
        if (generation !== run) return
        progress.delete(index)
        acknowledged += sizeOf(index)
        report()
      }).catch((error: { status?: number; message?: string }) => {
        if (generation !== run || failed) return
        failed = true
        stop()
        scope.postMessage({ type: 'error', status: error.status ?? 0, message: error.message || '上传失败' })
      }).finally(() => {
        if (generation !== run) return
        active--
        pump()
      })
    }
    if (!active && !pending.length) scope.postMessage({ type: 'done' })
  }
  resumePump = pump
  report()
  pump()
}

let resumePump: (() => void) | null = null
scope.onmessage = (event) => {
  try {
    const command = event.data
    if (command.type === 'hash') {
      void hashFile(command.file).catch((error: Error) => scope.postMessage({ type: 'error', status: 0, message: error.message }))
    } else if (command.type === 'start') start(command)
    else if (command.type === 'pause') { stop(); resumePump = null }
    else if (command.type === 'concurrency') {
      concurrency = Math.max(1, Math.min(6, command.value))
      resumePump?.()
    }
  } catch (error) {
    scope.postMessage({ type: 'error', status: 0, message: error instanceof Error ? error.message : '上传失败' })
  }
}
