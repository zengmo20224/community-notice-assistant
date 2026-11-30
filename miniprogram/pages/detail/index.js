const { historyPresentation, historyError, publicClarificationError } = require('../../lib/question-history')
const { request } = require('../../lib/api')
const { rememberNoticeRead } = require('../../lib/bulletin-read')
const { preferenceKey, initialBrief, readingParagraphs } = require('../../lib/community')
const { readSnapshot, rememberSnapshot } = require('../../lib/changes')
const { publishedDate, suggestions, questionData, recognizedQuestion, statusMessages } = require('../../lib/notices')
const { sharedRecorder } = require('../../lib/voice')
const { speechPlayer, removeFile } = require('../../lib/speech')
const { getQueue, complete, start, startBrief, getCorrectionSpeech, isFollowup, listeningAccount } = require('../../lib/listening')
const { presentGuidance } = require('../../lib/current-guidance')
const { voiceBuildingChoices, mentionedBuildings, replaceVoiceBuilding, questionIntent, helpStatuses, guideQuestions } = require('../../lib/guide')
const { redactQuestion, clarificationRequest, newRequestId, helpAccount } = require('../../lib/help')
const { setReadingPalette } = require('../../lib/reading-palette')

let recorder
const permissionKey = 'community.voice.notice.v1'

function authorize(api, options = {}) {
  return new Promise((resolve, reject) => api({ ...options, success: resolve, fail: reject }))
}

const questionAccount = helpAccount

