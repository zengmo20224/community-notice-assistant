const { apiBaseUrl } = require('../config')

function request(path, options = {}, register) {
  const { method = 'GET', data, filePath, header } = options
  return new Promise((resolve, reject) => {
    const url = apiBaseUrl.replace(/\/$/, '') + path
    const callbacks = {
      url,
      timeout: 65000,
      success(res) {
        let body = res.data
        if (typeof body === 'string') {
          try { body = JSON.parse(body) } catch { body = null }
        }
        if (res.statusCode >= 200 && res.statusCode < 300 && body?.success) {
          resolve(body.data)
          return
        }
        const failure = new Error(body?.message || '服务暂时不可用，请稍后重试。')
        failure.status = res.statusCode
        reject(failure)
      },
      fail() { reject(new Error('无法连接社区服务，请检查网络或稍后重试。')) },
    }
    const task = filePath
      ? wx.uploadFile({ ...callbacks, filePath, name: 'audio', formData: data })
      : wx.request({ ...callbacks, method, data, ...(header ? { header } : {}) })
    if (register) register(() => task.abort())
  })
}

module.exports = { request }

