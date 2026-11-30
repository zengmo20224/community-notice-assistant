const { request } = require('../../lib/api')
const { setSession, clearSession } = require('../../lib/session')

const path = '/api/me/family-follows'
const labels = { pending: '待转告', relayed: '已转告', relay_again: '安排有变化，待重新转告' }
const statuses = {
  normal: '正常办理', paused: '暂停办理', rescheduled: '改期', resumed: '恢复办理',
  cancelled: '取消办理', unconfirmed: '待核实', conflict: '状态冲突，请向社区核实',
}
const fields = { time: '办理时间', place: '地点', materials: '携带材料', action: '办理事项', exception: '特殊情况' }

function present(entry) {
  const arrangements = stage => (stage.rows || []).map(row => ({
    field: row.field, label: fields[row.field], value: !stage.schedule_restricted && ['materials', 'exception'].includes(row.field) ? row.citation.text : row.value,
    citation: row.citation,
  }))
  const service = row => ({ ...row, label: statuses[row.status] })
  return {
    ...entry, label: labels[entry.status], key: entry.noticeId + ':' + entry.building,
    rows: arrangements(entry.current),
    upcoming: entry.upcoming.map(stage => ({ ...stage, rows: arrangements(stage) })),
    serviceStatuses: entry.serviceStatuses.map(row => ({ ...service(row), upcoming: (row.upcoming || []).map(service) })),
  }
}

Page({
  data: {
    signedIn: false, busy: false, error: '', message: '', entries: [], notices: [], buildings: [],
    noticeIndex: 0, buildingIndex: 0, typedBuilding: '',
  },

  onLoad(query) {
    this.active = true
    this.initialId = /^\d{1,12}$/.test(query.id || '') ? Number(query.id) : 0
    if (getApp().familyAccessToken) {
      this.token = getApp().familyAccessToken
      this.setData({ signedIn: true })
      this.run(() => this.load())
    }
  },

  onUnload() { this.active = false },

  onShow() {
    const token = getApp().familyAccessToken
    if (token && this.token !== token) {
      this.token = token
      this.setData({ signedIn: true })
      if (!this.data.busy) this.run(() => this.load())
    } else if (!token && this.data.signedIn) {
      this.logout()
    }
  },

  async run(operation) {
    if (this.data.busy) return
    this.setData({ busy: true, error: '', message: '' })
    try {
      await operation()
    } catch (error) {
      if (this.active) {
        if (error.status === 401) this.logout()
        this.setData({ error: error.message })
      }
    } finally {
      if (this.active) this.setData({ busy: false })
    }
  },

  send(url, options = {}) {
    return request(url, { ...options, header: { Authorization: 'Bearer ' + getApp().familyAccessToken } })
  },

  login({ detail: { value } }) {
    return this.run(async () => {
      if (!value.username.trim() || !value.password) throw new Error('请填写账号和密码')
      const result = await request('/api/auth/login', {
        method: 'POST', data: { username: value.username.trim(), password: value.password },
      })
      if (!this.active) return
      setSession(result)
      this.token = result.access_token
      this.setData({ signedIn: true })
      await this.load()
    })
  },

  logout() {
    clearSession()
    this.token = undefined
    this.setData({ signedIn: false, entries: [], notices: [], buildings: [], noticeIndex: 0, buildingIndex: 0, typedBuilding: '' })
  },

  async load() {
    const [entries, notices] = await Promise.all([this.send(path), request('/api/notices')])
    if (!this.active) return
    const originals = [{ id: 0, title: '选择事项' }, ...notices.filter(notice => !notice.parent_notice_id)]
    const selectedId = this.data.notices[this.data.noticeIndex]?.id
    const index = Math.max(0, originals.findIndex(notice => notice.id === selectedId))
    this.setData({
      entries: entries.map(present), notices: originals, noticeIndex: index,
      ...(!index ? { buildingIndex: 0, typedBuilding: '', buildings: [] } : {}),
    })
    if (this.initialId) {
      const initialIndex = originals.findIndex(notice => notice.id === this.initialId)
      this.initialId = 0
      if (initialIndex > 0) await this.selectNotice(initialIndex)
    }
  },

  refresh() { this.run(() => this.load()) },

  changeNotice(event) { this.run(() => this.selectNotice(Number(event.detail.value))) },

  async selectNotice(index) {
    if (!index) {
      this.setData({ noticeIndex: 0, buildings: [], buildingIndex: 0, typedBuilding: '' })
      return
    }
    const url = '/api/notices/' + this.data.notices[index].id
    const [notice, lifecycle] = await Promise.all([request(url), request(url + '/service-status')])
    const buildings = [...new Set((notice.change_snapshot?.sources || [])
      .reduce((all, source) => all.concat((source.fields || []).map(row => row.building)), lifecycle.buildings || []))].filter(Boolean)
    if (this.active) this.setData({ noticeIndex: index, buildings: ['选择楼栋', ...buildings], buildingIndex: 0, typedBuilding: '' })
  },

  changeBuilding(event) { this.setData({ buildingIndex: Number(event.detail.value), typedBuilding:'' }) },
  inputBuilding(event) { this.setData({ typedBuilding:event.detail.value, buildingIndex:0 }) },

  follow() {
    return this.run(async () => {
      const noticeId = this.data.notices[this.data.noticeIndex]?.id
      const manual = this.data.typedBuilding.trim()
      if (manual && !/^[1-9]\d{0,3}$/.test(manual)) throw new Error('请填写楼号，例如 3。')
      const building = manual ? manual + '号楼' : this.data.buildingIndex && this.data.buildings[this.data.buildingIndex]
      if (!noticeId || !building) throw new Error('请选择事项和楼栋')
      await this.send(path, { method: 'POST', data: { noticeId, building } })
      await this.load()
      if (this.active) this.setData({ message: '已关注 ' + building })
    })
  },

  relay(event) {
    const entry = this.data.entries[event.currentTarget.dataset.index]
    if (!entry) return
    return this.run(async () => {
      const { noticeId, building, revision } = entry
      try {
        const result = await this.send(path + '/relay', { method: 'POST', data: { noticeId, building, revision } })
        if (this.active) this.setData({ entries: this.data.entries.map(item => item.key === entry.key ? present(result) : item) })
      } catch (error) {
        if (error.status === 409) await this.load()
        throw error
      }
    })
  },

  remove(event) {
    const entry = this.data.entries[event.currentTarget.dataset.index]
    if (!entry) return
    return this.run(async () => {
      await this.send(path + '?noticeId=' + entry.noticeId + '&building=' + encodeURIComponent(entry.building), { method: 'DELETE' })
      if (this.active) this.setData({ entries: this.data.entries.filter(item => item.key !== entry.key) })
    })
  },
})
