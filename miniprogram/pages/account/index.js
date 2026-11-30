const { request } = require('../../lib/api')
const { authenticated, setSession, clearSession, loginCode } = require('../../lib/session')

Page({
  data: { account: null, busy: false, error: '', message: '', register: false, unbound: false },

  onLoad(query = {}) { this.returnAfterLogin = query.back === '1' },

  onShow() {
    if (getApp().familyAccessToken) {
      this.run(async () => this.setData({ account: await authenticated('/api/account/profile') }))
    } else {
      this.setData({ account: null })
    }
  },

  async run(operation) {
    if (this.data.busy) return
    this.setData({ busy: true, error: '', message: '' })
    try {
      await operation()
    } catch (error) {
      if (error.status === 401 && getApp().familyAccessToken) this.logout()
      this.setData({ error: error.message })
    } finally {
      this.setData({ busy: false })
    }
  },

  toggleRegistration() { this.setData({ register: !this.data.register, error: '', message: '' }) },

  passwordLogin({ detail: { value } }) {
    return this.run(async () => {
      const username = value.username.trim()
      const password = value.password
      if (!username || !password) throw new Error('请填写账号与密码')
      if (this.data.register) {
        await request('/api/auth/register', { method: 'POST', data: {
          username, password, email: value.email.trim(), full_name: value.full_name.trim(),
        } })
        this.setData({ register: false })
      }
      const result = await request('/api/auth/login', { method: 'POST', data: { username, password } })
      this.signedIn(result)
    })
  },

  wechatLogin(event) {
    const create = event.currentTarget.dataset.create === true
    return this.run(async () => {
      try {
        const result = await request('/api/auth/wechat-login', { method: 'POST', data: { code: await loginCode(), create } })
        this.signedIn(result)
      } catch (error) {
        if (error.status === 404) this.setData({ unbound: true })
        throw error
      }
    })
  },

  bindWechat() {
    return this.run(async () => {
      await authenticated('/api/me/resident/wechat', { method: 'POST', data: { code: await loginCode() } })
      this.setData({ message: '已绑定当前微信' })
    })
  },

  signedIn(result) {
    setSession(result)
    this.setData({ account: result.user, unbound: false })
    if (this.returnAfterLogin && getCurrentPages().length > 1) wx.navigateBack()
  },

  logout() {
    clearSession()
    this.setData({ account: null, register: false, unbound: false, message: '' })
  },

  copyUsername() {
    if (this.data.account?.username) wx.setClipboardData({ data: this.data.account.username })
  },
})
