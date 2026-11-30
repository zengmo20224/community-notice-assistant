const { request } = require('./api')
const { Player, createMemoryAudio } = require('./voice')

let audioNumber = 0

function removeFile(filePath) {
  wx.getFileSystemManager().unlink({ filePath, fail() {} })
}

function writeAudio(data) {
  const filePath = wx.env.USER_DATA_PATH + '/community-voice-' + Date.now() + '-' + (++audioNumber) + '.mp3'
  return new Promise((resolve, reject) => {
    wx.getFileSystemManager().writeFile({
      filePath, data, encoding: 'base64',
      success: () => resolve(filePath),
      fail: () => {
        removeFile(filePath)
        reject(new Error('无法保存语音片段，请阅读文字。'))
      },
    })
  })
}

function speechPlayer(base, token, state, completed, started, { prefetch = false } = {}) {
  return new Player({
    completed, started, prefetch,
    fetch: (part, register) => request(base + '/voice/synthesize',
      { method: 'POST', data: { speech_token: token, part } }, register),
    remove: removeFile, write: writeAudio, audio: () => wx.createInnerAudioContext(),
    memoryAudio: typeof wx.createWebAudioContext === 'function' && typeof wx.base64ToArrayBuffer === 'function'
      ? () => createMemoryAudio(wx) : null,
    state(status, message) {
      const needsText = status === 'error' && message?.endsWith('请使用文字提问')
      state(status, needsText ? '暂时不能朗读，您可以看下方的文字。' : message)
    },
  })
}

module.exports = { speechPlayer, removeFile }
