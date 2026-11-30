const { request } = require('../../lib/api')
const { authenticated, clearSession } = require('../../lib/session')
const { newRequestId } = require('../../lib/help')
const path = '/api/me/resident'

Page({
  data: { signedIn: false, resident: null, elders: [], family: [], sent: [], busy: false,
    message: '', error: '', elderIndex: 0, noticeIndex: 0, notices: [], senior: false },

  onLoad(query = {}) {
    this.initialNotice = Number(query.noticeId) || 0
    this.initialElder = Number(query.elderId) || 0
  },

  onShow() {
    const signedIn = Boolean(getApp().familyAccessToken)
    this.setData(signedIn ? { signedIn } : { signedIn, resident: null, elders: [], family: [], sent: [] })
    if (signedIn) this.run(() => this.load())
  },

  async run(operation) {
    if (this.data.busy) return
    this.setData({ busy: true, message: '', error: '' })
    try {
      await operation()
    } catch (error) {
      if (error.status === 401) {
        clearSession()
        this.setData({ signedIn: false, resident: null, elders: [], family: [], sent: [] })
      }
      this.setData({ error: error.message })
    } finally {
      this.setData({ busy: false })
    }
  },

  async load() {
    this.present(await authenticated(path))
    if (!this.data.notices.length) {
      const records = await request('/api/notices')
      const notices = [{ id: 0, title: '选择通知' }, ...records.filter(item => !item.parent_notice_id)]
      const noticeIndex = Math.max(0, notices.findIndex(item => item.id === this.initialNotice))
      this.setData({ notices, noticeIndex })
    }
    await this.loadProgress()
  },

  present({ self, elders, family, sent }) {
    const chosen = getApp().actingSeniorId || this.initialElder
    const options = [{ userId: 0, name: '选择已授权长辈' }, ...elders]
    const elderIndex = Math.max(0, options.findIndex(item => item.userId === chosen))
    if (!elderIndex) delete getApp().actingSeniorId
    else getApp().actingSeniorId = options[elderIndex].userId
    this.initialElder = 0
    this.setData({ resident: self, senior: self.senior, elders: options, family, sent, elderIndex })
  },

  async update(suffix, method, data, message) {
    this.present(await authenticated(path + suffix, { method, data }))
    this.setData({ message })
  },

  toggleSenior(event) { this.setData({ senior: event.detail.value }) },

  save({ detail: { value } }) {
    return this.run(() => this.update('', 'PUT', { ...value, senior: this.data.senior }, '已保存居民资料'))
  },

  invite({ detail: { value } }) {
    return this.run(() => this.update('/invite', 'POST', { account: value.account.trim() }, '已提交。请长辈在家庭联系人页查看邀请。'))
  },

  consent(event) {
    const { id, confirmed } = event.currentTarget.dataset
    return this.run(() => this.update('/family/' + id, 'PUT', { confirmed },
      confirmed ? '已授权该家属' : '已移除该家属的邀请或授权'))
  },

  primary(event) {
    const userId = event.currentTarget.dataset.id || null
    return this.run(() => this.update('/primary', 'PUT', { userId },
      userId ? '已设置常用联系人' : '已取消常用联系人'))
  },

  leave(event) {
    return this.run(() => this.update('/elders/' + event.currentTarget.dataset.id, 'DELETE', undefined, '已解除关联'))
  },

  chooseElder(event) {
    const elderIndex = Number(event.detail.value)
    getApp().actingSeniorId = this.data.elders[elderIndex].userId
    this.setData({ elderIndex })
    this.loadProgress()
  },

  chooseNotice(event) { this.setData({ noticeIndex: Number(event.detail.value) }); this.loadProgress() },

  async loadProgress() {
    const key = {}
    this.progressJob = key
    const elder = this.data.elders[this.data.elderIndex]
    const notice = this.data.notices[this.data.noticeIndex]
    this.setData({progress:null,progressError:''})
    if (!elder?.userId || !notice?.id) return
    try {
      const result = await authenticated('/api/me/listening/progress?elder_id='+elder.userId+'&notice_id='+notice.id)
      if (this.progressJob === key) this.setData({progress:result})
    } catch (error) {
      if (this.progressJob === key) this.setData({progressError:error.message})
    }
  },

  recommend() {
    return this.run(async () => {
      const elder = this.data.elders[this.data.elderIndex]
      const notice = this.data.notices[this.data.noticeIndex]
      if (!elder?.userId || !notice?.id) throw new Error('请选择长辈和通知')
      const scope = elder.userId + ':' + notice.id
      if (!this.recommendation || this.recommendation.scope !== scope) {
        this.recommendation = { scope, id: newRequestId() }
      }
      await authenticated('/api/me/listening/recommend', { method: 'POST', data: {
        elder_id: elder.userId, notice_id: notice.id, request_id: this.recommendation.id,
      } })
      this.recommendation = null
      await this.loadProgress()
      this.setData({ message: '已推荐给' + elder.name + '，可在长辈的听读队列查看' })
    })
  },
})
