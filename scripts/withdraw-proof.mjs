import assert from 'node:assert/strict'
import { writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { expect } from '@playwright/test'
import { call } from './change-journey-instance.mjs'

const publicPath = '/api/notices/6/clarifications'
const staffPath = '/api/staff/clarification-requests'
const historyPath = '/api/me/questions'
const sourceButton = '查看正式补充说明'
const button = (page,name) => page.getByRole('button',{name,exact:true})
const get = (base,path,token,status) => call(base,path,undefined,token,status)
const shot = (page,evidence,name) => page.screenshot({path:join(evidence,name+'.png'),fullPage:true})

function responseFor(page,path,method = 'GET') {
  return page.waitForResponse(response => new URL(response.url()).pathname === path && response.request().method() === method)
}

export async function withdraw(staff,{options,users,announcement}) {
  const {base,evidence} = options
  assert.ok((await get(base,publicPath)).some(row=>row.id===announcement.id))
  await shot(staff,evidence,'13-工作台撤回前')
  const withdrawal = responseFor(staff,staffPath+'/'+announcement.id+'/withdraw','POST')
  let confirmation
  staff.once('dialog',async dialog => {
    confirmation = dialog.message()
    await dialog.accept()
  })
  await button(staff,'撤下澄清').click()
  const response = await withdrawal
  assert.equal(response.status(),200)
  assert.equal(response.request().postDataJSON().expected_revision,announcement.revision)
  assert.match(confirmation,/确定撤下/)
  const {data} = await response.json()
  assert.deepEqual([data.id,data.status],[announcement.id,'withdrawn'])
  await expect(staff.getByText('澄清已撤下。',{exact:true})).toBeVisible()
  await shot(staff,evidence,'14-工作台已撤下')
  const publicAfter = await get(base,publicPath)
  assert.ok(!publicAfter.some(row=>row.id===announcement.id))
  const staffRecord = (await get(base,staffPath,users.staff)).find(row=>row.id===announcement.id)
  assert.equal(staffRecord.status,'withdrawn')
  return {confirmation,response:data,publicAfter,staffRecord}
}

async function historicalRecords({options,users,history,publishedAnswer,title}, current) {
  const {base} = options
  const token = users['resident-c']
  const historyAfter = await get(base,historyPath,token)
  const historical = historyAfter.find(row=>row.id===history[0].id)
  const currentRecord = historyAfter.find(row=>row.question===history[0].question && row.id!==history[0].id && row.id!==history[1].id)
  assert.equal(currentRecord.status,current.status)
  assert.equal(historical.clarification_status,'withdrawn','撤回后，本人历史接口要明确返回正式来源已撤回')
  assert.deepEqual([historical.answer,historical.clarification.title,historical.clarification.answer],
    [publishedAnswer,title,publishedAnswer])
  assert.deepEqual(historical.background_citations,history[0].background_citations)
  assert.deepEqual(await get(base,historyPath+'/'+historical.id,token),historical)
  for (const name of ['resident-a','resident-b']) {
    await get(base,historyPath+'/'+historical.id,users[name],404)
    assert.ok(!(await get(base,historyPath,users[name])).some(row=>row.id===historical.id))
  }
  const staffHistory = await get(base,'/api/staff/qa-history',users.staff)
  const historicalStaff = staffHistory.records.find(row=>row.id===historical.id)
  assert.deepEqual([historicalStaff.answer,historicalStaff.clarification.id],[publishedAnswer,historical.clarification.id])
  return {historical,current:currentRecord,staff:historicalStaff,crossResidentDetailStatus:[404,404]}
}

async function inspectWebHistory({options,users,browser,publishedAnswer,title},record) {
  const {base,evidence} = options
  const page = await browser.newPage({viewport:{width:1050,height:850}})
  await page.route('**/*',route=>route.request().url().startsWith(base+'/')?route.continue():route.abort())
  await page.addInitScript(token=>localStorage.setItem('access_token',token),users['resident-c'])
  await page.goto(base+'/account')
  await expect(page.getByText(/resident-c.*您好/)).toBeVisible()
  await page.getByRole('link',{name:'我的问答记录'}).click()
  await expect(page).toHaveURL(/\/me\/questions$/)
  const historical = page.locator('.history-card').filter({hasText:title})
  await expect(historical.locator('blockquote').first()).toHaveText(publishedAnswer)
  await expect(historical.getByTestId('history-formal-status')).toContainText('已撤回')
  await historical.screenshot({path:join(evidence,'17-网页问答历史原话.png')})
  const check = responseFor(page,historyPath+'/'+record.id)
  await historical.getByRole('link',{name:sourceButton}).click()
  const response = await check
  assert.equal(response.status(),200)
  assert.equal((await response.json()).data.clarification_status,'withdrawn')
  await expect(page.getByTestId('clarification-link-status')).toContainText(/已撤回.*请勿/)
  const panel = page.locator('section').filter({has:page.getByTestId('clarification-link-status')}).last()
  await expect(panel.locator('blockquote').first()).toHaveText(publishedAnswer)
  await panel.screenshot({path:join(evidence,'18-网页历史来源重新核验.png')})
  return {status:response.status(),message:await page.getByTestId('clarification-link-status').innerText()}
}

async function inspectMiniHistory({options,resident,publishedAnswer},record) {
  const {evidence} = options
  const list = responseFor(resident,historyPath)
  await button(resident,'我的问答记录').click()
  await expect(resident).toHaveURL(/\/__journey\/questions$/)
  assert.equal((await list).status(),200)
  const historical = resident.locator('.history-card').filter({hasText:publishedAnswer})
  await expect(historical).toContainText(/已撤回.*请勿/)
  await expect(historical).toContainText('当时的正式补充说明')
  await historical.screenshot({path:join(evidence,'19-小程序问答历史原话.png')})
  const check = responseFor(resident,historyPath+'/'+record.id)
  await button(historical,sourceButton).click()
  await expect(resident).toHaveURL(new RegExp('detail\\?id=6&questionRecord='+record.id+'$'))
  const response = await check
  assert.equal(response.status(),200)
  assert.equal((await response.json()).data.clarification_status,'withdrawn')
  const panel = resident.locator('#recorded-clarification')
  await expect(panel).toContainText(publishedAnswer)
  const status = panel.locator('#recorded-clarification-status')
  await expect(status).toContainText(/已撤回.*请勿/)
  await resident.screenshot({path:join(evidence,'20-小程序历史来源重新核验.png')})
  return {status:response.status(),message:await status.innerText()}
}

export async function runWithdrawal(context) {
  const {options,staff,resident,announcement,ask,navigations,voiceRequests,publishedAnswer,title,question} = context
  const {evidence} = options
  const changes = await withdraw(staff,context)
  const check = responseFor(resident,publicPath+'/'+announcement.id)
  await button(resident,sourceButton).click()
  const response = await check
  assert.equal(response.status(),404)
  const oldSource = resident.locator('#formal-clarification')
  await expect(oldSource).toContainText(/已撤回|已撤下|已失效|无法.*依据|当前没有可查的正式说明/)
  await expect(oldSource).not.toContainText(publishedAnswer)
  await oldSource.screenshot({path:join(evidence,'15-小程序旧来源重新核验.png')})
  const sourceAfter = {status:response.status(),message:await oldSource.innerText()}
  const current = await ask()
  assert.deepEqual([current.status,current.answer,current.citations,current.clarification],
    ['unanswered',null,[],null])
  assert.match(current.message,/通知没有写明/)
  assert.deepEqual(current.modelReceipts,[])
  assert.ok(!current.wire.response.clarification_id)
  assert.ok(!current.wire.response.clarification_candidates?.length)
  for (const wire of [current.wire.request,current.wire.response]) {
    const serialized = JSON.stringify(wire)
    assert.ok(!serialized.includes(publishedAnswer) && !serialized.includes(title),serialized)
  }
  await expect(resident.locator('#host')).toContainText('通知没有写明')
  await expect(button(resident,sourceButton)).toHaveCount(0)
  await expect(resident.locator('#host')).not.toContainText(publishedAnswer)
  await expect(resident.locator('#host')).not.toContainText(title)
  assert.equal(navigations(),0,'丙应在打开旧来源和再次提问时保持原详情页')
  await shot(resident,evidence,'16-小程序同页再问')
  const {wire,...verifiedCurrent} = current
  const history = await historicalRecords(context,verifiedCurrent)
  const samePageNavigations = navigations()
  const mini = await inspectMiniHistory(context,history.historical)
  const web = await inspectWebHistory(context,history.historical)
  assert.deepEqual(voiceRequests,[])
  return {question,...changes,sourceAfter,current:verifiedCurrent,wireChecks:{question:wire.request.question,noOldAnswerOrCitations:true},history,web,mini,navigations:samePageNavigations,realRecordings:0}
}

function escape(value) {
  return String(value ?? '').replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;')
}

export function writeWithdrawalReport(evidence,result) {
  const {withdrawal} = result
  const steps = [
    ['两位居民各自留言，社区合并回复','居民甲和乙各自确认发送，并收到各自的站内答复。第三位居民丙的收件箱为空。',['01-居民甲-确认发送前','02-居民乙-确认发送前','03-工作台合并两条同类留言','04-工作台一次发送站内答复','05-居民甲收到答复','06-居民乙收到答复','07-居民丙收不到群答']],
    ['正式发布后，丙在原详情页查到原话','正式补充说明给出代领规则。通知第 5、6 段作为背景，北门更正继续有效。',['08-居民丙发布前提问','09-单独核准正式补充说明','10-居民丙同页再问','11-正式补充原句和公告背景','12-原通知6-v2第6段']],
    ['工作台撤下这条正式说明','工作人员在 Vue 工作台点击撤下。正式公开列表已移除这条说明，后台记录显示已撤下。',['13-工作台撤回前','14-工作台已撤下']],
    ['丙在同一个详情页重查','旧来源请求返回 HTTP '+withdrawal.sourceAfter.status+'。丙在原页重问，当前答复为「'+withdrawal.current.message+'」，本次响应无旧肯定答复或引用。',['15-小程序旧来源重新核验','16-小程序同页再问']],
    ['丙查看自己的问答历史','网页和编译页历史同时保留当时原话与撤回状态。点击正式来源重新核验时，本人历史接口返回 HTTP '+withdrawal.web.status+' 及已撤回状态。另两位居民读取丙的同一条历史均返回 HTTP 404。',['17-网页问答历史原话','18-网页历史来源重新核验','19-小程序问答历史原话','20-小程序历史来源重新核验']],
  ]
  const anchors = ['', '', 'withdrawal', 'same-page', 'history']
  const section = ([title,description,images], index)=>'<section'+(anchors[index] ? ' id="'+anchors[index]+'"' : '')+'><h2>'+escape(title)+'</h2><p>'+escape(description)+'</p><div class="images">'+images.map(name=>{
    const url = encodeURI(name+'.png')
    return '<figure><a href="'+url+'"><img alt="'+escape(name)+'" src="'+url+'"></a><figcaption>'+escape(name)+'</figcaption></figure>'
  }).join('')+'</div></section>'
  const rows = [...result.queries,{resident:'丙正式撤回后',...withdrawal.current}].map(row=>
    '<tr><td>'+escape(row.resident)+'</td><td>'+escape(row.status)+'</td><td>'+escape(row.basis || '无')+'</td><td>'+
    escape(row.modelReceipts.map(receipt=>receipt.model+' '+receipt.status).join('、') || '0')+'</td></tr>').join('')
  writeFileSync(join(evidence,'正式补充撤回实演.html'),`<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>正式补充撤回实演</title>
<style>body{margin:0;background:#eef4ef;color:#1b3529;font:16px/1.65 system-ui,sans-serif}main{max-width:1100px;margin:auto;padding:24px}section{background:#fff;border:1px solid #c9dbce;border-radius:14px;padding:22px;margin:18px 0}.images{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,250px),1fr));gap:16px;align-items:start}figure{margin:0}img{width:100%;max-height:600px;object-fit:contain;object-position:top;border:1px solid #c9dbce;border-radius:6px}a{color:#155b3a}dl{display:grid;grid-template-columns:minmax(0,max-content) 1fr;gap:8px 20px;padding:16px 20px;background:#fff;border-radius:12px}dt{font-weight:700}dd{margin:0}@media(max-width:550px){dl{grid-template-columns:1fr}dd{margin-bottom:8px}}nav ul{display:flex;flex-wrap:wrap;gap:10px 22px;margin:0;padding:0;list-style:none}section{scroll-margin-top:16px}td,th{border-bottom:1px solid #c9dbce;padding:8px;text-align:left}table{width:100%}</style>
<main><h1>正式补充撤回实演</h1><p>青禾里社区七段体检通知 6/v2，沿用 3 号楼北门更正。三位独立虚构居民，使用真实芋道服务、隔离 MySQL、Vue 网页和在 Edge 中打开的微信 WXML 编译页。真人录音 0 次。微信真机与真实长者试用尚未进行。</p>
<dl>
<dt>居民丙两次查询的问题</dt><dd>${escape(result.question)}</dd>
<dt>撤回前的正式答复</dt><dd>${escape(result.after.answer)}</dd>
<dt>撤回后在原详情页重问</dt><dd>${escape(withdrawal.current.message)}</dd>
<dt>本人历史重新核验</dt><dd>${escape(withdrawal.mini.message)}</dd>
</dl>
<nav aria-label="跳转到实测步骤"><ul><li><a href="#withdrawal">工作台撤回</a></li><li><a href="#same-page">同页重问</a></li><li><a href="#history">本人历史复查</a></li></ul></nav>${steps.map(section).join('')}
<section><h2>逐次提问与模型记录</h2><table><thead><tr><th>居民与时点</th><th>服务端状态</th><th>服务端依据</th><th>DeepSeek 日志增量</th></tr></thead><tbody>${rows}</tbody></table><p>隔离实例${result.deepseekConfigured ? '已配置' : '未配置'} DeepSeek，全程服务端 DeepSeek 日志 ${result.modelReceipts.length} 条，腾讯调用 0 次。</p></section>
<p><a href="${encodeURI('联调结果.json')}">查看联调结果 JSON</a></p></main></html>`)
}
