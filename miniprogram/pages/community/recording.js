const { request } = require('../../lib/api')
const { removeFile } = require('../../lib/speech')
const { sharedRecorder } = require('../../lib/voice')
const { recognizedQuestion } = require('../../lib/notices')

function authorize(api, options) {
  return new Promise((resolve, reject) => api({ ...options, success: resolve, fail: reject }))
}

module.exports = {
  openPrivacy() {
    if (!wx.openPrivacyContract) {
      this.setData({ error: '请更新微信以查看隐私保护指引。' })
      return
    }
    wx.openPrivacyContract({ fail: () => this.setData({ error: '暂时无法打开微信隐私保护指引。' }) })
  },

  openVoiceSettings() { wx.openSetting({ success: () => this.setData({ settingsNeeded: false, error: '' }) }) },

  async startRecording() {
    if (this.data.recordState !== 'idle' || this.data.asking) return
    const job = {}
    this.recordJob = job
    this.stopPlayback()
    this.setData({ recordState: 'authorizing', settingsNeeded: false, error: '' })
    try {
      if (!wx.requirePrivacyAuthorize) throw new Error('当前微信版本无法使用隐私授权，请更新微信或直接打字。')
      await authorize(wx.requirePrivacyAuthorize)
      if (this.recordJob !== job) return
      try {
        await authorize(wx.authorize, { scope: 'scope.record' })
      } catch {
        if (this.recordJob === job) this.setData({ settingsNeeded: true })
        throw new Error('请允许使用麦克风，也可以直接打字。')
      }
      if (this.recordJob === job) this.record(job)
    } catch (error) {
      if (this.recordJob === job) this.setData({ recordState: 'idle', error: error.message || '请先同意微信隐私保护指引。' })
    }
  },

  record(job) {
    const recorder = sharedRecorder(wx, removeFile)
    const started = recorder.start({
      owner: job,
      state: recordState => {
        if (this.recordJob === job && recordState !== 'idle') this.setData({ recordState })
      },
      file: path => this.transcribe(job, path),
      error: error => {
        if (this.recordJob === job) this.setData({ recordState: 'idle', error })
      },
      discard: () => {
        if (this.recordJob === job) this.setData({ recordState: 'idle', error: '录音已中断，请重试。' })
      },
    })
    if (started) job.recorder = recorder
    else this.setData({ recordState: 'idle', error: '麦克风正在结束上一段录音，请稍候。' })
  },

  stopRecording() { this.recordJob?.recorder?.finish(false, this.recordJob) },

  cancelRecording() {
    const job = this.recordJob
    this.recordJob = null
    job?.recorder?.finish(true, job)
    job?.cancel?.()
    if (job?.path) {
      removeFile(job.path)
      job.path = null
    }
    this.setData({ recordState: 'idle', settingsNeeded: false })
  },

  async transcribe(job, path) {
    job.recorder = null
    if (this.recordJob !== job) {
      removeFile(path)
      return
    }
    job.path = path
    this.setData({ recordState: 'transcribing', error: '' })
    try {
      const result = await request('/api/community-questions/voice/transcribe', { filePath: path }, cancel => { job.cancel = cancel })
      if (this.recordJob !== job) return
      if (!result?.text?.trim()) throw new Error('没有听清，请重录或直接打字。')
      this.setData({ voiceText: recognizedQuestion(result.text) })
    } catch (error) {
      if (this.recordJob === job) this.setData({ error: error.message })
    } finally {
      if (job.path === path) removeFile(path)
      job.path = null
      if (this.recordJob === job) this.setData({ recordState: 'idle' })
    }
  },
}