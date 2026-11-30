import assert from 'node:assert/strict'
import {execFileSync} from 'node:child_process'
import {copyFileSync, readFileSync, writeFileSync} from 'node:fs'
import {join} from 'node:path'
import {chromium, expect} from '@playwright/test'
import {openMiniHome} from './check-mini-change.mjs'
import {offlineSpeech} from './playback-proof-browser.mjs'
import {call} from './change-journey-instance.mjs'
import {publishNewEntrance} from './playback-proof.mjs'

const replacement = '登记表丢了怎么办'
const registration = '我报名成功了吗'
const noticePath = '/api/notices/6'
const helpPath = '/api/me/help'
const routes = {home:'pages/home/index',detail:'pages/detail/index',help:'pages/help/help'}

function prepareInput(question, name, {workspace,evidence}) {
  const text = join(workspace,name+'.txt')
  const wave = join(evidence,name+'.wav')
  const result = join(workspace,name+'.json')
  writeFileSync(text, question)
  execFileSync('powershell.exe',['-NoProfile','-ExecutionPolicy','Bypass','-File',
    join(import.meta.dirname,'proof-transcribe.ps1'),'-TextFile',text,'-WaveFile',wave,'-ResultFile',result],{windowsHide:true})
  return {...JSON.parse(readFileSync(result,'utf8').replace(/^\uFEFF/,'')),
    question, audio:name+'.wav', bytes:readFileSync(wave)}
}

function observe(page, path, method='POST') {
  return page.waitForResponse(response => new URL(response.url()).pathname === path &&
    response.request().method() === method,{timeout:65000})
}

async function readResponse(response) {
  const envelope = await response.json()
  assert.ok(response.ok() && envelope.success, response.url()+' '+JSON.stringify(envelope))
  return envelope.data
}

async function configure(page, options, token, inputs) {
  await page.addInitScript(({token, pages, audio}) => {
    window.localSpeechHost = true
    window.localMiniPages = pages
    window.localRecorderAudio = audio
    const app = new Proxy({familyAccessToken:token},{
      get(target,key) { return key === 'pendingResidentHelp' ? JSON.parse(sessionStorage.getItem(key)) : target[key] },
      set(target,key,value) {
        if(key === 'pendingResidentHelp') sessionStorage.setItem(key,JSON.stringify(value))
        else target[key]=value
        return true
      },
      deleteProperty(target,key) { sessionStorage.removeItem(key); return Reflect.deleteProperty(target,key) },
    })
    window.getApp = () => app
    window.playedAudio = []
    const start = AudioBufferSourceNode.prototype.start
    AudioBufferSourceNode.prototype.start = function(...args) {
      const event = {duration:this.buffer.duration, ended:false}
      window.playedAudio.push(event)
      this.addEventListener('ended',()=>event.ended=true,{once:true})
      return start.apply(this,args)
    }
  },{token,pages:Object.fromEntries(Object.entries(routes).map(([name,path])=>['/'+path,name])),
    audio:inputs.map(input=>input.bytes.toString('base64'))})

  const offered = new Map()
  const clips = []
  const paths = []
  let copies = 0
  page.on('response', response => {
    if (response.url().includes('/api/')) paths.push({path:new URL(response.url()).pathname,
      status:response.status(),method:response.request().method()})
  })
  await page.route(/\/api\/(?:listening\/speech|notices\/6\/(?:senior-brief|questions|guide))(?:\?|$)/,async route => {
    const response = await route.fetch()
    const {data} = await response.json()
    if (data?.speech_token) {
      const text = data.speech_text || (data.status === 'unanswered' ? data.message : data.answer)
      if (text) offered.set(data.speech_token,{text,path:new URL(response.url()).pathname})
    }
    if (data?.intro_token && data.intro_text) offered.set(data.intro_token,{text:data.intro_text,path:'intro'})
    await route.fulfill({response})
  })
  await page.route('**/api/notices/6/voice/transcribe',async route => {
    const input = inputs[copies++]
    const upload = route.request().postDataBuffer()
    assert.ok(input && upload?.includes(input.bytes),'上传必须包含本机生成的预录 WAV')
    await route.fulfill({json:{success:true,data:{text:input.transcript}}})
  })
  await page.route('**/api/notices/6/voice/synthesize',async route => {
    const {speech_token:token,part} = route.request().postDataJSON()
    const clip = offered.get(token)
    const response = await route.fetch()
    const failure = await response.json()
    if (!clip || part !== 0 || response.status()!==503 || !/语音服务尚未配置/.test(failure.message || '')) {
      return route.fulfill({response})
    }
    const file = offlineSpeech(clip.text,options.workspace)
    clips.push({...clip,file,validatedBySpring:response.status()})
    await route.fulfill({json:{success:true,data:{audio_base64:readFileSync(file).toString('base64'),next_part:null}}})
  })
  return {clips,paths}
}

