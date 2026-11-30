import assert from 'node:assert/strict'
import {join} from 'node:path'
import {existsSync,readFileSync} from 'node:fs'
import {setTimeout as delay} from 'node:timers/promises'
import {chromium} from '@playwright/test'
import {call} from './change-journey-instance.mjs'
import {saveReport,saveAuditReport} from './playback-proof-report.mjs'
import {listenOnMini} from './playback-proof-browser.mjs'

const staffPath='/api/staff/notices/6/senior-brief'
const publicPath='/api/notices/6/senior-brief'
const halfPastTen=/10[:：]30|(?:10|十)(?:点半|点(?:30|三十)分|时(?:30|三十)分)/
const wrong='上次说最晚上午11点到场登记，说错了。'

async function edit(base,token,path,data) {
  const r=await fetch(base+path,{method:'PUT',headers:{Authorization:'Bearer '+token,'Content-Type':'application/json'},body:JSON.stringify(data)})
  const result=await r.json()
  assert.ok(r.ok,'PUT '+path+' '+result.message)
  return result.data
}
async function login({base,passwords},name) {
  return (await call(base,'/api/auth/login',{username:name,password:passwords[name]})).access_token
}

async function openReview(base,staff) {
  const original=await call(base,staffPath,undefined,staff)
  assert.equal(original.status,'approved')
  await call(base,staffPath+'/retry',{version:2,regenerate:true,attempt:original.attempt},staff,202)
  const end=Date.now()+185000
  while(Date.now()<end) {
    await delay(700)
    const draft=await call(base,staffPath,undefined,staff)
    if(draft.status!=='pending') return {original,draft}
  }
  throw Error('等待适老简版审核超时')
}

async function fixHistorical(base,staff,whoHeard,options) {
  const {original,draft}=await openReview(base,staff)
  assert.ok(draft.source_sentences?.length,'编辑须使用服务端提供的原句')
  const evidenceFile=join(options.root,'docs/联调材料/适老简版云端审核/联调结果.json')
  const audit=existsSync(evidenceFile) ? JSON.parse(readFileSync(evidenceFile,'utf8')) : null
  const verified=audit?.title===options.fixture.title ? audit.points.filter(p=>p.review_status==='verified') : []
  const points=draft.source_sentences.filter(x=>x.required).map(x=>({
    paragraph:x.paragraph,quote:x.quote,text:verified.find(p=>p.paragraph===x.paragraph && p.quote===x.quote)?.text || x.quote
  }))
  const saved=await edit(base,staff,staffPath,{version:2,attempt:draft.attempt,confirm_wording:true,points})
  const approved=await call(base,staffPath+'/approve',{version:2,verified:true,attempt:saved.attempt},staff)
  const beforeAlert = await call(base,'/api/me/listening/queue',undefined,whoHeard)
  assert.ok(beforeAlert.every(item=>item.speech_mode!=='brief_recall'),'只替换核准简版不会产生纠错提醒')
  const deadline=approved.points.find(point=>point.citations.some(c=>c.paragraph===3) && /最晚/.test(point.quote || point.text))
  assert.ok(deadline,'纠错指令须取自工作人员核准的新简版')
  await call(base,staffPath+'/correction',{version:2,prior_attempt:original.attempt,attempt:approved.attempt,source_paragraph:3,what_was_wrong:wrong,current_instruction:deadline.text},staff)
}

export async function publishNewEntrance(base,staff) {
  const draft=await call(base,'/api/staff/notices',{parent_notice_id:6,parent_version:2,category:'健康服务',audience:'长者',topic:'健康体检',
    title:'3号楼长者体检入口调整',body:'3号楼参加本次体检，请从社区服务中心一楼北门进入，在大厅登记。',
    rules:[{building:'3号楼',field:'place',value:'请从社区服务中心一楼北门进入，在大厅登记。',paragraph:1,effective_from:new Date(Date.now()+8*3600000).toISOString().slice(0,10)}]},staff,201)
  const path='/api/staff/notices/'+draft.id
  const form={expected_revision:draft.revision}
  const preview=await call(base,path+'/impact-preview',form,staff)
  return call(base,path+'/publish',{...form,impact_preview_token:preview.token},staff)
}

