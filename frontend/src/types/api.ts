export type RiskTagType = 'success' | 'info' | 'warning' | 'danger' | 'primary'

export type IdLike = number | string

export interface ApiResponse<T = unknown> {
  code: number
  msg: string
  data?: T
  traceId?: string
  token?: string
  [extra: string]: unknown
}

export interface ApiErrorEnvelope {
  code: number
  msg: string
  traceId?: string
  detail?: unknown
}

export interface PageResult<T = unknown> {
  total: number
  rows: T[]
  code: number
  msg?: string
}

export interface RequestConfigOptions {
  isToken?: boolean
  repeatSubmit?: boolean
  [key: string]: unknown
}

export interface UploadRequestOptions {
  file: File
}