async function proofPage(browser,base,token,url,run) {
  const page = await browser.newPage({viewport:{width:1160,height:900}})
  await page.route('**/*',route=>route.request().url().startsWith(base+'/')?route.continue():route.abort())
  await page.addInitScript(value=>localStorage.setItem('access_token',value),token)
  try {
    await page.goto(base+url)
    return await run(page)
  } finally {await page.close()}
}

async function verifyHelp(page, browser, options, users, click, screenshot) {
  const {base,evidence} = options
  const own = () => call(base,helpPath,undefined,users.senior)
  const family = () => call(base,helpPath,undefined,users.family)
  const staff = () => call(base,'/api/staff/help',undefined,users.staff)
  const stranger = () => call(base,helpPath,undefined,users.stranger)
  const result = []
  assert.equal((await own()).length,0,'尚未确认发送时没有消息')
  await click(page.getByRole('button',{name:'请家人或社区帮忙',exact:true}).last(),'打开求助选择')
  await expect(page).toHaveURL(/__journey\/help\?noticeId=6/)
  for (const [recipient,name] of [['family',/发给(?:常用联系人|主要家属)/],['staff','发给社区工作人员']]) {
    await click(page.getByRole('button',{name}), recipient+' 选择接收人')
    const include = page.locator('label').filter({hasText:'附上我的问题'}).getByRole('checkbox')
    await click(include,recipient+' 附上问题')
    await expect(page.locator('textarea')).toHaveValue(registration)
    assert.equal((await own()).length,result.length,'选择、附言和预览不会写入收件箱')
    await screenshot('居民-'+recipient+'-确认前')
    const response = observe(page,helpPath+'/6')
    const confirmationAt = new Date().toISOString()
    await click(page.getByRole('button',{name:'确认发送',exact:true}), recipient+' 确认发送')
    const sent = await readResponse(await response)
    await expect(page.locator('.success')).toBeVisible()
    await screenshot('居民-'+recipient+'-站内回执')
    const outgoing = (await own()).find(row=>row.id === sent.id)
    assert.equal(outgoing?.question,registration)
    assert.equal(outgoing?.recipient,recipient)
    const contactVisible = (await family()).some(row=>row.id===sent.id)
    const staffVisible = (await staff()).some(row=>row.id===sent.id)
    const unrelatedVisible = (await stranger()).some(row=>row.id===sent.id)
    assert.deepEqual([contactVisible,staffVisible,unrelatedVisible],[recipient==='family',recipient==='staff',false])
    const rec = {recipient,id:sent.id,confirmationAt,createdAt:outgoing.created_at,contactVisible,staffVisible,unrelatedVisible}
    if (recipient==='family') {
      await proofPage(browser,base,users.family,'/me/help',async inbox => {
        const message=inbox.getByRole('article').filter({hasText:registration})
        await expect(message).toContainText('家人请求你帮忙看看 · 未读')
        await message.screenshot({path:join(evidence,'常用联系人-站内未读.png')})
        await click(message.getByRole('button',{name:'标为已读'}),'常用联系人标为已读')
        await expect(message).not.toContainText('未读')
        await click(message.getByRole('link',{name:'查看相关公告'}),'常用联系人打开相关公告')
        await expect(inbox).toHaveURL(/\/notices\/6$/)
      })
      rec.readAt = (await own()).find(row=>row.id===sent.id).read_at
      assert.ok(rec.readAt)
    } else {
      await proofPage(browser,base,users.staff,'/staff/questions',async inbox => {
        const record=inbox.locator('.help-panel details').filter({hasText:options.fixture.title})
        await click(record.locator('summary'),'工作人员查看站内求助')
        await expect(record).toContainText(registration)
        await expect(record).toContainText(/待受理/)
        await record.screenshot({path:join(evidence,'社区工作人员-站内待受理.png')})
        const link=record.getByRole('link',{name:'查看相关公告'})
        const popup=inbox.waitForEvent('popup')
        await click(link,'工作人员打开相关公告')
        await expect(await popup).toHaveURL(/\/notices\/6$/)
      })
    }
    result.push(rec)
  }
  return result
}

