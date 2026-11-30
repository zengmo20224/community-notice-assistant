const { request } = require('./api')

function authenticated(path, options = {}) {
  return request(path, { ...options, header: { Authorization: 'Bearer ' + (getApp().familyAccessToken || '') } })
}

function setSession(result) {
  const app = getApp()
  delete app.actingSeniorId
  app.familyAccessToken = result.access_token
  app.residentAccount = result.user
}

function clearSession() {
  const app = getApp()
  delete app.familyAccessToken
  delete app.residentAccount
  delete app.actingSeniorId
}

function loginCode() {
  return new Promise((resolve, reject) => wx.login({
    success(result) {
      if (result.code) resolve(result.code)
      else reject(new Error('无法获取微信登录凭证，请重试'))
    },
    fail() { reject(new Error('无法获取微信登录凭证，请重试')) },
  }))
}

module.exports = { authenticated, setSession, clearSession, loginCode }
