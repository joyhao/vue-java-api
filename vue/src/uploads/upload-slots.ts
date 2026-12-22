// Leave room for ordinary API requests on browsers with per-origin connection limits.
const MAX_UPLOADS = 3
type Slot = { worker: Worker; id: number }
const active: Slot[] = []
let waiting: Slot[] = []
let foregroundRequests = 0

function drain() {
  if (foregroundRequests > 0) return
  while (active.length < MAX_UPLOADS && waiting.length) {
    const slot = waiting.shift()!
    active.push(slot)
    slot.worker.postMessage({ type: 'slot-granted', requestId: slot.id })
  }
}

export function requestSlot(worker: Worker, id: number) {
  if (active.some((slot) => slot.worker === worker && slot.id === id) ||
      waiting.some((slot) => slot.worker === worker && slot.id === id)) return
  waiting.push({ worker, id })
  drain()
}

export function releaseSlot(worker: Worker, id?: number) {
  const matches = (slot: Slot) => slot.worker === worker && (id === undefined || slot.id === id)
  for (let index = active.length - 1; index >= 0; index--) {
    if (matches(active[index]!)) active.splice(index, 1)
  }
  waiting = waiting.filter((slot) => !matches(slot))
  drain()
}

export function beginForegroundRequest() { foregroundRequests++ }
export function endForegroundRequest() {
  foregroundRequests = Math.max(0, foregroundRequests - 1)
  drain()
}