export async function runAskProof(options, users) {
  const {base,evidence,workspace,fixture,modelReceipts} = options
  const inputs = [prepareInput(replacement,'录音-登记表',options),prepareInput(registration,'录音-报名',options)]
  const browser = await chromium.launch({channel:'msedge'})
  const clicks = []
  let page
  const click = async (locator, label) => {
    clicks.push({action:label,at:new Date().toISOString()})
    await locator.click({timeout:12000})
  }
  const shot = name => page.screenshot({path:join(evidence,name+'.png')})
  const button = name => page.getByRole('button',{name,exact:true})
  try {
    page = await openMiniHome({...options,browser,pages:routes})
    page.on('pageerror',error=>console.error('编译页',error.message))
    const {clips,paths} = await configure(page,options,users.senior,inputs)
    await publishNewEntrance(base,users.staff)
    await page.goto(base+'/__journey/home')
    await expect(page.locator('.featured-listen')).toContainText(fixture.title)
    await click(button('听通知'),'听通知')
    await expect(button('我有疑问')).toBeVisible({timeout:85000})
    assert.ok((await page.evaluate(()=>window.playedAudio)).some(audio=>audio.duration>0 && audio.ended))
    const noticeAudio=clips.filter(clip=>clip.path!=='intro').at(-1)
    assert.match(noticeAudio.text,/登记表/)
    assert.match(noticeAudio.text,/北门/)
    assert.doesNotMatch(noticeAudio.text,/东门/)
    copyFileSync(noticeAudio.file,join(evidence,'播放-体检通知.mp3'))
    await shot('01-通知已听完')
    await click(button('我有疑问'),'我有疑问')
    await click(page.getByRole('link',{name:'问这件事',exact:true}),'问这件事')
    await expect(page.locator('#question-text')).toBeVisible()
    const answers = []
    for (const [index,input] of inputs.entries()) {
      const transcript=observe(page,noticePath+'/voice/transcribe')
      await click(button('语音输入'),'语音输入')
      if (index===0) await click(button('同意并录音'),'同意并录音')
      await click(button('结束并识别'),'结束并识别')
      assert.equal((await readResponse(await transcript)).text,input.transcript)
      const field=page.locator('#question-text')
      await expect(field).toHaveValue(input.transcript)
      await shot('转写-'+(index+1))
      assert.equal(paths.filter(entry=>entry.path===noticePath+'/questions').length,index,'必须核对后提交')
      if (input.transcript!==input.question) {
        await field.fill(input.question,{timeout:12000})
        await expect(field).toHaveValue(input.question)
        clicks.push({action:'居民修正为“'+input.question+'”',at:new Date().toISOString()})
      }
      const previousPlayback = await page.evaluate(()=>window.playedAudio.length)
      const receiptsBefore=modelReceipts().length
      const ready=observe(page,noticePath+'/questions')
      const played=observe(page,noticePath+'/voice/synthesize')
      played.catch(()=>{})
      await click(button('确认提问并听答复'),'确认“'+input.question+'”并查询答复')
      const response=await ready
      const answer=await readResponse(response)
      assert.match(response.request().postDataJSON().question,new RegExp(input.question))
      const provider=modelReceipts().slice(receiptsBefore)
      answers.push({question:input.question,status:answer.status,answer:answer.answer,message:answer.message,citations:answer.citations,provider})
      if(index===0) {
        assert.equal(answer.status,'answered',JSON.stringify({status:answer.status,message:answer.message,provider}))
        assert.equal(provider.length,1,'补领答复须来自一次真实模型调用')
        assert.equal(provider[0].status,'received')
        assert.match(answer.answer,/现场登记台.*免费补领/)
        const source=answer.citations.find(ref=>ref.notice_id===6 && ref.version===2 && ref.paragraph===5)
        const paragraphText=fixture.body.split('\n\n')[4]
        assert.ok(source?.text && paragraphText.includes(source.text),'引用原话须属于第5段')
        assert.match(source.text,/现场登记台.*免费补领/)
        assert.deepEqual([...new Set(answer.citations.map(ref=>[ref.notice_id,ref.version,ref.paragraph].join('/')))],['6/2/5'])
        await expect(page.locator('#notice-answer')).toContainText(answer.answer)
        clicks.push({action:'提交后自动播放答复',at:new Date().toISOString()})
        await readResponse(await played)
        await page.waitForFunction(count=>window.playedAudio.slice(count).some(audio=>audio.duration>0 && audio.ended),previousPlayback,{timeout:30000})
        const answerAudio=clips.find(clip=>clip.text===answer.answer)
        assert.ok(answerAudio)
        copyFileSync(answerAudio.file,join(evidence,'播放-补领答复.mp3'))
        await page.locator('#notice-answer').scrollIntoViewIfNeeded()
        await shot('02-补领答复')
        await click(page.locator('#notice-answer').getByRole('button',{name:/第 5 段 · 第 2 版/}),'查看第 2 版第 5 段')
        await expect(page.locator('#paragraph-5')).toBeInViewport()
        await expect(page.locator('#paragraph-5')).toHaveClass(/change-highlight/)
        await expect(page.locator('#paragraph-5')).toContainText(source.text)
        await shot('03-定位原文第5段')
        await click(button('回到答复'),'回到答复')
        await expect(page.locator('#notice-answer')).toBeInViewport()
        await click(button('继续追问'),'继续追问')
        await expect(field).toHaveValue('')
        await expect(field).toBeFocused()
      } else {
        assert.equal(answer.status,'unanswered')
        assert.equal(provider.length,0,'个人报名状态不应交给模型推断')
        assert.deepEqual(answer.citations,[])
        await expect(page.locator('#notice-answer')).toContainText(answer.message)
        assert.ok(answer.speech_token,'保守答复也需可听')
        await readResponse(await played)
        await page.waitForFunction(count=>window.playedAudio.slice(count).some(audio=>audio.duration>0 && audio.ended),previousPlayback,{timeout:30000})
        const answerAudio=clips.find(clip=>clip.text===answer.message)
        assert.ok(answerAudio)
        copyFileSync(answerAudio.file,join(evidence,'播放-无法判断报名.mp3'))
        assert.match(String(answer.message || answer.answer),/无法|不能|未能|没有/)
        await page.locator('#notice-answer').scrollIntoViewIfNeeded()
        await shot('04-无法判断报名')
      }
    }
    const delivery=await verifyHelp(page,browser,options,users,click,shot)
    const result={notice:'6/v2',title:fixture.title,database:'MySQL',render:'微信 WXML 编译页面和网页登录 / Edge',
      input:'本机普通话合成预录 WAV、浏览器模拟录音控件、本机 Windows 听写转写后由居民操作核对',
      playback:'Spring 验证播放凭据后返回未配置，演练用同一段答复生成普通话 MP3 并实际解码播放',
      deliveryScope:'隔离账号的应用站内记录，未用微信推送、短信和回电',model:'允许真实 DeepSeek 问答，腾讯识别与合成为零次',
      inputs:inputs.map(({bytes,...input})=>input),answers,delivery,clicks,paths}
    saveReport(evidence,result)
    return result
  } catch(error) {
    if(page && !page.isClosed()) await shot('本次未通过-最后页面').catch(()=>{})
    console.error('演练已完成的操作',clicks.map(row=>row.action))
    throw error
  } finally {await browser.close()}
}

