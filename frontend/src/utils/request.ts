import axios, {
  type AxiosError,
  type AxiosRequestConfig,
  type AxiosResponse,
  type InternalAxiosRequestConfig
} from 'axios'
import { ElLoading, ElMessage, ElMessageBox, ElNotification } from 'element-plus'
import { saveAs } from 'file-saver'
import cache from '@/plugins/cache'
import { protectLargeIntegersInJson } from '@/schemas/ehsSchemas'
import useUserStore from '@/store/modules/user'
import type { ApiResponse } from '@/types/api'
import { getToken } from '@/utils/auth'
import errorCode from '@/utils/errorCode'
import { blobValidate, tansParams } from '@/utils/glihub'

let downloadLoadingInstance: ReturnType<typeof ElLoading.service> | null = null
export const isRelogin = { show: false }

axios.defaults.headers.common['Content-Type'] = 'application/json;charset=utf-8'

function safeJsonTransform(data: unknown): unknown {
  if (typeof data !== 'string') return data
  const trimmed = data.trim()
  if (!trimmed || (!trimmed.startsWith('{') && !trimmed.startsWith('['))) {
    return data
  }
  try {
    return JSON.parse(protectLargeIntegersInJson(data))
  } catch {
    return data
  }
}

const service = axios.create({
  baseURL: import.meta.env.VITE_APP_BASE_API,
  timeout: 10000,
  transformResponse: [safeJsonTransform]
})

interface SessionSubmitObj {
  url?: string
  data?: string
  time: number
}

service.interceptors.request.use(
  (config: InternalAxiosRequestConfig) => {
    const hdrObj = (config.headers || {}) as Record<string, unknown>
    const isToken = hdrObj.isToken === false
    const isRepeatSubmit = hdrObj.repeatSubmit === false
    if (getToken() && !isToken) {
      config.headers['Authorization'] = 'Bearer ' + getToken()
    }
    if (config.method === 'get' && config.params) {
      let url = (config.url || '') + '?' + tansParams(config.params)
      url = url.slice(0, -1)
      config.params = {}
      config.url = url
    }
    if (!isRepeatSubmit && (config.method === 'post' || config.method === 'put')) {
      const requestObj: SessionSubmitObj = {
        url: config.url,
        data: typeof config.data === 'object' ? JSON.stringify(config.data) : String(config.data ?? ''),
        time: new Date().getTime()
      }
      const sessionObj = cache.session.getJSON('sessionObj') as SessionSubmitObj | null | undefined
      if (!sessionObj) {
        cache.session.setJSON('sessionObj', requestObj)
      } else {
        const sUrl = sessionObj.url
        const sData = sessionObj.data
        const sTime = sessionObj.time
        const interval = 1000
        if (sData === requestObj.data && requestObj.time - sTime < interval && sUrl === requestObj.url) {
          const message = '数据正在处理，请勿重复提交'
          console.warn(`[${sUrl}]: ` + message)
          return Promise.reject(new Error(message))
        }
        cache.session.setJSON('sessionObj', requestObj)
      }
    }
    return config
  },
  (error: unknown) => {
    console.log(error)
    return Promise.reject(error)
  }
)

service.interceptors.response.use(
  (res: AxiosResponse<ApiResponse>) => {
    const respType = (res.request as { responseType?: string } | undefined)?.responseType
    if (respType === 'blob' || respType === 'arraybuffer') {
      return res.data as unknown as AxiosResponse
    }
    const payload = (res.data || {}) as ApiResponse
    const code = Number(payload.code || 200)
    const msg = errorCode[String(code)] || payload.msg || errorCode['default']
    if (code === 401) {
      if (!isRelogin.show) {
        isRelogin.show = true
        ElMessageBox.confirm('登录状态已过期，您可以继续留在该页面，或者重新登录', '系统提示', {
          confirmButtonText: '重新登录',
          cancelButtonText: '取消',
          type: 'warning'
        })
          .then(() => {
            isRelogin.show = false
            useUserStore()
              .logOut()
              .then(() => {
                location.href = '/index'
              })
          })
          .catch(() => {
            isRelogin.show = false
          })
      }
      return Promise.reject('无效的会话，或者会话已过期，请重新登录。')
    }
    if (code === 500) {
      ElMessage({
        message: msg,
        type: 'error'
      })
      return Promise.reject(new Error(msg))
    }
    if (code !== 200) {
      ElNotification.error({
        title: msg
      })
      return Promise.reject('error')
    }
    return Promise.resolve(payload) as unknown as AxiosResponse
  },
  (error: AxiosError<ApiResponse>) => {
    console.log('err' + error)
    let message = error.response?.data?.msg || error.message || '系统未知错误'
    if (message === 'Network Error') {
      message = '后端接口连接异常'
    } else if (message.includes('timeout')) {
      message = '系统接口请求超时'
    } else if (message.includes('Request failed with status code')) {
      message = '系统接口' + message.substr(message.length - 3) + '异常'
    }
    ElMessage({
      message,
      type: 'error',
      duration: 5 * 1000
    })
    return Promise.reject(error)
  }
)

export function request<T = ApiResponse>(config: AxiosRequestConfig): Promise<T> {
  return service(config) as unknown as Promise<T>
}

export function download(url: string, params: Record<string, unknown>, filename: string): Promise<void> {
  downloadLoadingInstance = ElLoading.service({
    text: '正在下载数据，请稍候',
    background: 'rgba(0, 0, 0, 0.7)'
  })
  return service
    .post(url, params, {
      transformRequest: [(p: Record<string, unknown>) => tansParams(p)],
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      responseType: 'blob'
    })
    .then(async (data) => {
      const blobData = data as unknown as Blob
      const isLogin = await blobValidate(blobData)
      if (isLogin) {
        const blob = new Blob([blobData])
        saveAs(blob, filename)
      } else {
        const resText = await blobData.text()
        const rspObj = JSON.parse(resText) as ApiResponse
        const errMsg = errorCode[String(rspObj.code)] || rspObj.msg || errorCode['default']
        ElMessage.error(errMsg)
      }
      if (downloadLoadingInstance) downloadLoadingInstance.close()
    })
    .catch((r: unknown) => {
      console.error(r)
      ElMessage.error('下载文件出现错误，请联系管理员！')
      if (downloadLoadingInstance) downloadLoadingInstance.close()
    })
}

export default request
