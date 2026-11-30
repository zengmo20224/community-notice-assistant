const { authenticated } = require('../../lib/session')
const { historyPresentation, historyError } = require('../../lib/question-history')

Page({
  data: { rows: [], busy: false, error: '' },
  async onShow() {
    const token = getApp().familyAccessToken
    this.setData({ rows: [], error: '', busy: Boolean(token) })
    if (!token) {
      this.setData({ error: historyError(401) })
      return
    }
    const job = {}
    this.job = job
    try {
      const rows = await authenticated('/api/me/questions')
      if (this.job !== job || token !== getApp().familyAccessToken) return
      this.setData({ rows: rows.map(historyPresentation) })
    } catch (error) {
      if (this.job === job && token === getApp().familyAccessToken) this.setData({ error: historyError(error.status) })
    } finally {
      if (this.job === job) this.setData({ busy: false })
    }
  },
  onHide() {
    this.job = null
    this.setData({ rows: [], error: '', busy: false })
  },
  onUnload() { this.onHide() },
  openRecord(event) {
    const item = this.data.rows[event.currentTarget.dataset.index]
    if (!item) return
    const url = '/pages/detail/index?id=' + Number(item.notice_id)
    wx.navigateTo({ url: item.clarification ? url + '&questionRecord=' + Number(item.id) : url })
  },
})
