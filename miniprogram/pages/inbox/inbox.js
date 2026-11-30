const { Player, createMemoryAudio } = require('../../lib/voice')
const { helpAccount } = require('../../lib/help')
const { privateRequest, session } = require('../../lib/helpSession')

const labels = { pending: '待工作人员受理', claimed: '工作人员处理中', completed: '社区已办结' }

Page({
  ...session,
  data: { busy: false, signedIn: false, error: '', entries: [], loaded: false, playing: '', voice: '', expandedReply: '' },

  onHide() {
    session.onHide.call(this)
    this.inboxLoad = null
    this.setData({ entries: [], loaded: false, playing: '', voice: '', error: '', expandedReply: '' })
  },

  async load() {
    const token = getApp().familyAccessToken
    const job = {}
    this.inboxLoad = job
    const entries = await privateRequest('/api/me/help')
    if (!this.active || this.inboxLoad !== job || getApp().familyAccessToken !== token) return
    this.setData({ loaded: true, entries: entries.map(row => {
      const ownStaffReply = row.recipient === 'staff' && row.direction === 'sent' && Boolean(row.reply)
      return {
        ...row, reply: ownStaffReply ? row.reply : '',
        label: row.recipient === 'family' ? (row.read_at ? '家属已读' : '家属未读') : labels[row.state],
        unread: !row.read_at && (row.direction === 'received' || ownStaffReply),
      }
    }) })
  },

  read({ currentTarget }) {
    return this.run(async () => {
      const token = getApp().familyAccessToken
      await privateRequest('/api/me/help/' + currentTarget.dataset.id + '/read', { method: 'POST' })
      if (this.active && getApp().familyAccessToken === token) await this.load()
    })
  },

  seekStaff({ currentTarget }) {
    const row = this.data.entries.find(item => item.id === currentTarget.dataset.id &&
      item.recipient === 'family' && item.direction === 'sent')
    if (!row || this.visibleToken !== getApp().familyAccessToken) return
    getApp().pendingResidentHelp = { noticeId: row.notice_id, question: row.question || '', recipient: 'staff', account: helpAccount() }
    wx.navigateTo({ url: '/pages/help/help?noticeId=' + encodeURIComponent(row.notice_id) })
  },

  toggleReply({ currentTarget }) {
    const id = currentTarget.dataset.id
    this.setData({ expandedReply: this.data.expandedReply === id ? '' : id })
  },

  play({ currentTarget }) {
    const id = currentTarget.dataset.id
    const token = getApp().familyAccessToken
    const row = this.data.entries.find(item => item.id === id && item.recipient === 'staff' &&
      item.direction === 'sent' && item.reply)
    if (!this.active || !row || !token) return
    this.player?.stop()
    this.setData({ voice: '' })
    if (!wx.createWebAudioContext || !wx.base64ToArrayBuffer) {
      this.setData({ voice: '此版本微信暂无法朗读私密答复，请阅读文字。' })
      return
    }
    this.player = new Player({
      fetch: (part, cancel) => {
        if (getApp().familyAccessToken !== token) return Promise.reject(new Error('请重新打开消息。'))
        return privateRequest('/api/me/help/' + id + '/speech?part=' + part, { method: 'POST' }, cancel)
      },
      memoryAudio: () => createMemoryAudio(wx),
      write: () => Promise.reject(new Error('暂时无法朗读，请阅读文字。')),
      state: (status, message) => {
        if (!this.active || getApp().familyAccessToken !== token) return
        this.setData({ playing: status === 'loading' || status === 'playing' ? id : '',
          voice: status === 'loading' ? '正在准备朗读…' : (status === 'error' ? (message || '暂时无法朗读，请阅读文字。') : '') })
      },
      completed: () => {
        if (row.purpose === 'exam_registration' && this.active && getApp().familyAccessToken === token) {
          this.markHeard(id, token)
        }
      },
    })
    this.player.play()
  },

  async markHeard(id, token) {
    try {
      await privateRequest('/api/me/help/' + id + '/heard', { method: 'POST', data: {} })
      if (this.active && getApp().familyAccessToken === token) await this.load()
    } catch {
      if (this.active && getApp().familyAccessToken === token) {
        this.setData({ voice: '已播放完毕，暂未同步收听状态。' })
      }
    }
  },

  stop() { this.player?.stop() },
})

