import { WS_PART_SIZE, type WsCommand, type WsEvent, type WsLaneProgress } from './protocol'

const scope = globalThis as unknown as {
  onmessage: (event: MessageEvent<WsCommand>) => void
  postMessage: (event: WsEvent) => void
}
let file: File | null = null
let hashes: Uint8Array[] = []
const sockets = new Set<WebSocket>()
let generation = 0
function stop() {
  generation++
  for (const socket of sockets) socket.close()
  sockets.clear()
}
function hex(bytes: Uint8Array) {
  return Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('')
}
async function hash(selected: File) {
  if (!crypto.subtle) throw new Error('文件校验需要 HTTPS 或 localhost')
  file = selected
  hashes = []
  const count = Math.ceil(selected.size / WS_PART_SIZE)
  const combined = new Uint8Array(count * 32)
  let last = 0
  for (let i = 0; i < count; i++) {
    const end = Math.min(selected.size, (i + 1) * WS_PART_SIZE)
    const bytes = await selected.slice(i * WS_PART_SIZE, end).arrayBuffer()
    const digest = new Uint8Array(await crypto.subtle.digest('SHA-256', bytes))
    hashes.push(digest)
    combined.set(digest, i * 32)
    if (performance.now() - last > 250 || end === selected.size) {
      scope.postMessage({ type: 'hash-progress', loaded: end })
      last = performance.now()
    }
  }
  scope.postMessage({ type: 'hashed', fingerprint: hex(new Uint8Array(await crypto.subtle.digest('SHA-256', combined))) })
}
type Reply = { type: string; index?: number; message?: string }
class SocketFailure extends Error {}
function receive(ws: WebSocket, timeout: number, send?: () => void): Promise<Reply> {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => finish(new SocketFailure('WebSocket 响应超时')), timeout)
    function finish(error?: Error, reply?: Reply) {
      clearTimeout(timer)
      ws.onmessage = ws.onerror = ws.onclose = null
      if (error) reject(error)
      else resolve(reply!)
    }
    ws.onmessage = (event) => {
      try {
        const reply = JSON.parse(String(event.data)) as Reply
        if (reply.type === 'error') finish(new Error(reply.message || '上传失败'))
        else if (reply.type === 'busy') finish(new SocketFailure(reply.message || '上传服务繁忙'))
        else finish(undefined, reply)
      } catch { finish(new Error('WebSocket 响应无效')) }
    }
    ws.onerror = () => finish(new SocketFailure('WebSocket 连接失败'))
    ws.onclose = () => finish(new SocketFailure('WebSocket 连接已断开'))
    try {
      if (send && ws.readyState !== WebSocket.OPEN) throw new Error('连接已关闭')
      send?.()
    } catch { finish(new SocketFailure('WebSocket 发送失败')) }
  })
}
async function uploadParts(connections: WebSocket[], selected: File, uploadedParts: number[], run: number) {
  const uploaded = new Set(uploadedParts)
  const lanes: WsLaneProgress[] = connections.map(() => ({ loaded: 0, total: 0 }))
  let loaded = 0
  for (let index = 0; index < hashes.length; index++) {
    const size = Math.min(WS_PART_SIZE, selected.size - index * WS_PART_SIZE)
    const lane = lanes[index % lanes.length]!
    lane.total += size
    if (uploaded.has(index)) { lane.loaded += size; loaded += size }
  }
  const report = (reset = false) => scope.postMessage({
    type: 'progress', loaded, reset, lanes: lanes.map((lane) => ({ ...lane })),
  })
  report(true)
  async function lane(ws: WebSocket, laneIndex: number) {
    for (let index = laneIndex; index < hashes.length && run === generation; index += connections.length) {
      if (uploaded.has(index)) continue
      const bytes = new Uint8Array(await selected.slice(index * WS_PART_SIZE, (index + 1) * WS_PART_SIZE).arrayBuffer())
      if (run !== generation) return
      const frame = new Uint8Array(36 + bytes.length)
      new DataView(frame.buffer).setUint32(0, index)
      frame.set(hashes[index]!, 4); frame.set(bytes, 36)
      const ack = await receive(ws, 120000, () => ws.send(frame))
      if (run !== generation) return
      if (ack.type !== 'ack' || ack.index !== index) throw new Error('分片确认无效')
      loaded += bytes.length
      lanes[laneIndex]!.loaded += bytes.length
      report()
    }
  }
  await Promise.all(connections.map(lane))
}
async function transfer(urls: string[], uploadedParts: number[] | null) {
  stop()
  const run = generation
  const connections = urls.map((url) => {
    const ws = new WebSocket(url)
    sockets.add(ws)
    return ws
  })
  const selected = file
  const ready = await Promise.all(connections.map((ws) => receive(ws, 30000)))
  if (ready.some((reply) => reply.type !== 'ready')) throw new Error('WebSocket 未就绪')
  if (uploadedParts !== null) {
    if (!selected || !hashes.length) throw new Error('请先校验文件')
    await uploadParts(connections, selected, uploadedParts, run)
  }
  if (run !== generation) return
  if (uploadedParts !== null) {
    for (const ws of connections) ws.close()
    sockets.clear()
    scope.postMessage({ type: 'uploaded' })
    return
  }
  const ws = connections[0]!
  scope.postMessage({ type: 'merging' })
  const result = await receive(ws, 20 * 60 * 1000, () => ws.send('complete'))
  if (result.type !== 'completed') throw new Error('合并响应无效')
  ws.close()
  if (run === generation) { sockets.clear(); scope.postMessage({ type: 'done' }) }
}
scope.onmessage = (event) => {
  const command = event.data
  if (command.type === 'pause') { stop(); return }
  if (command.type === 'hash') {
    void hash(command.file).catch((error: Error) => scope.postMessage({ type: 'error', message: error.message }))
  } else {
    const run = generation + 1
    void transfer(command.type === 'upload' ? command.urls : [command.url],
      command.type === 'upload' ? command.uploadedParts : null).catch((error: Error) => {
      if (generation === run) {
        stop()
        scope.postMessage({ type: 'error', message: error.message, retryable: error instanceof SocketFailure })
      }
    })
  }
}
