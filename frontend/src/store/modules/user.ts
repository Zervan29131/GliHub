import { getInfo, login, logout, type UserInfoResponse } from '@/api/login'
import defAva from '@/assets/images/profile.jpg'
import { getToken, removeToken, setToken } from '@/utils/auth'

export interface LoginFormState {
  username: string
  password: string
  code?: string
  uuid?: string
}

const useUserStore = defineStore('user', {
  state: () => ({
    token: getToken() || '',
    name: '',
    avatar: '',
    roles: [] as string[],
    permissions: [] as string[]
  }),
  actions: {
    login(userInfo: LoginFormState): Promise<void> {
      const username = userInfo.username.trim()
      const password = userInfo.password
      const code = userInfo.code
      const uuid = userInfo.uuid
      return new Promise((resolve, reject) => {
        login(username, password, code, uuid)
          .then((res) => {
            setToken(res.token)
            this.token = res.token
            resolve()
          })
          .catch((error: unknown) => {
            reject(error)
          })
      })
    },
    getInfo(): Promise<UserInfoResponse> {
      return new Promise((resolve, reject) => {
        getInfo()
          .then((res) => {
            const user = res.user
            const avatar =
              user.avatar === '' || user.avatar == null
                ? defAva
                : (import.meta.env.VITE_APP_BASE_API || '') + user.avatar

            if (res.roles && res.roles.length > 0) {
              this.roles = res.roles
              this.permissions = res.permissions
            } else {
              this.roles = ['ROLE_DEFAULT']
            }
            this.name = user.userName
            this.avatar = avatar
            resolve(res)
          })
          .catch((error: unknown) => {
            reject(error)
          })
      })
    },
    logOut(): Promise<void> {
      return new Promise((resolve, reject) => {
        logout()
          .then(() => {
            this.token = ''
            this.roles = []
            this.permissions = []
            removeToken()
            resolve()
          })
          .catch((error: unknown) => {
            reject(error)
          })
      })
    }
  }
})

export default useUserStore