function saveReport(evidence, result) {
  const esc=value=>String(value ?? '').replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;')
  const audio=file=>'<audio controls src="'+encodeURI(file)+'"></audio>'
  const img=file=>'<a href="'+encodeURI(file+'.png')+'"><img alt="'+file+'" src="'+encodeURI(file+'.png')+'"></a>'
  const when=value=>esc(value)
  const give=(recipient)=>result.delivery.find(entry=>entry.recipient===recipient)
  const contact=give('family')
  const staff=give('staff')
  const html='<!DOCTYPE html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">'+
    '<title>体检通知追问实演</title><style>body{margin:0;background:#f4f6f3;color:#17352a;font:17px/1.65 system-ui,sans-serif}main{max-width:1020px;margin:auto;padding:32px}section{background:white;border:1px solid #d9e5dc;border-radius:14px;padding:24px;margin:18px 0}figure{margin:16px 0;display:grid;grid-template-columns:repeat(auto-fit,minmax(210px,1fr));gap:16px;align-items:start}figure>a:only-child{max-width:390px}img{width:100%;border:1px solid #d9e5dc;border-radius:8px}audio{width:min(100%,540px)}code{background:#edf1ee;padding:4px}a{color:#11583a}</style>'+
    '<main><h1>体检通知追问实演</h1><p>'+esc(result.title)+' · '+result.notice+' · 隔离芋道 MySQL</p>'+
    '<p>'+esc(result.input)+'。'+esc(result.playback)+'。'+esc(result.deliveryScope)+'。</p>'+
    '<section><h2>听完这一份体检通知</h2><p>3 号楼的现行语音播报指向北门。</p>'+audio('播放-体检通知.mp3')+'<figure>'+img('01-通知已听完')+'</figure></section>'+
    '<section><h2>登记表丢了怎么办</h2><p>本机转写 '+esc(result.inputs[0].transcript)+'</p>'+audio(result.inputs[0].audio)+
    '<p>DeepSeek '+esc(result.answers[0].provider[0].model)+' 已返回，耗时 '+result.answers[0].provider[0].elapsedMs+' 毫秒。</p><p>'+esc(result.answers[0].answer)+'（第 2 版第 5 段）</p>'+audio('播放-补领答复.mp3')+
    '<figure>'+img('转写-1')+img('02-补领答复')+img('03-定位原文第5段')+'</figure></section>'+
    '<section><h2>我报名成功了吗</h2><p>本机转写 '+esc(result.inputs[1].transcript)+'。提交原问 '+esc(result.inputs[1].question)+'。</p>'+audio(result.inputs[1].audio)+
    '<p>'+esc(result.answers[1].message || result.answers[1].answer)+'</p>'+audio('播放-无法判断报名.mp3')+'<figure>'+img('转写-2')+img('04-无法判断报名')+'</figure></section>'+
    '<section><h2>居民分别选了站内接收方</h2><p>常用联系人收到 '+when(contact.createdAt)+'，并于 '+when(contact.readAt)+' 标记已读。社区队列没有这条消息。</p>'+
    '<figure>'+img('居民-family-确认前')+img('居民-family-站内回执')+img('常用联系人-站内未读')+'</figure>'+
    '<p>社区站内队列收到 '+when(staff.createdAt)+'，工作人员打开并看到待受理记录。常用联系人没有这条消息。无关账号看不到两条记录。</p>'+
    '<figure>'+img('居民-staff-确认前')+img('居民-staff-站内回执')+img('社区工作人员-站内待受理')+'</figure></section>'+
    '<section><h2>实际操作顺序</h2><ol>'+result.clicks.map(item=>'<li>'+esc(item.action)+' <small>'+when(item.at)+'</small></li>').join('')+
    '</ol><a href="'+encodeURI('联调结果.json')+'">查看机器可读记录</a></section></main></html>'
  writeFileSync(join(evidence,'体检通知追问实演.html'),html)
}
