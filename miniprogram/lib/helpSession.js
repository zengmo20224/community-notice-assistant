const { request } = require('./api')
const { clearSession } = require('./session')

function privateRequest(path, options = {}, register) {
  const token = getApp().familyAccessToken
  if (!token) return Promise.reject(Object.assign(new Error('请先登录'), { status: 401 }))
  return request(path, { ...options, header: { Authorization: 'Bearer ' + token } }, register)
}

module.exports = {
  privateRequest,
  session: {
    onShow() {
      this.active = true
      const token = getApp().familyAccessToken
      const signedIn = Boolean(token)
      const changed = this.visibleToken !== token
      if (changed) this.pendingOperation = null
      this.visibleToken = token
      this.setData(changed || !signedIn
        ? { signedIn, busy: false, entries: [], options: null, callback: false, error: '' }
        : { signedIn })
      if (signedIn) this.run(() => this.load())
    },

    onHide() {
      this.player?.stop()
      this.active = false
      this.pendingOperation = null
      this.setData({ busy: false })
    },
    onUnload() { this.onHide() },

    async run(operation) {
      if (this.data.busy) return
      this.setData({ busy: true, error: '' })
      const token = getApp().familyAccessToken
      const operationId = {}
      this.pendingOperation = operationId
      try {
        await operation()
      } catch (error) {
        if (this.pendingOperation !== operationId || token !== getApp().familyAccessToken) return
        if (error.status === 401 && token === getApp().familyAccessToken) {
          clearSession()
          this.setData({ signedIn: false, entries: [], options: null })
        }
        if (this.active) this.setData({ error: error.message })
      } finally {
        if (this.pendingOperation === operationId) {
          this.pendingOperation = null
          this.setData({ busy: false })
        }
      }
    },

    login() { wx.navigateTo({ url: '/pages/account/index?back=1' }) },

    refresh() { this.run(() => this.load()) },
  },
}


