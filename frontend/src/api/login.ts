import type { ApiResponse } from '@/types/api'
import type { UserInfoPayload } from '@/types/ehs'
import request from '@/utils/request'

export interface LoginResponse extends ApiResponse {
  token: string
}

export interface CaptchaResponse extends ApiResponse {
  captchaEnabled?: boolean
  uuid?: string
  img?: string
}

export interface UserInfoResponse extends ApiResponse, UserInfoPayload {}

export function login(
  username: string,
  password: string,
  code?: string,
  uuid?: string
): Promise<LoginResponse> {
  return request<LoginResponse>({
    url: '/login',
    headers: {
      isToken: false,
      repeatSubmit: false
    },
    method: 'post',
    data: { username, password, code, uuid }
  })
}

export function register(data: Record<string, unknown>): Promise<ApiResponse> {
  return request<ApiResponse>({
    url: '/register',
    headers: {
      isToken: false
    },
    method: 'post',
    data
  })
}

export function getInfo(): Promise<UserInfoResponse> {
  return request<UserInfoResponse>({
    url: '/getInfo',
    method: 'get'
  })
}

export function logout(): Promise<ApiResponse> {
  return request<ApiResponse>({
    url: '/logout',
    method: 'post'
  })
}

export function getCodeImg(): Promise<CaptchaResponse> {
  return request<CaptchaResponse>({
    url: '/captchaImage',
    headers: {
      isToken: false
    },
    method: 'get',
    timeout: 20000
  })
}
