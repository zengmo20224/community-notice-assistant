const { newRequestId, helpAccount } = require('../../lib/help')
const { privateRequest, session } = require('../../lib/helpSession')

Page({
  ...session,
  data: {
    signedIn: false, busy: false, error: '', options: null, recipient: '', callback: false,
    question: '', included: false, sentTo: '', familySent: false, staffSent: false, examSent: false,
    ruleConfirmed: false, ruleSent: false, personalStatus: false, registrationStatus: false, communityTarget: 'staff',
  },

  onShow() {
    const account = helpAccount()
    if (this.draftAccount && this.draftAccount !== account) {
      this.attempt = null
      this.pendingOperation = null
      this.setData({ options: null, busy: false, callback: false, recipient: '', question: '', included: false, sentTo: '', familySent: false, staffSent: false, examSent: false,
        ruleSent: false, ruleConfirmed: false, personalStatus: false, registrationStatus: false, communityTarget: 'staff' })
    }
    this.draftAccount = account
    session.onShow.call(this)
  },

  onLoad(query) {
    this.noticeId = /^\d{1,12}$/.test(query.noticeId || '') ? query.noticeId : ''
    const app = getApp()
    this.draftAccount = helpAccount()
    const draft = app.pendingResidentHelp
    if (draft && String(draft.noticeId) === this.noticeId && typeof draft.question === 'string') {
      delete app.pendingResidentHelp
      if (draft.account !== this.draftAccount) return
      const recipient = ['staff', 'notice_rule'].includes(draft.recipient) ? draft.recipient : ''
      this.setData({ question: draft.question.slice(0, 500), recipient, personalStatus: draft.personalStatus === true,
        registrationStatus: draft.personalStatus === true && draft.registrationStatus === true })
    }
  },

  async load() {
    if (!this.noticeId) throw new Error('请从社区公告打开求助')
    const account = helpAccount()
    const options = await privateRequest('/api/me/help/options/' + this.noticeId)
    const communityTarget = this.data.personalStatus && this.data.registrationStatus && options.examRegistrationAvailable
      ? 'exam_registration' : 'staff'
    const familyChanged = options.family?.id !== this.data.options?.family?.id
    const resetRecipient = (familyChanged && this.data.recipient === 'family') ||
      (!options.examRegistrationAvailable && this.data.recipient === 'exam_registration') ||
      (!options.noticeRuleAvailable && this.data.recipient === 'notice_rule') ||
      (this.data.personalStatus && this.data.recipient !== 'family' && this.data.recipient !== communityTarget)
    if (this.active && helpAccount() === account) this.setData({ options, communityTarget, ...(resetRecipient ?
      { recipient: '', callback: false } : {}) })
  },

  choose({ currentTarget }) {
    const target = currentTarget.dataset.target
    if (this.data.personalStatus && target !== 'family' && target !== this.data.communityTarget) return
    this.setData({ recipient: target, callback: false, included: false, sentTo: '', ruleConfirmed: false })
  },

  edit({ detail }) { this.setData({ question: detail.value, ruleConfirmed: false }) },
  confirmRule({ detail }) { this.setData({ ruleConfirmed: detail.value.includes('rule') }) },
  include({ detail }) { this.setData({ included: detail.value.includes('question') }) },
  consent({ detail }) { this.setData({ callback: detail.value.includes('callback') }) },

  send() {
    return this.run(async () => {
      const account = helpAccount()
      const { recipient, options, question, included, callback } = this.data
      if (this.draftAccount !== helpAccount() || (this.data.personalStatus && recipient !== 'family' && recipient !== this.data.communityTarget)) {
        throw new Error('请选择当前账号的求助接收人')
      }
      const exam = recipient === 'exam_registration'
      const rule = recipient === 'notice_rule'
      const target = exam || rule ? 'staff' : recipient
      if (!options || (target !== 'staff' && (target !== 'family' || !options.family?.id))) {
        throw new Error('请选择本次求助接收人')
      }
      if (exam && !options.examRegistrationAvailable) throw new Error('当前公告暂不提供报名核实')
      if (rule && (!options.noticeRuleAvailable || !this.data.ruleConfirmed)) throw new Error('请先核对通用问题并勾选确认')
      if (!exam && (included || rule) && !question.trim()) throw new Error('请填写要一起发送的问题')
      const fields = {
        recipient: target, question: exam ? '我报名成功了吗？' : (included || rule ? question.trim() : ''),
        callback: !exam && !rule && target === 'staff' && callback,
        ...(target === 'family' ? { familyId: options.family.id } : {}),
        ...(exam ? { purpose: 'exam_registration' } : {}),
        ...(rule ? { purpose: 'notice_rule' } : {}),
      }
      const signature = JSON.stringify(fields)
      if (this.attempt?.signature !== signature) this.attempt = { signature, id: newRequestId() }
      await privateRequest('/api/me/help/' + this.noticeId, { method: 'POST', data: { ...fields, id: this.attempt.id } })
      if (!this.active || helpAccount() !== account) return
      this.attempt = null
      this.setData({
        sentTo: target === 'family' ? options.family.name : '社区工作人员',
        [rule ? 'ruleSent' : exam ? 'examSent' : (target === 'family' ? 'familySent' : 'staffSent')]: true,
        recipient: '', callback: false, included: false, ruleConfirmed: false,
      })
    })
  },
})



