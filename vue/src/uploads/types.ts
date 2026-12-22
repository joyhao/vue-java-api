export interface UploadSession {
  id: string
  name: string
  size: number
  fingerprint: string
  chunkSize: number
  chunkCount: number
  status: 'UPLOADING' | 'COMPLETED' | 'CANCELED' | 'EXPIRED'
  uploadedParts: number[]
  expiresAt: string
  updatedAt: string
}

export const CHUNK_SIZE = 4 * 1024 * 1024
export const MAX_FILE_SIZE = 20 * 1024 * 1024 * 1024
export const UPLOAD_LOGIN_REQUIRED = '继续已有上传任务前请重新登录'

export type WorkerCommand =
  | { type: 'hash'; file: File }
  | { type: 'start'; id: string; apiBase: string; token: string; uploadedParts: number[]; concurrency: number }
  | { type: 'pause' }
  | { type: 'concurrency'; value: number }
  | { type: 'slot-granted'; requestId: number }

export type WorkerEvent =
  | { type: 'hash-progress'; loaded: number }
  | { type: 'hashed'; fingerprint: string }
  | { type: 'progress'; loaded: number }
  | { type: 'done' }
  | { type: 'slot-request'; requestId: number }
  | { type: 'slot-release'; requestId: number }
  | { type: 'error'; message: string; status: number }
