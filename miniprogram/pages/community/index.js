const { request } = require('../../lib/api')
const { speechPlayer } = require('../../lib/speech')
const { noticeLink, voiceSamples } = require('../../lib/community')
const recording = require('./recording')
const { statusMessages } = require('../../lib/notices')

Page({
  ...recording,
  data: {
    turns: [], question: '', voiceSamples, voiceOpen: false, voiceIndex: 0, voiceText: '', recordState: 'idle', settingsNeeded: false, sampleOpen: false,
    asking: false, error: '', playTurn: -1, playState: 'idle', playMessage: '',
  },

  onHide() {
    const job = this.askJob
    this.askJob = null
    job?.cancel?.()
    this.cancelRecording()
    this.setData({ asking: false, voiceOpen: false, voiceText: '' })
    this.stopPlayback()
  },
  onUnload() { this.onHide() },

  changeQuestion(event) { this.setData({ question: event.detail.value }) },
  openVoice() { this.setData({ voiceOpen: true, voiceIndex: 0, voiceText: '', recordState: 'idle', settingsNeeded: false, sampleOpen: false, error: '' }) },
  closeVoice() {
    this.cancelRecording()
    this.setData({ voiceOpen: false, voiceText: '', error: '' })
  },
  openSamples() { this.setData({ sampleOpen: true, voiceText: voiceSamples[this.data.voiceIndex] }) },
  selectVoice(event) {
    const voiceIndex = Number(event.detail.value)
    this.setData({ voiceIndex, voiceText: voiceSamples[voiceIndex] || '' })
  },
  changeVoiceText(event) { this.setData({ voiceText: event.detail.value }) },
  sendVoice() {
    if (this.data.recordState === 'idle') return this.ask(this.data.voiceText, true)
  },
  sendText() { return this.ask(this.data.question, false) },

  async ask(raw, fromVoice) {
    if (this.data.asking) return
    const question = raw.trim()
    if (!question) {
      this.setData({ error: '请先输入您想问的问题。' })
      return
    }
    this.stopPlayback()
    const job = {}
    this.askJob = job
    this.setData({ asking: true, error: '' })
    try {
      const data = this.contextToken ? { question, context_token: this.contextToken } : { question }
      const response = await request('/api/community-questions',
        { method: 'POST', data }, cancel => { job.cancel = cancel })
      if (this.askJob !== job) return
      if (response.context_token) this.contextToken = response.context_token
      const index = this.data.turns.length
      const turn = {
        index, question,
        answer: response.answer || response.message || statusMessages[response.status] || '暂时无法核实，请查看社区公告。',
        citations: response.citations || [],
        noticeId: response.speech_notice_id, speechToken: response.speech_token,
      }
      const cleared = fromVoice ? { voiceOpen: false } : { question: this.data.question === raw ? '' : this.data.question }
      this.setData({ turns: [...this.data.turns, turn], ...cleared }, () => {
        wx.pageScrollTo?.({ selector: '#turn-' + index, duration: 200 })
      })
      if (fromVoice && turn.speechToken) this.play(index)
    } catch (error) {
      if (this.askJob === job) {
        if (error.status === 409) this.contextToken = null
        this.setData({ error: error.status === 409 ? '上一轮通知依据已有变化。请补充具体事项后重新提问。' : error.message })
      }
    } finally {
      if (this.askJob === job) this.setData({ asking: false })
    }
  },

  playAnswer(event) { return this.play(Number(event.currentTarget.dataset.index)) },

  play(index) {
    const turn = this.data.turns[index]
    if (!turn?.speechToken || !turn.noticeId) return
    this.stopPlayback()
    const job = {}
    this.audioJob = job
    this.setData({ playTurn: index, playState: 'loading', playMessage: '' })
    const player = speechPlayer('/api/notices/' + turn.noticeId, turn.speechToken, (playState, playMessage) => {
      if (this.audioJob === job) this.setData({ playState, playMessage: playMessage || '' })
    })
    this.player = player
    return player.play()
  },

  stopPlayback() {
    this.audioJob = null
    this.player?.stop()
    this.player = null
    this.setData({ playTurn: -1, playState: 'idle', playMessage: '' })
  },

  openCitation(event) {
    const reference = event.currentTarget.dataset.reference
    wx.navigateTo({ url: noticeLink(reference) })
  },
})