Page({
  data: {
    notice: null, plainNotice: false, noticeLead: '', changes: null, relatedCorrections: [], error: '', loading: true, clarifications: [], clarificationError: '',
    building: '', date: '', question: '', questionFocused: false, answer: null, questionMessage: '', asking: false,
    showedConsent: false, voiceState: 'idle', voiceMessage: '', voiceNeedsSettings: false, voiceAutoEnd: false,
    guide: null, guideView: null, guideIntent: 'overview', guideBuilding: '', guideLoading: false, guideError: '',
    batchesOpen: false, materialsOpen: false, guideSourcesOpen: false, guideBatches: [], guideBuildings: [], brief: null, briefOpen: false, compactBrief: false, briefSources: [], briefParagraphs: [], briefSourcesOpen: false,
    briefLoading: false, briefError: '', questionsOpen: false, typingOpen: false, noticeTextOpen: false, answerTextOpen: false, answerFocus: false, answerSourcesOpen: false, conditionsOpen: false, voiceBuildings: [], formCompleted: false,
    canSeekHelp: false, helpQuestion: '', helpBuilding: '', helpDate: '',
    helpPreview: null, helpConfirmed: false, helpBusy: false, helpError: '', helpReceipt: null,
    fromVoice: false, followupRead: false, playState: 'idle', playMessage: '', sourceOpen: false, sourceOnly: false, standardMode: false,
    briefPlayback: null, pendingBriefUpdate:false, initialQueueMode:'',
    formalClarification: null, formalClarificationError: '',
    historyRecord: null, historyRecordBusy: false, historyRecordError: '', hasAccount: false,
  },

  onLoad(query) {
    const standardMode = query.standard === '1'
    setReadingPalette(wx, !standardMode)
    if (!/^\d{1,12}$/.test(query.id || '')) {
      this.setData({ loading: false, error: '公告编号无效。' })
      return
    }
    this.historyRecordId = /^\d{1,15}$/.test(query.questionRecord || '') ? query.questionRecord : ''
    this.startOnQuestions = query.ask === '1'
    this.initialListen = query.listen === '1' && !standardMode && !this.startOnQuestions && query.original !== '1' && !query.correction
    this.setData({ standardMode, askEntry: this.startOnQuestions && !standardMode })
    this.base = '/api/notices/' + query.id
    this.readBaseline = readSnapshot(wx, Number(query.id))
    this.linkedVersion = Number(query.version)
    this.linkedChange = /^\d{1,12}$/.test(query.correction || '')
    this.linkedOriginal = query.original === '1'
    this.linkedArrangements = query.arrangements === '1' && query.standard === '1'
    this.linkedParagraph = Number(query.paragraph)
    this.linkedScope = /^[0-9a-f]{64}$/.test(query.scope || '') ? query.scope : ''
    this.setData({ sourceOnly: this.linkedOriginal && Number.isSafeInteger(this.linkedParagraph) && this.linkedParagraph > 0 })
    return this.load()
  },

  onShow() {
    this.visible = true
    this.setData({ hasAccount: Boolean(typeof getApp === 'function' && getApp().familyAccessToken) })
    if (this.historyRecordId) this.loadHistoryRecord()
    try { this.setData({ familyMode: wx.getStorageSync(preferenceKey + '.mode') === 'adult' }) } catch {}
    if (this.shown) this.load().then(() => { if (!this.data.standardMode) this.restorePendingBrief() })
    this.shown = true
    if (!wx.onNetworkStatusChange || this.networkListener) return
    this.networkListener = ({ isConnected }) => {
      if (!this.visible) return
      if (isConnected) this.load()
      else {
        this.player?.stop()
        this.followup = null
        this.setData({ stale: true })
      }
    }
    wx.onNetworkStatusChange(this.networkListener)
  },

  onHide() {
    this.visible = false
    this.initialListen = false
    this.followup = null
    this.cancel('historyRecordJob')
    this.setData({ historyRecord: null, historyRecordError: '', historyRecordBusy: false })
    this.pendingVoiceQuestion = null
    this.clearVoice()
    this.player?.stop()
    this.cancel('briefPlaybackJob')
    this.cancelHelp()
    this.cancel('guideJob')
    this.cancel('briefJob')
    this.cancel('sourceJob')
    this.cancel('formalClarificationJob')
    this.cancel('promptJob')
    this.cancel('questionJob')
    this.cancel('briefResumeJob')
    this.cancel('initialQueueJob')
    this.setData({ asking: false, fromVoice: false, followupRead: false, voiceBuildings: [], question: '', building: '', date: '' })
  },

  onUnload() {
    this.onHide()
    this.disposed = true
    if (this.networkListener) wx.offNetworkStatusChange?.(this.networkListener)
    this.cancel('guideJob')
    this.cancel('briefJob')
    this.cancel('noticeJob')
    this.cancel('clarificationJob')
    this.cancel('questionJob')
  },

  openQuestionHistory() {
    if (getApp().familyAccessToken) wx.navigateTo({ url: '/pages/questions/index' })
  },

  async loadHistoryRecord() {
    const job = this.begin('historyRecordJob')
    const token = getApp().familyAccessToken
    this.setData({ historyRecord: null, historyRecordBusy: Boolean(token), historyRecordError: token ? '' : historyError(401) })
    if (!token) return
    try {
      const item = await request('/api/me/questions/' + this.historyRecordId,
        { header: { Authorization: 'Bearer ' + token } }, abort => { job.abort = abort })
      if (this.historyRecordJob !== job || token !== getApp().familyAccessToken) return
      const matches = this.base === '/api/notices/' + item.notice_id && item.clarification
      this.setData(matches ? { historyRecord: historyPresentation(item) }
        : { historyRecordError: historyError(404) })
    } catch (error) {
      if (this.historyRecordJob === job && token === getApp().familyAccessToken) {
        this.setData({ historyRecordError: historyError(error.status) })
      }
    } finally {
      if (this.historyRecordJob === job) this.setData({ historyRecordBusy: false })
    }
  },

  cancel(key) {
    const job = this[key]
    this[key] = null
    job?.abort?.()
  },

  begin(key) {
    this.cancel(key)
    const job = {}
    this[key] = job
    return job
  },

  get(path, options, job) {
    const token = typeof getApp === 'function' && getApp().familyAccessToken
    const header = token && path === '/questions' ? {Authorization:'Bearer '+token} : {}
    return request(this.base + path, {...options, header}, abort => { job.abort = abort })
  },

  async load() {
    if (!this.base) return
    this.followup = null
    this.helpDraftAccount = null
    this.questionDraftAccount = null
    this.clearVoice()
    this.player?.stop()
    this.cancel('briefPlaybackJob')
    this.cancel('briefResumeJob')
    this.cancel('initialQueueJob')
    this.cancel('questionJob')
    this.cancel('clarificationJob')
    this.cancel('guideJob')
    this.cancel('sourceJob')
    this.cancel('formalClarificationJob')
    this.cancel('briefJob')
    this.cancelHelp()
    const job = this.begin('noticeJob')
    this.setData({ loading: true, period:null, periodLoading:true, textFaq:[], error: '', asking: false, answer: null, notice: null, plainNotice: false, noticeLead: '', changes: null, relatedCorrections: [], questionMessage: '',
      clarifications: [], clarificationError: '', formalClarification: null, formalClarificationError: '', sourceOpen: false, stale: false,
      guide: null, guideView: null, guideIntent: 'overview', guideBuilding: '', guideLoading: false, guideError: '',
      batchesOpen: false, materialsOpen: false, guideSourcesOpen: false, guideBatches: [], guideBuildings: [], brief: null, briefOpen: false, compactBrief: false, briefSources: [], briefParagraphs: [], briefSourcesOpen: false,
      briefLoading: false, briefError: '', briefPlayback:null, pendingBriefUpdate:false, initialQueueMode:'', questionsOpen: false, typingOpen: false, noticeTextOpen: false, answerTextOpen: false, answerFocus: false, answerSourcesOpen: false, conditionsOpen: false, voiceBuildings: [], formCompleted: false,
      building: '', date: '', question: '', fromVoice: false, followupRead: false, canSeekHelp: false, helpQuestion: '' })
    try {
      const notice = await this.get('', {}, job)
      if (this.noticeJob !== job) return
      rememberNoticeRead(wx, notice)
      const scopeChanged = this.linkedScope && this.linkedScope !== notice.sources_signature
      const linked = Boolean(!scopeChanged && this.linkedParagraph && this.linkedVersion === notice.version &&
        notice.paragraphs.some(item => item.number === this.linkedParagraph))
      const olderOriginal = this.linkedOriginal && this.linkedVersion > 0 && this.linkedVersion !== notice.version
      const sourceMessage = scopeChanged ? '引用依据已有更新或更正，请重新核对当前公告和相关更正。' :
        ((this.linkedParagraph && !linked) || olderOriginal) ? '引用指向先前版本或已变更段落。这里显示的是当前已发布版本。' : ''
      const plainNotice = Array.isArray(notice.rules) && !notice.rules.length &&
        !notice.parent_notice_id && !notice.corrections?.length
      const opening = Array.from(notice.paragraphs[0]?.text?.trim() || '')
      const noticeLead = opening.length > 180 ? opening.slice(0, 180).join('') + '…' : opening.join('')
      const changes = !notice.parent_notice_id && notice.change_snapshot?.base_id === notice.id
        ? rememberSnapshot(wx, notice.change_snapshot, this.readBaseline) : null
      const relatedCorrections = changes?.state === 'same' ? [] : (notice.corrections || [])
        .filter(item => !changes?.items.some(change => change.id === item.id))
      this.setData({
        notice: { ...notice, date: publishedDate(notice.published_at) }, plainNotice, noticeLead,
        loading: false, changes, relatedCorrections, sourceOpen: this.data.standardMode || linked || Boolean(this.linkedOriginal),
        sourceMessage, linkedPoint: linked ? this.linkedParagraph : 0,
      })
      if (this.data.sourceOnly) {
        if (!this.followedInitialLink) {
          this.followedInitialLink = true
          this.setData({ linkedPoint: linked ? this.linkedParagraph : 0 }, () => {
            if (this.noticeJob === job && this.visible !== false) {
              this.scrollTo(linked ? '#paragraph-' + this.linkedParagraph : '#source-status')
            }
          })
        }
        return
      }
      if (this.startOnQuestions) this.setData({questionsOpen:true}, () => this.scrollTo('#questions'))
      const period = this.loadPeriod(notice)
      this.loadTextFaq(notice)
      const clarifications = this.loadClarifications()
      const layout = this.data.standardMode || this.data.askEntry ? this.loadGuide()
        : plainNotice ? this.loadBrief() : this.loadGuide()
      const queueMode = !this.data.standardMode && !this.data.askEntry ? this.loadInitialQueueMode(notice) : Promise.resolve()
      if (this.initialListen) {
        this.initialListen = false
        await Promise.allSettled([period, layout, queueMode])
        if (this.noticeJob === job && this.visible && !this.data.stale && !sourceMessage) {
          if (this.data.period) await this.playNotice()
          else this.setData({noticeTextOpen:true, playMessage:'暂时无法核实公告有效期，请查看当前公告。'})
        }
        return
      }
      if (this.followedInitialLink) return layout
      let target
      if (linked) target = '#paragraph-' + this.linkedParagraph
      else if (this.linkedOriginal) target = sourceMessage ? '#source-status' : '#original'
      else if (this.linkedChange && changes && changes.state !== 'unavailable') target = '#changes'
      else if (this.linkedArrangements) target = '#arrangements'
      if (!target) return Promise.allSettled([layout, queueMode])
      await Promise.allSettled([clarifications, layout, queueMode])
      if (this.noticeJob !== job || this.disposed || this.visible === false) return
      this.followedInitialLink = true
      this.setData({ linkedPoint: linked ? this.linkedParagraph : 0 }, () => {
        if (this.noticeJob === job && this.visible !== false) this.scrollTo(target)
      })
    } catch (error) {
      if (this.noticeJob === job) this.setData({ loading: false, error: error.message })
    }
  },

  async loadPeriod(notice) {
    const job=this.begin('periodJob')
    try {
      const period=await this.get('/listening-period',{},job)
      if(this.periodJob===job && this.data.notice?.version===notice.version) this.setData({period})
    } catch { /* Reading the published original is still possible. */ }
    finally { if(this.periodJob===job) this.setData({periodLoading:false}) }
  },
  playEnded() { return this.playPrompt('ended') },
  async loadTextFaq(notice) {
    try {
      const rows = await request(this.base + '/help-faq')
      if (this.data.notice?.version === notice.version && !this.disposed) this.setData({textFaq:rows})
    } catch { if (!this.disposed) this.setData({textFaq:[]}) }
  },
  async loadClarifications() {
    const notice = this.data.notice
    if (!notice) return
    const job = this.begin('clarificationJob')
    this.setData({ clarificationError: '' })
    try {
      const rows = await this.get('/clarifications', {}, job)
      if (this.clarificationJob === job) this.setData({ clarifications: suggestions(notice, rows) })
    } catch (error) {
      if (this.clarificationJob === job) this.setData({ clarificationError: error.message, clarifications: [] })
    }
  },

  async loadGuide(intent = 'overview', building = '', question = '', date = '') {
    const { notice, stale } = this.data
    if (!notice || stale) return
    this.player?.stop()
    this.cancelHelp()
    const account = questionAccount()
    const job = this.begin('guideJob')
    this.guideQuestionJob = question ? job : null
    this.setData({ guideIntent: intent, guideBuilding: building, guideLoading: true, guideError: '', guide: null, guideView: null,
      batchesOpen: false, materialsOpen: false, guideSourcesOpen: false, guideBatches: [], canSeekHelp: false, helpQuestion: '' })
    try {
      const data = { intent, building, ...(date ? { date } : {}), version: notice.version, sources_signature: notice.sources_signature }
      const guide = await this.get('/guide', { data }, job)
      if (this.guideJob !== job || account !== questionAccount()) return
      if (!this.sameScope(guide, notice)) {
        this.showError('guideError', { status: 409 })
        return
      }
      this.helpDraftAccount = account
      const canSeekHelp = helpStatuses.has(guide.status) || (guide.status === 'no_rules' && (intent !== 'overview' || Boolean(notice.corrections?.length)))
      this.setData({ guide, guideView:presentGuidance(guide), showIdExplanation: (guide.materials || []).some(item => /本人(?:的)?有效(?:的)?身份证原件/.test(item.text)), guideBatches: guide.batches || [],
        guideBuildings: [...new Set([...(this.data.guideBuildings || []), ...(guide.buildings || []),
          ...(guide.batches || []).map(batch => batch.building)].filter(Boolean))],
        canSeekHelp, helpQuestion: question || guideQuestions[intent], helpBuilding: building, helpDate: date,
        ...(question ? { formCompleted: guide.status !== 'select_building' } : {}) })
      return job
    } catch (error) {
      if (this.guideJob === job && account === questionAccount()) this.showError('guideError', error)
    } finally {
      if (this.guideJob === job) this.setData({ guideLoading: false })
    }
  },

  sameScope(result, notice) {
    return result.version === notice.version && result.sources_signature === notice.sources_signature
  },

  chooseGuide(event) {
    const { intent } = event.currentTarget.dataset
    this.clearVoice()
    this.resetAnswer({ building: '', date: '', question: '', fromVoice: false, voiceBuildings: [], questionsOpen: false })
    const pending = this.loadGuide(intent)
    this.scrollTo('#guide-result')
    return pending
  },

  chooseGuideBuilding(event) {
    const { building } = event.currentTarget.dataset
    this.setData({ building })
    return this.loadGuide(this.data.guideIntent, building, this.guideQuestionJob ? this.data.helpQuestion : '', this.data.date)
  },

  toggleMaterials() { this.setData({ materialsOpen: !this.data.materialsOpen }) },

  toggleGuideSources() { this.setData({ guideSourcesOpen: !this.data.guideSourcesOpen }) },

  showBatches() { this.setData({ batchesOpen: !this.data.batchesOpen }) },

  toggleBriefSources() { this.setData({ briefSourcesOpen: !this.data.briefSourcesOpen }) },

  toggleBrief() {
    const { briefOpen } = this.data
    if (briefOpen) {
      if (this.data.playScope === 'brief') this.player?.stop()
      this.cancel('briefJob')
      this.setData({ briefOpen: false, compactBrief: false, brief: null, briefSources: [], briefParagraphs: [], briefSourcesOpen: false, briefLoading: false, briefError: '' })
      return
    }
    return this.loadBrief()
  },

  async loadBrief() {
    const { notice, stale } = this.data
    if (!notice || stale) return
    const job = this.begin('briefJob')
    this.setData({ briefOpen: true, compactBrief: false, brief: null, briefSources: [], briefParagraphs: [], briefSourcesOpen: false, briefLoading: true, briefError: '' })
    try {
      const result = await this.get('/senior-brief', {}, job)
      if (this.briefJob !== job) return
      if (result.version !== notice.version || ((this.data.plainNotice || result.sources_signature) && !this.sameScope(result, notice))) {
        this.showError('briefError', { status: 409 })
        return
      }
      if(this.data.plainNotice && result.status==='correction_present') {
        this.setData({plainNotice:false})
        await this.loadGuide()
        if(this.briefJob!==job) return
      }
      const brief = initialBrief(result)
      const sources = (brief.points || []).flatMap(point => point.citations || [])
        .map(citation => ({ ...citation, key: `${citation.notice_id}:${citation.version}:${citation.paragraph}` }))
      const briefSources = [...new Map(sources.map(source => [source.key, source])).values()]
      const { changes, plainNotice, standardMode } = this.data
      const compactBrief = !standardMode && plainNotice && brief.status === 'approved' &&
        brief.speech_mode !== 'source_fallback' && brief.intro_mode !== 'source_extract' && !changes?.items?.length && !changes?.review && !notice.corrections?.length
      this.setData({ brief, briefSources, compactBrief, briefParagraphs: readingParagraphs((brief.points || []).map(point => point.text)) })
    } catch (error) {
      if (this.briefJob === job) this.setData({ briefError: error.status === 404 ? '暂时没有适老简版，可查看公告原文。' : error.message })
    } finally {
      if (this.briefJob === job) this.setData({ briefLoading: false })
    }
  },

  openQuestions() {
    if (!this.data.standardMode) {
      this.stopAnswer()
      this.cancel('sourceJob')
      this.startOnQuestions = true
    }
    this.cancelHelp()
    this.setData({ questionsOpen: true, askEntry: !this.data.standardMode, typingOpen: this.data.standardMode, canSeekHelp: false,
      ...(!this.data.standardMode ? { sourceOpen:false, sourceMessage:'', answerFocus:false } : {}) }, () => this.scrollTo('#questions'))
  },

  returnToNotice() {
    this.startOnQuestions = false
    this.stopAnswer()
    this.clearVoice()
    this.resetAnswer({ askEntry:false, questionsOpen:false, sourceOpen:false, sourceMessage:'', guideIntent:'overview',
      typingOpen:false, fromVoice:false, voiceBuildings:[], question:'', building:'', date:'' })
    this.scrollTo('#announcement')
    const { notice, plainNotice } = this.data
    if (notice?.paragraphs && !this.data.standardMode) return plainNotice ? this.loadBrief() : this.loadGuide()
  },

  followUp() {
    if (this.data.asking || this.data.stale) return
    const context = this.currentFollowup()
    const followup = context && !this.data.answer?.clarificationUnavailable ? { ...context, pending: true } : null
    this.resetAnswer({ question: '', questionFocused: this.data.standardMode, typingOpen: this.data.standardMode, building: '', date: '',
      fromVoice: false, followupRead: !this.data.standardMode, voiceBuildings: [], questionsOpen: true,
      ...(!this.data.standardMode ? {sourceOpen:false, sourceMessage:''} : {}) })
    this.followup = followup
    this.scrollTo('#questions')
    if (!this.data.standardMode) return this.startVoice()
  },

  currentFollowup() {
    const context = this.followup
    const { notice, stale } = this.data
    if (!context || stale || !notice || context.noticeId !== notice.id || context.account !== questionAccount() ||
        !this.sameScope(context, notice)) {
      this.followup = null
      return null
    }
    return context
  },

  blurQuestion() { this.setData({ questionFocused: false }) },

  showAnswer() {
    if (!this.data.standardMode) this.setData({sourceOpen:false, sourceMessage:''})
    this.scrollTo('#notice-answer')
  },

  toggleTyping() { if (!this.data.typingOpen) this.clearVoice(); this.setData({ typingOpen: !this.data.typingOpen, questionFocused: !this.data.typingOpen }) },
  toggleNoticeText() { this.setData({ noticeTextOpen: !this.data.noticeTextOpen }) },
  toggleAnswerText() { this.setData({ answerTextOpen: !this.data.answerTextOpen }) },
  toggleAnswerSources() { this.setData({ answerSourcesOpen: !this.data.answerSourcesOpen }) },
  playNotice() {
    if (!this.visible || this.data.stale || this.data.loading) return
    if (this.data.guideLoading || this.data.briefLoading || this.data.periodLoading) return
    if (!this.data.period) {
      this.setData({noticeTextOpen:true, playMessage:'暂时无法核实公告有效期，请查看当前公告。'})
      return
    }
    if (this.data.period?.ended) return this.playEnded()
    if (this.data.guideIntent !== 'overview' && this.data.guide?.speech_token) return this.playGuide()
    if (this.data.guideIntent === 'overview') return this.playBrief()
    if (this.data.brief?.speech_token || this.data.pendingBriefUpdate) return this.playBrief()
    if (this.data.guide?.speech_token) return this.playGuide()
    this.setData({ noticeTextOpen: true, playMessage: '暂时不能朗读，可以看下面的文字。' })
  },
  toggleConditions() { this.setData({ conditionsOpen: !this.data.conditionsOpen }) },

  selectQuestion(event) {
    const item = this.data.clarifications[event.currentTarget.dataset.index]
    if (!item) return
    this.clearVoice()
    this.resetAnswer({ typingOpen: true, question: item.standard_question, building: item.building || '', date: item.target_date || '', fromVoice: false, voiceBuildings: [] })
  },

  resetAnswer(values, keepFollowup = false) {
    if (!keepFollowup) this.followup = null
    if (Object.prototype.hasOwnProperty.call(values, 'question')) this.questionDraftAccount = questionAccount()
    this.cancel('questionJob')
    this.cancel('formalClarificationJob')
    if (this.guideJob && this.guideJob === this.guideQuestionJob && this.data.guideLoading) {
      this.cancel('guideJob')
      this.setData({ guideLoading: false })
    }
    this.cancelHelp()
    this.player?.stop()
    this.setData({ canSeekHelp: false, formCompleted: false, followupRead: false, ...values, answer: null, answerFocus: false, answerTextOpen: false, answerSourcesOpen: false,
      formalClarification: null, formalClarificationError: '', asking: false, questionMessage: '', playMessage: '' })
  },

  commonVoiceMaterials(question) {
    const { guide, guideBuilding, building, date } = this.data
    if (date || guideBuilding || questionIntent(question) !== 'materials' || !guide?.buildings?.length) return false
    const selected = mentionedBuildings(building)[0] || building
    const named = [selected, ...mentionedBuildings(question)].filter(Boolean)
    return named.every(item => guide.buildings.includes(item)) &&
      Boolean(guide.rows?.some(row => row.field === 'materials')) && !guide.conflicts?.length
  },

  voiceChoices(question) {
    return this.commonVoiceMaterials(question) ? [] : voiceBuildingChoices(question, this.data.building)
  },

  changeQuestion(event) {
    this.pendingVoiceQuestion = null
    if (this.data.voiceState !== 'idle' || this.data.showedConsent) this.clearVoice()
    const freshConditions = this.data.formCompleted ? { building: '', date: '' } : {}
    this.resetAnswer({ ...freshConditions, question: event.detail.value, followupRead: this.data.followupRead, voiceBuildings: this.data.fromVoice
      ? this.voiceChoices(event.detail.value) : [] }, this.currentFollowup()?.pending === true)
  },

  changeBuilding(event) {
    this.resetAnswer({ building: event.detail.value })
  },

  selectBuilding(event) {
    const { building } = event.currentTarget.dataset
    const tryAgain = this.data.answer?.status === 'select_building'
    this.resetAnswer({ building })
    if (tryAgain) return this.ask()
  },

  reviewBuilding(question, building) {
    if (mentionedBuildings(question).length < 2) return replaceVoiceBuilding(question,building)
    const intent = questionIntent(question)
    return intent ? building+'，'+guideQuestions[intent] : ''
  },
  confirmVoiceBuilding(event) {
    const { building } = event.currentTarget.dataset
    if (!this.data.voiceBuildings.includes(building)) return
    const { question } = this.data
    const reviewed = this.reviewBuilding(question,building)
    this.pendingVoiceQuestion = null
    if (!reviewed) {this.resetAnswer({building,voiceBuildings:[],question:'',voiceMessage:'已选 '+building+'，请再说要询问的事。'});return}
    this.setData({voiceAttempts:0})
    this.resetAnswer({ building, question: reviewed, voiceBuildings: [], voiceMessage: '请核对识别文字，再确认提问。' })
  },

  askQuickQuestion(event) {
    const intent = event.currentTarget.dataset.intent
    if (!['place','time','materials'].includes(intent) || this.data.voiceBuildings.length) return
    this.pendingVoiceQuestion = null
    this.resetAnswer({question:guideQuestions[intent],fromVoice:true,voiceAttempts:0,voiceMessage:''}, this.currentFollowup()?.pending === true)
    return this.ask()
  },

  changeDate(event) {
    this.resetAnswer({ date: event.detail.value })
  },

  clearDate() { this.resetAnswer({ date: '' }) },

  async ask() {
    const { notice, question, building, date, asking, fromVoice, followupRead, standardMode } = this.data
    if (!notice || asking || this.data.stale || this.data.voiceState !== 'idle') return
    if (this.data.voiceBuildings.length) return
    if (!question.trim()) {
      this.setData({ questionMessage: '请先输入问题，或者选择一个公开问题。' })
      return
    }
    const autoRead = !standardMode
    const context = this.currentFollowup()
    const followupToken = context?.pending ? context.token : ''
    const account = questionAccount()
    if (this.questionDraftAccount && this.questionDraftAccount !== account) {
      this.resetAnswer({ question: '' })
      this.setData({ questionMessage: '请重新输入本人的问题。' })
      return
    }
    this.questionDraftAccount = account
    this.helpDraftAccount = account
    const key = text => text.trim().replace(/[？?]+$/, '').trim()
    const published = this.data.clarifications.some(item => key(item.standard_question) === key(question))
    const knownBuildings = mentionedBuildings(question)
    const precise = knownBuildings.length < 2 && voiceBuildingChoices(question, building).length === 0
    const scoped = precise || (this.data.fromVoice && this.commonVoiceMaterials(question))
    const intent = !followupToken && !this.data.plainNotice && !published && scoped && redactQuestion(question) === question ? questionIntent(question) : ''
    if (intent) {
      this.followup = null
      const requestedBuilding = this.commonVoiceMaterials(question) ? '' : building || mentionedBuildings(question)[0] || ''
      this.clearVoice()
      this.cancel('formalClarificationJob')
      this.setData({ fromVoice: false, followupRead: false, answer: null, questionMessage: '', formalClarification: null, formalClarificationError: '' })
      const guideJob = await this.loadGuide(intent, requestedBuilding, question, date)
      if (!guideJob || this.guideJob !== guideJob || account !== questionAccount() || !this.visible) return
      if (autoRead && this.data.guide?.speech_token && this.visible) this.playGuide()
      this.scrollTo('#announcement')
      return
    }
    this.clearVoice()
    this.cancelHelp()
    this.cancel('formalClarificationJob')
    this.player?.stop()
    const job = this.begin('questionJob')
    this.setData({ asking: true, questionMessage: '', answer: null, formalClarification: null, formalClarificationError: '', playMessage: '' })
    try {
      const data = questionData(notice, question, building, date)
      const payload = followupToken ? { ...data, followup_token: followupToken } : data
      const { followup_token: nextToken, ...answer } = await this.get('/questions', { method: 'POST', data: payload }, job)
      if (this.questionJob !== job || account !== questionAccount()) return
      if (!this.sameScope(answer, notice)) {
        this.followup = null
        this.setData({ questionMessage: '公告或补充说明已有更新，请刷新公告。', stale: true })
        return
      }
      if (this.data.clarifications.length) await this.loadClarifications()
      if (this.questionJob !== job || account !== questionAccount()) return
      this.followup = typeof nextToken === 'string' && nextToken
        ? { token: nextToken, account, noticeId: notice.id, version: notice.version,
            sources_signature: notice.sources_signature, pending: false }
        : null
      const questionMessage = ['model_unconfigured', 'model_unavailable', 'invalid_evidence', 'unanswered'].includes(answer.status)
        ? answer.message || '暂时无法自动核实这个问题，可请社区核实。'
        : (answer.status === 'needs_clarification' ? answer.message : '') || statusMessages[answer.status]
          || answer.message || (answer.answer ? '' : '现有通知无法确认这个问题。')
      const showAnswer = Boolean(answer.answer || answer.speech_token || answer.clarification_candidates?.length || answer.citations?.length)
      this.setData({ answer, answerFocus: showAnswer && !['select_building','redaction_required'].includes(answer.status), answerTextOpen: false, questionMessage, questionFocused: false, fromVoice: false, followupRead: false,
        canSeekHelp: helpStatuses.has(answer.status) || answer.correction_review_required === true,
        helpQuestion: question, helpBuilding: answer.building || building, helpDate: date,
        formCompleted: !['select_building', 'redaction_required'].includes(answer.status) }, () => {
        if (this.questionJob === job && this.visible) this.scrollTo(showAnswer ? '#notice-answer' : '#question-result')
      })
      if (autoRead && answer.speech_token && this.visible) this.playAnswer()
    } catch (error) {
      if (this.questionJob === job && account === questionAccount()) {
        if ([401, 403].includes(error.status)) this.followup = null
        this.showError('questionMessage', error)
      }
    } finally {
      if (this.questionJob === job) this.setData({ asking: false })
    }
  },

  requestContact() {
    if (!this.data.notice || this.data.stale) return
    const noticeId = this.data.notice.parent_notice_id || this.data.notice.id
    const account = questionAccount()
    const sameAccount = (this.data.question ? this.questionDraftAccount : this.helpDraftAccount) === account
    const personalStatus = sameAccount && this.data.answer?.personal_status === true
    getApp().pendingResidentHelp = { noticeId, account,
      question: sameAccount ? redactQuestion(this.data.question || this.data.helpQuestion || '') : '',
      personalStatus, registrationStatus: personalStatus && /个人报名结果/.test(this.data.answer.message || '') }
    wx.navigateTo({url:'/pages/help/help?noticeId='+noticeId})
  },
  requestRuleHelp() {
    const { notice, answer, stale, canSeekHelp, helpQuestion } = this.data
    if (!notice || !answer || answer.personal_status || stale || !canSeekHelp || !helpQuestion.trim() || this.helpDraftAccount !== questionAccount()) return
    const noticeId = notice.parent_notice_id || notice.id
    const app = getApp()
    app.pendingResidentHelp = {
      noticeId, question: redactQuestion(helpQuestion), recipient: 'notice_rule', account: questionAccount(),
    }
    wx.navigateTo({ url: '/pages/help/help?noticeId=' + noticeId })
  },
  callOffice() {
    const phone = this.data.answer?.contact_phone
    if (phone && /^[0-9 -]{5,16}$/.test(phone)) wx.makePhoneCall({phoneNumber:phone})
  },
  openHelp() {
    const { canSeekHelp, helpQuestion, helpBuilding, helpDate, stale } = this.data
    if (!canSeekHelp || stale || !helpQuestion.trim()) return
    this.cancelHelp()
    this.setData({ helpPreview: { question: redactQuestion(helpQuestion), building: helpBuilding,
      target_date: helpDate, request_id: newRequestId() } }, () => this.scrollTo('#community-help'))
  },

  cancelHelp() {
    this.cancel('helpJob')
    this.setData({ helpPreview: null, helpConfirmed: false, helpBusy: false, helpReceipt: null, helpError: '' })
  },

  editHelp(event) {
    if (!this.data.helpPreview || this.data.helpBusy) return
    this.setData({ helpPreview: { ...this.data.helpPreview, question: event.detail.value, request_id: newRequestId() },
      helpConfirmed: false, helpError: '' })
  },

  confirmHelp(event) { this.setData({ helpConfirmed: event.detail.value.includes('reviewed') }) },

  async submitHelp() {
    const { helpPreview, notice, stale, helpBusy, helpConfirmed, canSeekHelp } = this.data
    if (!notice || !canSeekHelp || stale || helpBusy || !helpConfirmed || !helpPreview?.question.trim()) return
    const redacted = redactQuestion(helpPreview.question)
    if (redacted !== helpPreview.question) {
      this.editHelp({ detail: { value: redacted } })
      this.setData({ helpError: '已隐藏预览中识别到的个人信息，请再次核对。' })
      return
    }
    const job = this.begin('helpJob')
    this.setData({ helpBusy: true, helpError: '' })
    try {
      const helpReceipt = await this.get('/clarification-requests',
        { method: 'POST', data: clarificationRequest(notice, helpPreview) }, job)
      if (this.helpJob === job) this.setData({ helpReceipt, helpPreview: null, helpConfirmed: false })
    } catch (error) {
      if (this.helpJob === job) this.showError('helpError', error)
    } finally {
      if (this.helpJob === job) this.setData({ helpBusy: false })
    }
  },

  showError(field, error) {
    const outdated = [404, 409, 410].includes(error.status)
    if (outdated) this.followup = null
    this.setData({
      [field]: outdated ? '公告或补充说明已有更新，请先重新读取公告。' : error.message,
      stale: outdated || this.data.stale,
    })
  },

  reload() {
    this.setData({ stale: false })
    return this.load()
  },

  startVoice(autoEnd = false) {
    if (this.data.voiceState !== 'idle' || this.data.asking || !this.visible || !this.data.notice || this.data.stale) return
    this.voiceAutoEndRequested = !this.data.standardMode && (autoEnd === true || this.data.followupRead)
    if (!wx.getStorageSync(permissionKey)) {
      this.setData({ showedConsent: true, voiceMessage: '' })
      return
    }
    this.authorizeRecording()
  },

  retryVoice() {
    if (this.data.voiceState !== 'idle' || this.data.asking || this.data.stale) return
    const followupRead = this.data.followupRead
    this.pendingVoiceQuestion = null
    this.resetAnswer({question:'',fromVoice:false,voiceBuildings:[],voiceAttempts:0,
      followupRead, questionFocused:false, typingOpen:false}, this.currentFollowup()?.pending === true)
    this.startVoice(true)
  },

  openPrivacy() {
    if (!wx.openPrivacyContract) {
      this.setData({ voiceMessage: '当前微信版本无法打开隐私说明，请更新微信或直接打字。' })
      return
    }
    wx.openPrivacyContract({ fail: () => this.setData({ voiceMessage: '暂时无法打开微信隐私说明。' }) })
  },

  acceptVoice() {
    wx.setStorageSync(permissionKey, true)
    this.setData({ showedConsent: false })
    this.authorizeRecording()
  },

  declineVoice() { this.setData({ showedConsent: false }) },

  openSettings() {
    wx.openSetting({
      success: result => {
        if (result.authSetting['scope.record']) this.setData({ voiceNeedsSettings: false, voiceMessage: '' })
      },
    })
  },

  async authorizeRecording() {
    this.cancel('promptJob')
    if (this.data.formCompleted) this.resetAnswer({ building: '', date: '', question: '', fromVoice: false, voiceBuildings: [] })
    const job = this.begin('voiceJob')
    job.followup = this.data.followupRead
    job.autoEnd = this.voiceAutoEndRequested === true
    job.account = questionAccount()
    job.notice = this.data.notice
    this.player?.stop()
    this.setData({ voiceState: 'authorizing', voiceMessage: '', voiceNeedsSettings: false })
    try {
      if (!wx.requirePrivacyAuthorize) throw new Error('当前微信版本无法使用隐私授权，请更新微信或直接打字。')
      await authorize(wx.requirePrivacyAuthorize)
      if (!this.voiceActive(job)) return
      try {
        await authorize(wx.authorize, { scope: 'scope.record' })
      } catch {
        if (this.voiceActive(job)) this.setData({ voiceNeedsSettings: true })
        throw new Error('请允许使用麦克风。也可以直接打字提问。')
      }
      if (this.voiceActive(job)) this.record(job)
    } catch (error) {
      if (this.voiceActive(job)) this.setData({ voiceState: 'idle', voiceMessage: error.message || '请先同意微信小程序隐私保护指引。' })
    }
  },

  voiceActive(job) {
    return this.visible && !this.disposed && this.voiceJob === job
  },

  record(job) {
    if (!recorder) recorder = sharedRecorder(wx, removeFile)
    const started = recorder.start({
      owner: job,
      autoEnd: job.autoEnd,
      autoEndAvailable: voiceAutoEnd => {
        if (this.voiceActive(job)) this.setData({ voiceAutoEnd })
      },
      state: voiceState => {
        job.recording = voiceState !== 'idle'
        if (this.voiceActive(job)) this.setData({ voiceState })
      },
      error: voiceMessage => {
        if (this.voiceActive(job)) this.setData({ voiceState: 'idle', voiceMessage })
      },
      file: path => this.transcribe(job, path),
    })
    if (!started) this.setData({ voiceState: 'idle', voiceMessage: '麦克风正在结束上一段录音，请稍后再试。' })
  },

  stopRecording() {
    if (this.voiceJob?.recording) recorder.finish(false, this.voiceJob)
  },

  clearVoice() {
    const job = this.voiceJob
    this.cancel('voiceJob')
    this.voiceAutoEndRequested = false
    if (job?.recording) recorder.finish(true, job)
    if (job?.path) {
      removeFile(job.path)
      job.path = null
    }
    if (!this.disposed) this.setData({ voiceState: 'idle', showedConsent: false, voiceMessage: '', voiceNeedsSettings: false, voiceAutoEnd: false })
  },

  async playPrompt(kind) {
    const attempt = this.begin('promptJob')
    try {
      const line = await this.get('/voice/prompt',{data:{kind}},attempt)
      if (this.promptJob === attempt && this.visible && this.data.voiceState === 'idle') this.playToken(line.speech_token,'prompt')
    } catch { /* The same prompt remains visible. */ }
  },
  async transcribe(job, path) {
    job.recording = false
    if (!this.voiceActive(job)) {
      removeFile(path)
      return
    }
    const { notice } = this.data
    if (job.notice && (this.data.stale || !notice || job.notice.id !== notice.id || !this.sameScope(job.notice, notice) || job.account !== questionAccount())) {
      removeFile(path)
      this.setData({voiceState:'idle', voiceMessage:'账号或通知已变更，请重新录音。'})
      return
    }
    job.path = path
    let prompt = '', autoSubmit = false, reviewReady = false
    this.setData({ voiceState: 'transcribing', voiceMessage: '' })
    try {
      const result = await this.get('/voice/transcribe', { filePath: path, data: {
        version: String(notice.version), sources_signature: notice.sources_signature,
      } }, job)
      if (!this.voiceActive(job)) return
      if (job.account !== undefined && job.account !== questionAccount()) {
        this.setData({voiceMessage: '账号已变更，请重新录音。'})
        return
      }
      if (typeof result?.text !== 'string' || !result.text.trim()) throw new Error('没有听清，请重录或直接打字。')
      if (result.text.trim().length > 500) throw new Error('这段话太长，请只说一个简短的问题。也可以直接打字。')
      const question = recognizedQuestion(result.text)
      const named = mentionedBuildings(question)
      if (this.pendingVoiceQuestion) {
        if (named.length === 1 && this.data.voiceBuildings.includes(named[0])) {
          const reviewed = this.reviewBuilding(this.pendingVoiceQuestion,named[0])
          this.pendingVoiceQuestion = null
          this.resetAnswer({building:named[0],question:reviewed,fromVoice:true,questionFocused:false,voiceBuildings:[],voiceAttempts:0})
          reviewReady = true
          this.setData({voiceMessage:reviewed ? '请核对识别文字，再确认提问。' : '楼号已确认，请再说要询问的事。'})
        } else {
          prompt = 'choose'
          this.setData({voiceAttempts:2,voiceMessage:'请点选楼栋，或请家人、社区帮忙。'})
        }
      } else {
        const voiceBuildings = this.voiceChoices(question)
        this.pendingVoiceQuestion = voiceBuildings.length ? question : null
        this.resetAnswer({question,fromVoice:true,followupRead:job.followup === true,questionFocused:false,voiceBuildings,voiceAttempts:voiceBuildings.length ? 1 : 0},
          !voiceBuildings.length && this.currentFollowup()?.pending === true)
        if (voiceBuildings.length) prompt = 'building'
        autoSubmit = job.followup === true && result.auto_submit === true && !voiceBuildings.length &&
          named.length < 2 && question.length >= 4 &&
          result.text.trim().length <= 500 && redactQuestion(question) === question
        reviewReady = !autoSubmit
        this.setData({voiceMessage:prompt ? '请再说一次楼号，或者直接点选。' : autoSubmit ? '已听清，正在查询答复。' : '请核对识别文字，再确认提问。'})
      }
    } catch (error) {
      if (this.voiceActive(job)) {
        if (error.status === 422 || !error.status && /听清/.test(error.message)) {
          const attempts = (this.data.voiceAttempts || 0)+1
          prompt = attempts === 1 ? 'retry' : 'choose'
          this.setData({voiceAttempts:attempts,voiceMessage:attempts === 1 ? '刚才没听清，请再说一次。' : '您可点选问题，或请家人、社区帮忙。'})
        } else this.showError('voiceMessage', error)
      }
    } finally {
      if (job.path === path) removeFile(path)
      job.path = null
      if (this.voiceActive(job)) this.setData({ voiceState: 'idle' }, () => {
        if (reviewReady && this.voiceActive(job) && this.data.fromVoice) this.scrollTo('#voice-review')
      })
    }
    if (this.voiceActive(job) && prompt) return this.playPrompt(prompt)
    if (this.voiceActive(job) && autoSubmit && !this.data.stale && job.account === questionAccount() &&
        this.sameScope(this.data.notice, notice)) return this.ask()
  },

  initialQueueItem(queue, scope) {
    return Array.isArray(queue) && queue.find(item => Number(item.notice_id) === Number(scope.noticeId) &&
      Number(item.version) === Number(scope.version) && (!scope.building || item.building === scope.building) &&
      (isFollowup(item) || item.speech_mode === 'current_arrangement'))
  },

  async loadInitialQueueMode(notice) {
    const job = this.begin('initialQueueJob')
    const scope = { noticeId:notice.id, version:notice.version, account:listeningAccount(), building:this.data.guideBuilding || '' }
    try {
      const queue = await getQueue(scope.building, abort => {job.abort = abort})
      if (this.initialQueueJob !== job || this.data.notice?.id !== scope.noticeId || this.data.notice?.version !== scope.version ||
          scope.account !== listeningAccount() || scope.building !== (this.data.guideBuilding || '')) return
      this.setData({initialQueueMode:this.initialQueueItem(queue, scope)?.speech_mode || ''})
    } catch {
      // A label is advisory only; a fresh queue is required before playback.
    }
  },

  async playBrief() {
    if (this.data.period?.ended && !this.data.pendingBriefUpdate) return this.playEnded()
    const notice = this.data.notice
    if (!notice || !this.visible || this.data.stale) return
    this.clearVoice()
    this.player?.stop()
    const job = this.begin('briefPlaybackJob')
    Object.assign(job, { noticeId:notice.id, version:notice.version, account:listeningAccount(),
      requestedBuilding:this.data.guideBuilding || '', building:this.data.guideBuilding || (this.data.pendingBriefUpdate ? this.briefScope?.building : '') || '' })
    this.setData({ playScope:'brief', playState:'loading', playMessage:'' })
    try {
      const queue = await getQueue(job.building, abort => {job.abort = abort})
      if (!this.briefPlaybackActive(job)) return
      const update = this.initialQueueItem(queue, job)
      if (update) {
        this.setData({initialQueueMode:update.speech_mode, briefOpen:true})
        return await this.playBriefFollowup(job, update)
      }
      this.setData({initialQueueMode:'', pendingBriefUpdate:false})
      if (!Array.isArray(queue) || queue.some(item => Number(item.notice_id) === job.noticeId && (Number(item.version) !== job.version || (job.building && item.building !== job.building)))) throw Error('通知或收听范围已更新，请重新读取。')
      const { brief } = this.data
      if (!brief?.speech_token) {
        if (this.data.guide?.speech_token) return this.playGuide()
        this.setData({playState:'idle',noticeTextOpen:true,playMessage:'暂无可朗读的简版，请查看当前通知。'})
        return
      }
      this.setData({briefPlayback:null})
      await this.playBriefClip(job, brief.speech_token)
    } catch (failure) {
      this.briefPlaybackError(job, failure)
    }
  },

  briefPlaybackActive(job) {
    return this.visible && !this.data.stale && this.briefPlaybackJob === job && listeningAccount() === job.account &&
      this.data.notice?.id === job.noticeId && this.data.notice?.version === job.version &&
      (this.data.guideBuilding || '') === job.requestedBuilding
  },

  async findBriefFollowup(job, previous) {
    const queue = await getQueue(job.building, abort => {job.abort = abort})
    return queue.find(item => item.notice_id === job.noticeId && item.version === job.version && (!job.building || job.building === item.building) && item.item_id !== previous && isFollowup(item))
  },

  async playBriefFollowup(job, item) {
    const clip = await getCorrectionSpeech(item, abort => {job.abort = abort}, true)
    if (!this.briefPlaybackActive(job)) return
    if (!clip.speech_token) throw new Error('暂时无法朗读，请查看下方内容。')
    this.setData({briefPlayback:{text:clip.speech_text, citations:clip.citations || [], mode:item.speech_mode}})
    await this.playBriefClip(job, clip.speech_token, item, clip.current_brief === true, clip.speech_notice_id)
  },

  async playBriefClip(job, token, item, currentBrief = false, speechNoticeId) {
    let began
    this.player = speechPlayer(speechNoticeId ? '/api/notices/' + speechNoticeId : this.base, token, (playState, message) => {
      if (this.briefPlaybackActive(job)) this.setData({playState,playMessage:message || '', ...(playState === 'error' ? {noticeTextOpen:true} : {})})
    }, async () => {
      if (!began || !this.briefPlaybackActive(job)) return
      try {
        const recorded = await began
        if (recorded.failure) throw recorded.failure
        if (!this.briefPlaybackActive(job)) return
        const receipt = item || recorded.item
        if (receipt) {
          try {
            if (!job.account && receipt.receipt_key) {
              const current = (await getQueue(receipt.building || job.building, abort => {job.abort = abort})).find(entry => entry.notice_id === receipt.notice_id)
              if (!this.briefPlaybackActive(job)) return
              if (current?.item_id !== receipt.item_id || current.receipt_key !== receipt.receipt_key) throw Object.assign(new Error('通知已更新，请重新读取。'), {status:409})
            }
            await complete(receipt, undefined, job.account)
          } catch (failure) {
            if (failure.status !== 409 || !this.briefPlaybackActive(job)) throw failure
            const update = await this.findBriefFollowup(job, receipt.item_id)
            if (update && this.briefPlaybackActive(job)) { this.setData({pendingBriefUpdate:true, initialQueueMode:update.speech_mode}); return }
            throw failure
          }
        }
        if (!this.briefPlaybackActive(job)) return
        const update = await this.findBriefFollowup(job, receipt?.item_id)
        if (!this.briefPlaybackActive(job)) return
        if (update) this.setData({pendingBriefUpdate:true, initialQueueMode:update.speech_mode})
        else {
          this.briefScope = null
          this.setData({pendingBriefUpdate:false, initialQueueMode:''})
        }
      } catch (failure) {
        this.briefPlaybackError(job, failure)
      }
    }, () => {
      if (!this.briefPlaybackActive(job)) return
      this.briefScope = { noticeId:job.noticeId, account:job.account, building:job.building }
      began = (item && !currentBrief ? start(item, token, job.account).then(() => ({item})) :
        startBrief(job.noticeId, item?.building || job.building, token, job.account)).catch(failure => ({failure}))
    }, {prefetch:true})
    await this.player.play()
  },

  briefPlaybackError(job, failure) {
    if (this.briefPlaybackActive(job)) this.setData({playState:'error',noticeTextOpen:true,playMessage:failure.message || '暂时无法朗读。'})
  },

  async restorePendingBrief() {
    const scope = this.briefScope
    if (!scope || !this.visible || scope.account !== listeningAccount() ||
        this.data.sourceOnly || scope.noticeId !== this.data.notice?.id) return
    const job = this.begin('briefResumeJob')
    try {
      const queue = await getQueue(scope.building, abort => {job.abort = abort})
      if (this.briefResumeJob !== job || !this.visible || scope.account !== listeningAccount()) return
      const pending = queue.find(item => item.notice_id === scope.noticeId && item.version === this.data.notice?.version && isFollowup(item))
      if (pending) this.setData({pendingBriefUpdate:true,briefOpen:true,initialQueueMode:pending.speech_mode})
    } catch {
      // Reopen without prompting if the current queue cannot be verified.
    }
  },

  playGuide() { if(this.data.period?.ended) return this.playEnded(); this.playToken(this.data.guide?.speech_token, 'guide') },

  playAnswer() { this.playToken(this.data.answer?.speech_token, 'answer') },

  playToken(token, playScope) {
    if (!token || !this.visible || this.data.stale) return
    this.cancel('briefPlaybackJob')
    this.setData({ playScope })
    this.clearVoice()
    this.player?.stop()
    this.player = speechPlayer(this.base, token, (playState, message) => {
      if (this.disposed) return
      this.setData({ playState, playMessage: message || '', ...(playState === 'error' ? (playScope === 'answer' ? {answerTextOpen:true} : {noticeTextOpen:true}) : {}) })
    })
    this.player.play()
  },

  stopAnswer() {
    this.player?.stop()
    this.cancel('briefPlaybackJob')
    this.setData({playState:'idle',playMessage:''})
  },

  showOriginal() { return this.revealSource() },

  toggleSource() {
    if (!this.data.sourceOpen) return this.revealSource()
    this.setData({ sourceOpen: false })
  },

  async revealSource(paragraph) {
    const notice = this.data.notice
    if (!notice || !this.base) return
    this.stopAnswer()
    const job = this.begin('sourceJob')
    try {
      const current = await this.get('', {}, job)
      if (this.sourceJob !== job || this.data.notice !== notice) return
      const available = !paragraph || current.paragraphs.some(item => item.number === paragraph)
      if (!this.sameScope(current, notice) || !available) {
        this.sourceUnavailable('公告或关联依据已更新，请先重新读取公告。', true)
        return
      }
      this.setData({ sourceOpen: true, sourceMessage: '', linkedPoint: paragraph || 0 }, () =>
        this.scrollTo(paragraph ? '#paragraph-' + paragraph : '#original'))
    } catch (error) {
      if (this.sourceJob !== job) return
      const outdated = [404, 409, 410].includes(error.status)
      this.sourceUnavailable(outdated ? '公告或关联依据已更新，请先重新读取公告。' :
        '暂时无法联网核对原文，请稍后重试。', outdated)
    }
  },

  sourceUnavailable(sourceMessage, stale) {
    if (stale) this.followup = null
    this.setData({ sourceOpen: false, sourceMessage, stale: stale || this.data.stale }, () => this.scrollTo('#source-status'))
  },

  async openClarification() {
    const { notice, answer, stale } = this.data
    const account = questionAccount()
    if (this.followup && this.followup.account !== account) {
      this.resetAnswer({ question: '' })
      return
    }
    const reference = answer?.clarification
    const id = Number(reference?.id)
    if (stale || !notice || !Number.isSafeInteger(id) || id < 1) return
    const job = this.begin('formalClarificationJob')
    this.setData({ formalClarification: null, formalClarificationError: '' })
    try {
      const item = await this.get('/clarifications/' + id, {}, job)
      if (this.formalClarificationJob !== job || this.data.answer !== answer || account !== questionAccount()) return
      const current = Number(item.id) === id && Number(item.notice_id) === Number(notice.id) &&
        Number(item.version) === Number(notice.version) && Number(item.version) === Number(reference.version)
      if (!current) throw Object.assign(new Error(), { status: 409 })
      this.setData({ formalClarification: item, answer: { ...answer, clarificationUnavailable: false } }, () => this.scrollTo('#formal-clarification'))
    } catch (error) {
      if (this.formalClarificationJob !== job || account !== questionAccount()) return
      if ([404, 409, 410].includes(error.status)) this.followup = null
      this.cancel('clarificationJob')
      this.stopAnswer()
      const clarifications = this.data.clarifications.filter(item => Number(item.id) !== id)
      this.setData({ formalClarificationError: publicClarificationError(error.status), clarifications,
        answer: { ...answer, speech_token: null, clarificationUnavailable: true } },
        () => this.scrollTo('#formal-clarification'))
    }
  },

  openCitation(event) {
    const { id, version, paragraph } = event.currentTarget.dataset
    if (Number(id) !== this.data.notice.id) {
      wx.navigateTo({ url: '/pages/detail/index?id=' + Number(id) + '&version=' + Number(version) + '&paragraph=' + Number(paragraph) + (this.data.standardMode ? '&standard=1' : '') })
      return
    }
    if (Number(version) !== this.data.notice.version) {
      this.sourceUnavailable('引用指向先前版本。请重新读取公告与答复。', true)
      return
    }
    return this.revealSource(Number(paragraph))
  },

  scrollTo(selector) {
    wx.pageScrollTo?.({ selector, duration: 250 })
  },
})