export async function runPlaybackProof(options) {
  const {base}=options
  const tokens={}
  for(const name of ['staff','first','mistake','old','inflight']) {
    tokens[name]=await login(options,name)
    if(name!=='staff') await edit(base,tokens[name],'/api/me/resident',{name:'体检演示居民',senior:true,building:'3'})
  }
  const browser=await chromium.launch({channel:'msedge'})
  const run=(token,name,verify,next)=>listenOnMini({...options,browser},token,name,verify,next)
  try {
    await run(tokens.mistake,null,text=>assert.match(text,/最晚上午11点/))
    await fixHistorical(base,tokens.staff,tokens.mistake,options)
    assert.ok((await call(base,'/api/me/listening/queue',undefined,tokens.first)).every(item=>item.speech_mode!=='brief_recall'),'新人不收旧版纠错')
    const recall=await run(tokens.mistake,'3-播错后的纠正',text=>{
      assert.match(text,/11点/)
      assert.match(text,halfPastTen)
    })
    assert.ok(recall.sources.some(source=>source.includes('第 3 段')),'到场时间纠错应直接定位正式通知第3段')
    assert.ok((await call(base,'/api/me/listening/queue',undefined,tokens.mistake)).every(item=>item.speech_mode!=='brief_recall'),'收到并听完的纠错只提醒一次')
    await run(tokens.old,null,text=>assert.match(text,halfPastTen))
    const inFlight=await run(tokens.inflight,null,text=>assert.match(text,halfPastTen),()=>publishNewEntrance(base,tokens.staff))
    const first=await run(tokens.first,'1-第一次听',text=>{
      for(const fact of [/65|六十五/,halfPastTen,/北门/,/身份证/,/登记表/]) assert.match(text,fact)
      assert.doesNotMatch(text,/东门/)
    })
    const changes=await run(tokens.old,'2-听过旧版',text=>{
      assert.match(text,/北门/)
      assert.doesNotMatch(text,/东门|身份证|补领/)
    })
    const result={notice:6,title:options.fixture.title,database:'MySQL',render:'微信 WXML 编译页面 / Edge',audio:'Windows 本地普通话试听',first,changes,recall,inFlight}
    saveReport(options.evidence,result)
    return result
  } finally {await browser.close()}
}

export async function runLiveBriefAudit(options) {
  const {base}=options
  const staff=await login(options,'journey-staff')
  const {draft}=await openReview(base,staff)
  assert.equal(draft.status,'pending_review','云端审核须得到实际可审阅的草案')
  const points=draft.points
  assert.ok(points.length && points.every(p=>p.citations?.length && p.review_status),'须返回逐项审核结果及出处')
  assert.ok(points.some(p=>p.review_status==='verified'),'本次没有通过的改写：'+JSON.stringify(points.map(p=>({paragraph:p.citations[0].paragraph,checks:p.checks,proposed:p.proposed_text}))))
  const result={notice:6,title:options.fixture.title,status:draft.status,points:points.map(({text,quote,checks,review_status,citations})=>({text,quote,checks,review_status,paragraph:citations[0].paragraph}))}
  const browser=await chromium.launch({channel:'msedge'})
  try {
    const page=await browser.newPage({viewport:{width:1280,height:920}})
    await page.addInitScript(token=>localStorage.setItem('access_token',token),staff)
    await page.goto(base+'/staff')
    await page.locator('.staff-sidebar button').filter({hasText:'青禾里社区长者免费体检通知'}).first().click()
    const panel=page.locator('#senior-brief-review')
    await panel.locator('.brief-checks').first().waitFor()
    await panel.screenshot({path:join(options.evidence,'工作人员核对简版.png')})
  } finally {await browser.close()}
  saveAuditReport(options.evidence,result)
  return result
}
