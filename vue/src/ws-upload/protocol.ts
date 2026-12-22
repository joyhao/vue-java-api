export const WS_PART_SIZE = 4 * 1024 * 1024
export const WS_MAX_SIZE = 20 * 1024 * 1024 * 1024
export interface WsUploadRecord {
  id: string
  name: string
  size: number
  fingerprint: string
  partSize: number
  partCount: number
  status: 'UPLOADING' | 'COMPLETED' | 'CANCELED'
  uploadedParts: number[]
}
export interface WsLaneProgress { loaded: number; total: number }
export type WsCommand =
  | { type: 'hash'; file: File }
  | { type: 'upload'; urls: string[]; uploadedParts: number[] }
  | { type: 'merge'; url: string }
  | { type: 'pause' }
export type WsEvent =
  | { type: 'hash-progress'; loaded: number }
  | { type: 'hashed'; fingerprint: string }
  | { type: 'progress'; loaded: number; reset?: boolean; lanes?: WsLaneProgress[] }
  | { type: 'uploaded' }
  | { type: 'merging' }
  | { type: 'done' }
  | { type: 'error'; message: string; retryable?: boolean }
