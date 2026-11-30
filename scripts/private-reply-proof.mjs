import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { copyFileSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { chromium, expect } from '@playwright/test'
import { openMiniHome } from './check-mini-change.mjs'
import { call } from './change-journey-instance.mjs'
import { offlineSpeech } from './playback-proof-browser.mjs'
import { publishNewEntrance } from './playback-proof.mjs'

const question = '我报名成功了吗？'
const help = '/api/me/help'
const staffHelp = '/api/staff/help'
const pages = {
  home: 'pages/home/index', detail: 'pages/detail/index', help: 'pages/help/help', inbox: 'pages/inbox/inbox',
}
const button = (page, name) => page.getByRole('button', { name, exact: true })

function observe(page, path, method = 'POST') {
  return page.waitForResponse(r => new URL(r.url()).pathname === path && r.request().method() === method, {timeout: 25000})
}

async function result(pending) {
  const response = await pending
  const payload = await response.json()
  assert.ok(response.ok() && payload.success, response.url() + ': ' + JSON.stringify(payload))
  return payload.data
}

async function shot(page, evidence, name) {
  await page.screenshot({path: join(evidence, name + '.png'), fullPage:true})
}

async function textContrast(locator) {
  const colors = await locator.evaluate(node => {
    const style = getComputedStyle(node)
    return [style.color, style.backgroundColor]
  })
  const luminance = color => {
    const channels = color.match(/\d+/g)?.map(Number)
    assert.equal(channels?.length,3,'需要实色按钮背景与文字：'+color)
    const [r,g,b] = channels.map(value => {
      const channel = value / 255
      return channel <= 0.04045 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4
    })
    return 0.2126 * r + 0.7152 * g + 0.0722 * b
  }
  const [lighter,darker] = colors.map(luminance).sort((a,b) => b - a)
  const ratio = (lighter+0.05)/(darker+0.05)
  assert.ok(ratio >= 4.5,'「听社区回复」实测对比度不足：'+ratio.toFixed(2))
  return Number(ratio.toFixed(2))
}

async function prepareMini(browser, options, token) {
  const page = await openMiniHome({...options, browser, pages})
  await page.addInitScript(({ token, pages }) => {
    window.localSpeechHost = true
    window.localMiniPages = pages
    const app = {
      familyAccessToken:token,
      get pendingResidentHelp() { return JSON.parse(sessionStorage.getItem('pendingResidentHelp')) },
      set pendingResidentHelp(value) { sessionStorage.setItem('pendingResidentHelp', JSON.stringify(value)) },
    }
    window.getApp = () => new Proxy(app, {
      deleteProperty(target,key) {
        if (key === 'pendingResidentHelp') sessionStorage.removeItem(key)
        else Reflect.deleteProperty(target, key)
        return true
      },
    })
    window.playedAudio = []
    const start = AudioBufferSourceNode.prototype.start
    AudioBufferSourceNode.prototype.start = function(...args) {
      const clip = { duration:this.buffer.duration, ended:false }
      window.playedAudio.push(clip)
      this.addEventListener('ended', () => { clip.ended = true }, {once:true})
      return start.apply(this,args)
    }
  }, {token, pages:Object.fromEntries(Object.entries(pages).map(([name,path]) => ['/'+path,name]))})
  return page
}

async function openVue(browser, base, token, path) {
  const page = await browser.newPage({viewport:{width:1160,height:930}})
  await page.route('**/*', route => route.request().url().startsWith(base+'/') ? route.continue() : route.abort())
  await page.addInitScript(value => localStorage.setItem('access_token', value), token)
  await page.goto(base+path)
  return page
}

async function sendQuestion(page, options, senior) {
  const { base, evidence } = options
  await page.goto(base+'/__journey/detail?id=6&ask=1')
  await expect(page.locator('#question-text')).toBeVisible()
  await page.locator('#question-text').fill(question)
  const asked = observe(page, '/api/notices/6/questions')
  await button(page,'查询答复').click()
  const conservative = await result(asked)
  assert.equal(conservative.status,'unanswered')
  assert.deepEqual(conservative.citations,[])
  await page.getByRole('button',{name:'请家人或社区帮忙',exact:true}).last().click()
  await expect(page).toHaveURL(/__journey\/help\?noticeId=6/)
  await button(page,'请社区核实体检报名').click()
  await expect(page.locator('#host')).toContainText(question)
  assert.deepEqual(await call(base,help,undefined,senior),[])
  await shot(page,evidence,'01-老人确认私发')
  const sent = observe(page,help+'/6')
  await button(page,'确认发送').click()
  const { id } = await result(sent)
  await expect(page.locator('.success')).toContainText('已发送给社区工作人员')
  const [message] = await call(base,help,undefined,senior)
  assert.deepEqual([message.id,message.question,message.recipient,message.purpose],[id,question,'staff','exam_registration'])
  return { id, conservative:conservative.message || conservative.answer }
}

async function verifyAndReply(page, options, id) {
  const { evidence, fixture } = options
  const record = page.locator('.help-panel details').filter({hasText:fixture.title})
  await record.locator('summary').click()
  await expect(record).not.toContainText(question)
  const claim = observe(page,staffHelp+'/'+id+'/claim')
  await button(record,'受理').click()
  await result(claim)
  await expect(record).toContainText(question)
  const verified = observe(page,staffHelp+'/'+id+'/verify-registration')
  await button(record,'核实体检报名').click()
  const verification = await result(verified)
  assert.equal(verification.status,'registered')
  assert.ok(verification.verification_id,'核实必须返回本次核实编号')
  await expect(record).toContainText(verification.reply_preview)
  await expect(record.getByText('维护这条公告的公开常见问题',{exact:true})).toHaveCount(0)
  await shot(page,evidence,'02-工作人员查到本人报名')
  const sent = observe(page,staffHelp+'/'+id+'/reply-registration')
  await button(record,'发送私信').click()
  assert.equal((await sent).request().postDataJSON().verification_id,verification.verification_id)
  await result(sent)
  await expect(record).toContainText('已发站内答复')
  const completed = observe(page,staffHelp+'/'+id+'/complete')
  await button(record,'办结').click()
  await result(completed)
  await expect(record.locator('summary').first()).toContainText('已办结')
  await shot(page,evidence,'08-工作人员办结确认')
  return {...verification, workflowState:'completed'}
}

async function hearReply(page, options, token, id, preview) {
  const { base, workspace, evidence } = options
  const speech = help+'/'+id+'/speech'
  const voice = []
  page.on('request', request => {
    if (/\/voice\/|\/speech(?:\?|$)/.test(request.url())) voice.push(new URL(request.url()).pathname)
  })
  const privateInbox = await call(base,help,undefined,token)
  const ownReply = privateInbox.find(row => row.id === id)
  assert.equal(ownReply.state,'completed')
  const replyText = ownReply.reply
  assert.equal(replyText,preview,'播报词必须来自这位居民实际收到的私信')
  assert.ok(!ownReply.heard_at)
  let file, serviceStatus
  await page.route('**'+speech+'?*',async route => {
    const real = await route.fetch()
    serviceStatus = real.status()
    const failure = await real.json()
    if (serviceStatus !== 503 || !/语音服务尚未配置/.test(failure.message || '')) return route.fulfill({response:real})
    const text = '关于公告：' + ownReply.notice_title + '。工作人员回复：' + replyText
    file = offlineSpeech(text, workspace)
    await route.fulfill({json:{success:true,data:{audio_base64:readFileSync(file).toString('base64'),content_type:'audio/mpeg',next_part:null}}})
  })
  await page.goto(base+'/__journey/home')
  const reminder = page.getByRole('link',{name:/社区有回复/})
  await expect(reminder).toBeVisible()
  await expect(page.locator('#host')).not.toContainText(replyText)
  await expect(page.locator('#host')).not.toContainText(/报名成功|已报名/)
  await shot(page,evidence,'03-老人首页仅提示有回复')
  await reminder.click()
  await expect(page).toHaveURL(/\/__journey\/inbox/)
  const listen = button(page,'听社区回复')
  await expect(listen).toBeVisible()
  const listenTextContrast = await textContrast(listen)
  await expect(page.locator('#host')).not.toContainText(replyText)
  await shot(page,evidence,'04-消息里等待本人点听')
  assert.deepEqual(voice,[],'首页与消息页不得自动请求语音')
  assert.deepEqual(await page.evaluate(() => window.playedAudio),[])
  const heard = observe(page,help+'/'+id+'/heard')
  await listen.click()
  await result(heard)
  const clips = await page.evaluate(() => window.playedAudio)
  assert.ok(clips.length === 1 && clips[0].ended && clips[0].duration > 0)
  assert.deepEqual(voice,[speech])
  assert.ok(file && serviceStatus === 503)
  const after = (await call(base,help,undefined,token)).find(row => row.id === id)
  assert.ok(after.heard_at)
  await expect(page.getByText('已听完社区回复',{exact:true})).toBeVisible()
  copyFileSync(file,join(evidence,'播放-本人私信.mp3'))
  await shot(page,evidence,'05-本人点听完毕')
  return {replyText, durationSeconds:clips[0].duration, speechRequestsBeforeClick:0, speechRequestsAfterClick:voice.length,
    authorizedSpeechStatus:serviceStatus, heardAt:after.heard_at, listenTextContrast}
}

async function verifyPrivacy(browser, options, users, id, replyText, publicBefore) {
  const {base,evidence} = options
  for (const name of ['family','other','stranger']) {
    const inbox = await call(base,help,undefined,users[name])
    assert.ok(!inbox.some(row => row.id === id))
    assert.doesNotMatch(JSON.stringify(inbox), /我报名成功了吗|体检报名记录/)
    await call(base,help+'/'+id+'/speech?part=0',{},users[name],404)
    await call(base,help+'/'+id+'/heard',{},users[name],404)
    await call(base,help+'/'+id+'/read',{},users[name],404)
  }
  await call(base,help+'/'+id+'/speech?part=0',{},undefined,401)
  const family = await openVue(browser,base,users.family,'/me/help')
  await expect(family.getByRole('heading',{name:'我的求助与答复'})).toBeVisible()
  await expect(family.getByText('暂时没有求助或答复。',{exact:true})).toBeVisible()
  await expect(family.locator('body')).not.toContainText(question)
  await expect(family.locator('body')).not.toContainText(replyText)
  await shot(family,evidence,'06-绑定家属实际收件页')
  const publicPaths = ['/api/notices/6/help-faq','/api/notices/6/clarifications']
  for (const path of publicPaths) {
    const publicAfter = await call(base,path)
    assert.deepEqual(publicAfter,publicBefore[path])
    const payload = JSON.stringify(publicAfter)
    for (const privateValue of [id,question,replyText]) assert.ok(!payload.includes(privateValue),path+' 泄露私信')
  }
  return {familyAndOtherInboxesEmpty:true, crossAccountSpeechStatus:404, crossAccountReadStatus:404,
    anonymousSpeechStatus:401, publicPaths}
}

async function verifyRegistrationScope(base, users) {
  const outcomes = {}
  for (const [label,notice,token] of [['同一通知的另一位居民',6,users.stranger],['同一居民的另一份通知',8,users.senior]]) {
    const id = randomUUID()
    await call(base,help+'/'+notice,{id,recipient:'staff',question,purpose:'exam_registration'},token)
    const path = staffHelp+'/'+id
    await call(base,path+'/verify-registration',{},users.staff,409)
    await call(base,path+'/claim',{},users.staff)
    await call(base,path+'/reply-registration',{},users.staff,409)
    const checked = await call(base,path+'/verify-registration',{},users.staff)
    assert.equal(checked.status,'no_record')
    assert.match(checked.reply_preview,/进一步核实/)
    outcomes[label] = checked.status
  }
  return outcomes
}

async function verifyBrowserAccountSwitch(browser, options, users, id, replyText) {
  const {base,evidence} = options
  const context = await browser.newContext({viewport:{width:1160,height:930}})
  try {
    const resident = await openVue(context,base,users.senior,'/me/help')
    const switcher = await context.newPage()
    await switcher.goto(base+'/account')
    await resident.evaluate(() => {
      window.privateAudio = []
      window.Audio = new Proxy(window.Audio,{construct(target,args) {
        const audio = new target(...args)
        window.privateAudio.push(audio)
        return audio
      }})
    })
    await resident.route('**'+help+'/'+id+'/speech?*',async route => {
      const response = await route.fetch()
      const failure = await response.json()
      if (response.status() !== 503 || !/语音服务尚未配置/.test(failure.message || '')) return route.fulfill({response})
      const audio = readFileSync(join(evidence,'播放-本人私信.mp3'))
      await route.fulfill({json:{success:true,data:{audio_base64:audio.toString('base64'),content_type:'audio/mpeg',next_part:null}}})
    })
    await resident.getByText('查看文字回复',{exact:true}).click()
    const text = resident.getByText(replyText,{exact:true})
    await expect(text).toBeVisible()
    await button(resident,'听社区回复').click()
    await expect(resident.getByText('正在朗读…',{exact:true})).toBeVisible()
    assert.ok(await resident.evaluate(() => window.privateAudio.some(audio => !audio.paused)))
    await switcher.evaluate(token => localStorage.setItem('access_token',token),users.family)
    await expect(resident.getByText('暂时没有求助或答复。',{exact:true})).toBeVisible()
    await expect(text).toHaveCount(0)
    await expect(resident.getByText('查看文字回复',{exact:true})).toHaveCount(0)
    await expect(button(resident,'听社区回复')).toHaveCount(0)
    assert.ok(await resident.evaluate(() => window.privateAudio.every(audio => audio.paused && !audio.getAttribute('src'))))
    await shot(resident,evidence,'07-同一浏览器换号后清空旧私信')
    return {activeBrowserAudioStopped:true,previousReplyRemoved:true}
  } finally {
    await context.close()
  }
}

export async function runPrivateReplyProof(options, users) {
  const { base, evidence, fixture } = options
  const original = await call(base,'/api/notices/6')
  assert.equal(original.version,2)
  assert.equal(original.body,fixture.body)
  const correction = await publishNewEntrance(base,users.staff)
  const current = await call(base,'/api/notices/6')
  assert.equal(current.version,2)
  const guidance = await call(base,'/api/notices/6/guide?'+new URLSearchParams({building:'3号楼',intent:'overview'}))
  const place = guidance.check_points.find(row => row.field === 'place')
  assert.match(place.current.display_value || place.current.value,/北门/)
  assert.equal(place.current.citation.notice_id,correction.id)
  const publicPaths = ['/api/notices/6/help-faq','/api/notices/6/clarifications']
  const publicBefore = Object.fromEntries(await Promise.all(publicPaths.map(async path => [path,await call(base,path)])))
  const browser = await chromium.launch({channel:'msedge'})
  let page
  try {
    page = await prepareMini(browser,options,users.senior)
    const sent = await sendQuestion(page,options,users.senior)
    const inbox = await openVue(browser,base,users.staff,'/staff/questions')
    const verification = await verifyAndReply(inbox,options,sent.id)
    const playback = await hearReply(page,options,users.senior,sent.id,verification.reply_preview)
    const privacy = await verifyPrivacy(browser,options,users,sent.id,playback.replyText,publicBefore)
    const sharedBrowserSwitch = await verifyBrowserAccountSwitch(browser,options,users,sent.id,playback.replyText)
    const registrationScope = await verifyRegistrationScope(base,users)
    const modelReceipts = options.modelReceipts()
    assert.deepEqual(modelReceipts,[])
    const record = {notice:'6/v2',correctionId:correction.id,database:'隔离 MySQL',question,...sent,verification,playback,privacy,sharedBrowserSwitch,registrationScope,modelCalls:0,tencentCalls:0}
    saveReport(evidence,record)
    return record
  } catch (error) {
    if (page) await shot(page,evidence,'失败现场').catch(() => {})
    throw error
  } finally { await browser.close() }
}

function saveReport(evidence, result) {
  const escape = value => String(value ?? '').replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;')
  const screenshot = name => `<a href="${encodeURI(name+'.png')}"><img alt="${name}" src="${encodeURI(name+'.png')}"></a>`
  const html = `<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>本人报名核实与私下答复</title><style>body{background:#eef3ef;color:#1d362c;font:17px/1.65 system-ui,sans-serif;margin:0}main{max-width:1000px;margin:auto;padding:24px}section{background:#fff;border:1px solid #c8d9ce;border-radius:14px;padding:22px;margin:18px 0}figure{margin:16px 0;display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,240px),1fr));gap:16px;align-items:start}img{width:100%;border-radius:6px;border:1px solid #c8d9ce}audio{width:min(100%,480px)}a{color:#155b3a}</style>
<main><h1>本人报名核实与私下答复</h1><p>青禾里社区长者免费体检通知 ${result.notice}。3 号楼入口更正编号 ${result.correctionId}。演练使用隔离 MySQL、虚构账号和报名记录、真实 Vue 工作台与微信 WXML 编译页。</p>
<section><h2>老人明确选择社区核实这次报名</h2><p>问题「${escape(result.question)}」。公开问答回复「${escape(result.conservative)}」。</p><figure>${screenshot('01-老人确认私发')}</figure></section>
<section><h2>工作人员核实本人报名、私下回复并办结</h2><p>工作人员在实际工作台查到这位老人对同一份通知的报名记录，点击发送私信并办结。用同一通知的另一位居民、同一居民的另一份通知再次核对，两种情形都显示当前没有查到记录，需进一步核实。</p><figure>${screenshot('02-工作人员查到本人报名')}${screenshot('08-工作人员办结确认')}</figure></section>
<section><h2>老人自己点听社区回复</h2><p>首页和消息页只提示有回复，打开页面期间语音请求为 0。「听社区回复」的文字与背景实测对比度为 ${result.playback.listenTextContrast}:1。本人点击后收到一段 ${result.playback.durationSeconds.toFixed(1)} 秒的音频，浏览器实际播放至结束并回传已听时间。</p><figure>${screenshot('03-老人首页仅提示有回复')}${screenshot('04-消息里等待本人点听')}${screenshot('05-本人点听完毕')}</figure><p>${escape(result.playback.replyText)}</p><audio controls src="${encodeURI('播放-本人私信.mp3')}"></audio><p>隔离后端通过本人权限检查后返回语音服务未配置（HTTP 503）。验收环境用从本人收件箱读取的同一段回复做本机普通话合成，并在编译页实际解码播放。DeepSeek 和腾讯调用均为 0。</p></section>
<section><h2>家属收件页与公开页面验证</h2><p>老人听完后复查已绑定家属的实际收件页。家属及无关账号的收件箱未出现这条记录，直接请求私信语音及已读操作均返回 HTTP 404，未登录请求语音返回 HTTP 401。公开 FAQ 与澄清接口未出现本次私信。</p><p>同一浏览器的另一标签页改用家属账号时，原居民消息页清空私信正文，并停止正在进行的朗读。</p><figure>${screenshot('06-绑定家属实际收件页')}${screenshot('07-同一浏览器换号后清空旧私信')}</figure></section>
<a href="${encodeURI('联调结果.json')}">查看机器可读联调记录</a></main></html>`
  writeFileSync(join(evidence,'本人报名核实与私下答复.html'),html)
}
