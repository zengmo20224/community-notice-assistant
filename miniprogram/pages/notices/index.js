const { request } = require('../../lib/api')
const { publishedDate } = require('../../lib/notices')
const { isNoticeUnread } = require('../../lib/bulletin-read')
const { readSnapshot } = require('../../lib/changes')
const { preferenceKey, householdOptions, householdValues, normalizePreferences, matchedNotices } = require('../../lib/community')

const { switchInterface } = require('../../lib/resident-interface')
const { setReadingPalette } = require('../../lib/reading-palette')

const serviceCategories = new Set(['便民服务', '办事服务', '社区服务'])

function groups(rows, seniorList) {
  if (!seniorList) {
    const items = rows.map(item => { 
      const date = publishedDate(item.published_at)
      const timestamp = Date.parse(item.published_at || '') || 0
      const unread = isNoticeUnread(wx, item)
      return {...item, date, timestamp, unread, effectiveDate: publishedDate(item.effective_at)}
    }).sort((a,b) => b.timestamp - a.timestamp || Number(b.id) - Number(a.id))
    return { featured: [], other: items }
  }
  const snapshots = new Map()
  const matches = id => {
    if (!snapshots.has(id)) snapshots.set(id, readSnapshot(wx, id))
    return snapshots.get(id)
  }
  const items = rows.map(item => {
    const known = matches(item.parent_notice_id || item.id)?.sources.some(source =>
      source.id === item.id && source.version === item.version)
    const priority = item.action_status === 'current' ? 0 :
      item.parent_notice_id && !known ? 1 : item.parent_notice_id || serviceCategories.has(item.category) ? 2 : 3
    return { ...item, date: publishedDate(item.published_at), unread: !known, priority }
  }).sort((a, b) => a.priority - b.priority)
  return { featured: items.filter(item => item.priority < 3), other: items.filter(item => item.priority === 3) }
}

Page({
  data: { featured: [], other: [], loading: true, error: '', tab: 'all', search: '', unread: false, seniorList: false, askList: false, householdOptions,
    householdIndex: 0, preferences: normalizePreferences(), settings: false, preferenceError: '' },
  onLoad(query = {}) {
    const seniorList = query.senior === '1'
    setReadingPalette(wx, seniorList)
    this.setData({seniorList, askList: seniorList && query.ask === '1'})
    if (query.tab === 'matched' && !this.data.seniorList) this.setData({tab:'matched'})
    this.load()
  },
  onShow() {
    try {
      const preferences = normalizePreferences(wx.getStorageSync(preferenceKey))
      this.setData({preferences, householdIndex: householdValues.indexOf(preferences.household)})
    } catch {}
    this.renderRows()
  },
  onUnload() { this.run = null; this.cancel?.() },
  onPullDownRefresh() { this.load().finally(() => wx.stopPullDownRefresh()) },
  renderRows() {
    if (!this.rows) return
    const matched = matchedNotices(this.rows, this.data.preferences)
    const ids = new Set(matched.map(row => row.id))
    const rows = this.data.tab === 'matched'
      ? this.rows.filter(row => ids.has(row.id) || ids.has(row.parent_notice_id)) : this.rows
    const grouped = groups(rows, this.data.seniorList)
    const term = (this.data.search || "").trim().toLowerCase()
    const filtered = this.data.seniorList ? grouped.other : grouped.other.filter(item =>
      (!this.data.unread || item.unread) &&
      [item.title, item.category, item.summary].filter(Boolean).join(" ").toLowerCase().includes(term))
    this.setData({...grouped, other: filtered})
  },
  changeSearch(event) { this.setData({search: event.detail.value}); this.renderRows() },
  changeUnread(event) { this.setData({unread: event.detail.value.includes("unread")}); this.renderRows() },
  changeTab(event) {
    const tab = event.currentTarget.dataset.tab
    if (!['matched','all'].includes(tab)) return
    this.setData({tab})
    this.renderRows()
  },
  toggleSettings() { this.setData({settings: !this.data.settings, preferenceError: ''}) },
  savePreferences(changes) {
    const preferences = normalizePreferences({...this.data.preferences, ...changes})
    try {
      wx.setStorageSync(preferenceKey, preferences)
      this.setData({preferences, householdIndex: householdValues.indexOf(preferences.household), preferenceError: ''})
      this.renderRows()
    } catch { this.setData({preferenceError:'未能保存关注设置，请重试。'}) }
  },
  chooseHousehold(event) { this.savePreferences({household: householdValues[Number(event.detail.value)]}) },
  changeHealth(event) { this.savePreferences({seniorHealth: event.detail.value === true}) },
  enterSenior() {
    switchInterface('senior')
  },
  async load() {
    this.cancel?.()
    const run = {}
    this.run = run
    this.setData({ loading: true, error: '' })
    try {
      const rows = await request('/api/notices', {}, abort => { this.cancel = abort })
      if (this.run !== run) return
      this.rows = rows
      this.renderRows()
    } catch (error) {
      if (this.run === run) {
        this.rows = null
        this.setData({ error: error.message, featured: [], other: [] })
      }
    } finally {
      if (this.run === run) this.setData({ loading: false })
    }
  },
})


