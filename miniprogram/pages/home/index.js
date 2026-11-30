const { request } = require('../../lib/api')
const { getQueue, complete, start, startBrief, getCorrectionSpeech, isFollowup, listeningAccount: account } = require('../../lib/listening')
const { presentGuidance } = require('../../lib/current-guidance')
const { speechPlayer } = require('../../lib/speech')
const { publishedDate } = require('../../lib/notices')
const { initialBrief, briefPoints, readingParagraphs } = require('../../lib/community')
const { switchInterface } = require('../../lib/resident-interface')

Page({
  data: {
    currentItem:null, finished:false, hasNext:false, unreadReplies:0, readingOpen:false, servicesOpen:false, signedIn:false,
    featured: null, correction: null, correctionPresent: false, loading: true, error: '', preferenceError: '',
    guideView:null, guideBuilding:'', playState: 'idle', playMessage: '', speechText: '', previewPoints: [], previewSources: [], previewParagraphs: [], previewSourcesOpen: false, schedule: [], previewText: '', sourceFallback:false,
  },

  onShow() {
    this.repliesVisible = true
    this.setData({ signedIn:Boolean(account()) })
    this.refreshReplies()
    return this.load()
  },
  async refreshReplies() {
    const token = typeof getApp === 'function' && getApp().familyAccessToken
    this.stopReplyRefresh()
    if (this.replyToken !== token) this.setData({ unreadReplies: 0 })
    this.replyToken = token
    if (!token) return
    const job = {}
    this.replyJob = job
    try {
      const summary = await request('/api/me/help/unread-staff', { header: { Authorization: 'Bearer ' + token } },
        cancel => { job.cancel = cancel })
      if (this.replyJob !== job) return
      const count = getApp().familyAccessToken === token ? summary?.count : 0
      this.setData({ unreadReplies: Number.isInteger(count) && count > 0 ? count : 0 })
    } catch (error) {
      if (this.replyJob === job && (error.status === 401 || getApp().familyAccessToken !== token)) {
        this.setData({ unreadReplies: 0 })
      }
      if (error.status === 401 && getApp().familyAccessToken === token && this.replyJob === job) this.replyJob = null
    } finally {
      if (this.replyJob === job) {
        this.replyJob = null
        if (this.repliesVisible && getApp().familyAccessToken) {
          this.replyTimer = setTimeout(() => this.refreshReplies(), 10000)
          this.replyTimer?.unref?.()
        }
      }
    }
  },
  stopReplyRefresh() {
    clearTimeout(this.replyTimer)
    this.replyTimer = null
    const job = this.replyJob
    this.replyJob = null
    job?.cancel?.()
  },
  onHide() {
    this.repliesVisible = false
    this.stopReplyRefresh()
    this.feedJob?.cancel?.()
    this.feedJob?.cancelPreview?.()
    this.feedJob?.cancelQueue?.()
    this.feedJob = null
    this.stopListening()
  },
  onUnload() { this.onHide() },
  onPullDownRefresh() {
    this.refreshReplies()
    this.load().finally(() => wx.stopPullDownRefresh())
  },

  async load() {
    this.feedJob?.cancel?.()
    this.feedJob?.cancelPreview?.()
    this.feedJob?.cancelQueue?.()
    this.stopListening()
    const previous = this.data.finished && this.data.currentItem
    const sameAccount = this.queueAccount === account()
    const keep = sameAccount && previous
    this.queueAccount = account()
    if (!sameAccount) {
      this.skipped = null
      this.interrupted = null
    }
    const building = this.interrupted?.building || (sameAccount ? this.data.guideBuilding : '') || ''
    this.rows = []
    this.setData({ guideView:null, readingOpen:false, guideBuilding:building, loading: true, error: '', finished:false, hasNext:false, currentItem:null, featured: null, correction: null, correctionPresent: false, speechText: '', previewPoints: [], previewSources: [], previewParagraphs: [], previewSourcesOpen: false, schedule: [], previewText: '', sourceFallback:false })
    const job = {}
    this.feedJob = job
    try {
      const [rows, queue] = await Promise.all([
        request('/api/notices', {}, cancel => { job.cancel = cancel }),
        getQueue(building, cancel => { job.cancelQueue = cancel })
      ])
      if (this.feedJob !== job) return
      this.rows = rows.map(row => ({ ...row, date: publishedDate(row.published_at) }))
      const remaining = queue.filter(row => !this.skipped?.has(row.item_id))
      const followup = remaining.find(row => row.notice_id === this.interrupted?.noticeId && isFollowup(row))
      const oldNotice = keep && this.rows.find(row => row.id === keep.notice_id && row.version === keep.version)
      const keepFinished = Boolean(!followup && oldNotice && !remaining.some(row => row.notice_id === keep.notice_id && row.item_id !== keep.item_id))
      const item = followup || (keepFinished ? keep : remaining[0])
      const featured = item && this.rows.find(row => row.id === item.notice_id && row.version === item.version)
      const correction = this.rows.find(row => row.parent_notice_id === featured?.id) || null
      this.setData({
        featured:featured || null, currentItem:item || null, finished:keepFinished, hasNext:remaining.some(entry => entry.item_id !== item?.item_id),
        playMessage:featured ? '' : '今天没有更多待听通知了。', correction, correctionPresent: Boolean(correction),
      })
      if (featured && !keepFinished && !isFollowup(item)) this.previewBrief(featured, job)
    } catch (error) {
      if (this.feedJob === job) this.setData({ error: error.message })
    } finally {
      if (this.feedJob === job) this.setData({ loading: false })
    }
  },

  async previewBrief(notice, job) {
    try {
      const brief = await request('/api/notices/' + notice.id + '/senior-brief', {}, cancel => { job.cancelPreview = cancel })
      if (this.feedJob !== job || job.cancelledPreview || brief.version !== notice.version) return
      if (brief.status === 'correction_present') {
        this.showCorrection(brief)
        const guide=await this.fetchGuidance(notice,brief,this.data.currentItem?.building || '',cancel=>{job.cancelPreview=cancel})
        if(this.feedJob===job && !job.cancelledPreview) this.showGuidance(guide)
        return
      }
      if (brief.status !== 'approved' && brief.speech_mode !== 'source_fallback') return
      this.showBrief(initialBrief(brief))
    } catch {
      // Playback retries the approved brief when the resident presses Listen.
    }
  },

  changeMode() {
    this.stopListening()
    switchInterface('standard')
  },

  toggleReading() { this.setData({ readingOpen: !this.data.readingOpen }) },
  toggleServices() { this.setData({ servicesOpen: !this.data.servicesOpen }) },

  togglePreviewSources() { this.setData({ previewSourcesOpen: !this.data.previewSourcesOpen }) },

  previewSources(points) {
    return [...new Map(points.flatMap(point => point.sources || []).map(source => [source.url, source])).values()]
  },

  showBrief(brief) {
    const previewPoints = briefPoints(brief)
    const schedule = previewPoints.filter(point => point.schedule)
    this.setData({ correctionPresent:false, correction:null, guideView:null, previewPoints, previewParagraphs:readingParagraphs(previewPoints.map(point => point.text)), previewSources:this.previewSources(previewPoints), previewSourcesOpen:false, schedule, previewText: brief.speech_text || '',
      sourceFallback:brief.intro_mode === 'source_extract' })
  },

  showCorrection(brief) {
    this.setData({
      correctionPresent: true, guideView:null, correction: brief.corrections?.[0] || this.data.correction,
      previewPoints: [], previewSources: [], previewParagraphs: [], previewSourcesOpen: false, schedule: [], previewText: '', speechText: '', sourceFallback:false,
    })
  },

  fetchGuidance(notice,brief,building,cancel) {
    return request('/api/notices/'+notice.id+'/guide',{data:{intent:'overview',building,
      version:notice.version,sources_signature:brief.sources_signature}},cancel)
  },
  showGuidance(guide) {
    const guideView=presentGuidance(guide)
    this.setData({guideView,previewPoints:guideView.points,previewParagraphs:[],previewSources:this.previewSources(guideView.points),previewSourcesOpen:false,speechText:'',previewText:''})
  },
  toggleOtherBuilding(){this.setData({otherBuildingOpen:!this.data.otherBuildingOpen,otherBuildingNumber:''})},
  inputOtherBuilding(event){this.setData({otherBuildingNumber:event.detail.value})},
  chooseOtherBuilding(){
    const number=this.data.otherBuildingNumber || ''
    if(!/^[1-9][0-9]{0,3}$/.test(number)) {this.setData({playMessage:'请输入楼号，如 4。'});return}
    this.setData({otherBuildingOpen:false})
    return this.chooseHomeBuilding({currentTarget:{dataset:{building:number+'号楼'}}})
  },
  chooseHomeBuilding(event) {
    this.stopListening()
    this.interrupted = null
    this.setData({guideBuilding:event.currentTarget.dataset.building,guideView:null,previewPoints:[],previewSources:[],previewParagraphs:[],previewSourcesOpen:false})
    return this.listen()
  },
  async listen(followup) {
    if (this.data.playState === 'loading' || this.data.playState === 'playing') {
      this.stopListening()
      return
    }
    let notice = this.data.featured
    if (!notice) {
      this.setData({ playMessage: this.data.loading ? '正在读取通知，请稍候。' : '暂无可收听的通知。' })
      return
    }
    if (this.feedJob) {
      this.feedJob.cancelledPreview = true
      this.feedJob.cancelPreview?.()
    }
    let item = this.data.currentItem
    const replay = this.data.finished
    const building = this.data.guideBuilding || item?.building || ''
    const base = '/api/notices/' + notice.id
    const job = { item, building, account: account() }
    this.playJob = job
    this.setData({ finished:false, playState: 'loading', playMessage: '', speechText: '' })
    try {
      const setCancel = cancel => { job.cancel = cancel }
      const fresh = followup?.item_id ? [followup] : await getQueue(building, setCancel)
      if (this.playJob !== job || job.account !== account()) return
      let current = fresh.find(entry => entry.notice_id === item?.notice_id && (!replay || isFollowup(entry)))
      if (replay && !current) {
        const available = await getQueue(building, setCancel, { includeCompleted:true, replayFull:true })
        current = available.find(entry => entry.notice_id === item?.notice_id)
      }
      if (this.playJob !== job || job.account !== account()) return
      if (!current) {
        this.setData({playState:'error',playMessage:'播放安排已更新，请查看下一条。'})
        return
      }
      if (current.version !== notice.version) {
        notice = await request(base, {}, setCancel)
        if (this.playJob !== job || job.account !== account()) return
        if (notice.version !== current.version) throw new Error('播放安排已更新，请重新读取。')
        this.setData({ featured:notice })
      }
      job.item = item = current
      this.setData({currentItem:item})
      if ((item.speech_mode && item.speech_mode !== 'normal') ||
          (!item.speech_mode && ['correction','status'].includes(item.kind))) {
        const clip = await getCorrectionSpeech(item, cancel => { job.cancel=cancel }, true)
        if (this.playJob !== job || job.account !== account()) return
        if (clip.current_brief === true) {
          job.currentBrief = true
          this.showBrief({ ...clip, points: clip.points || clip.intro_points || [] })
          this.setData({ speechText:clip.speech_text })
          return await this.playClip(base,clip.speech_token,job)
        }
        this.setData({speechText:clip.speech_text,previewText:clip.speech_text,previewPoints:[],previewSources:[],previewParagraphs:[],previewSourcesOpen:false,schedule:[],
          guideView:{message:clip.speech_text,points:[],sources:(clip.citations || []).map(ref => ({
            paragraph:ref.paragraph,url:'/pages/detail/index?id='+ref.notice_id+'&version='+ref.version+'&paragraph='+ref.paragraph+'&original=1'
          })),buildings:item.buildings || []}})
        return await this.playClip(base,clip.speech_token,job)
      }
      let brief = await request(base + '/senior-brief', {}, cancel => { job.cancel = cancel })
      if (this.playJob !== job) return
      if (brief.status === 'correction_present' && brief.version === notice.version) {
        this.showCorrection(brief)
        const guide=await this.fetchGuidance(notice,brief,this.data.guideBuilding || item?.building || '',cancel=>{job.cancel=cancel})
        if(this.playJob!==job) return
        this.showGuidance(guide)
        if(!guide.speech_token){
          this.setData({playState:'idle',readingOpen:true,playMessage:this.data.guideView.buildings.length?'':guide.message || '请查看当前办理指引。'})
          return
        }
        brief={...brief,...guide,status:'approved'}
      } else if ((brief.status !== 'approved' && brief.speech_mode !== 'source_fallback') || brief.version !== notice.version) {
        this.setData({ previewPoints: [], previewSources: [], previewParagraphs: [], previewSourcesOpen: false, schedule: [], previewText: '', playState: 'idle', playMessage: brief.message || '当前通知的适老简版尚不可收听，请查看原文。' })
        return
      }
      if(!this.data.correctionPresent) {
        job.brief = true
        brief = initialBrief(brief)
        this.showBrief(brief)
      }
      this.setData({ speechText: brief.speech_text || '' })
      if (!brief.speech_token) {
        this.setData({ playState: 'error', readingOpen:true, playMessage: '语音暂不可用，您可以阅读下方简版。' })
        return
      }
      await this.playClip(base,brief.speech_token,job)
    } catch (error) {
      if (this.playJob === job) this.setData({ playState: 'error', readingOpen:true, playMessage: error.message })
    }
  },

  async playClip(base, token, job) {
    if (!token) { this.setData({playState:'error',readingOpen:true,playMessage:'暂时无法朗读，请查看本条通知。'}); return }
    this.player = speechPlayer(base, token, (playState, message) => {
      if (this.playJob === job) this.setData({playState, playMessage:message || '', ...(playState === 'error' ? {readingOpen:true} : {})})
    }, () => this.finishListening(job), () => {
      if (this.playJob !== job || job.account !== account()) return
      this.interrupted = { noticeId:job.item.notice_id, building:job.building }
      const records = job.currentBrief ? [] : [start(job.item, token, job.account)]
      if (job.brief || job.currentBrief) records.push(startBrief(job.item.notice_id, job.building, token, job.account))
      job.started = Promise.all(records).then(() => null, failure => failure)
    }, { prefetch:true })
    await this.player.play()
  },

  async finishListening(job) {
    if (this.playJob !== job) return
    try {
      if (!job.started) return
      const startFailure = await job.started
      if (startFailure) {
        if (startFailure.status !== 409 || this.playJob !== job || job.account !== account() || !await this.checkFollowup(job)) {
          throw startFailure
        }
        return
      }
      try {
        await complete(job.item, undefined, job.account)
      } catch (failure) {
        if (failure.status !== 409 || this.playJob !== job || job.account !== account()) throw failure
        if (!await this.checkFollowup(job)) throw failure
        return
      }
      if (this.playJob !== job || job.account !== account()) return
      this.setData({finished:true})
      await this.checkFollowup(job)
    } catch (failure) {
      if (this.playJob === job) this.setData({playState:'error',playMessage:failure.message || '未能保存收听记录。'})
    }
  },

  async checkFollowup(job) {
    const queue = await getQueue(job.building, cancel => { job.cancel=cancel })
    if (this.playJob !== job || job.account !== account()) return
    this.setData({hasNext:queue.some(item => item.item_id !== job.item.item_id && !this.skipped?.has(item.item_id))})
    const followup = queue.find(item => item.notice_id === job.item.notice_id &&
      item.item_id !== job.item.item_id && isFollowup(item))
    if (!followup) {
      this.interrupted = null
      return
    }
    const featured = followup.version === this.data.featured?.version ? this.data.featured :
      await request('/api/notices/' + followup.notice_id, {}, cancel => { job.cancel=cancel })
    if (this.playJob !== job || featured.version !== followup.version) return
    this.setData({featured,currentItem:followup,finished:false,hasNext:queue.some(item => item.item_id !== followup.item_id && !this.skipped?.has(item.item_id))})
    await this.listen(followup)
    return true
  },

  async nextNotice() {
    if (this.advancing) return
    this.advancing = true
    try {
      if (!this.data.finished && this.data.currentItem) {
        if (!this.skipped) this.skipped = new Set()
        this.skipped.add(this.data.currentItem.item_id)
      }
      this.setData({finished:false})
      this.interrupted = null
      await this.load()
    } finally { this.advancing = false }
  },

  stopListening() {
    const job = this.playJob
    this.playJob = null
    job?.cancel?.()
    this.player?.stop()
    this.player = null
    this.setData({ playState: 'idle', playMessage: '' })
  },
})


