import assert from 'node:assert/strict'
import { writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { expect } from '@playwright/test'
import { call } from './change-journey-instance.mjs'
import { withdraw } from './withdraw-proof.mjs'

const publicPath = '/api/notices/6/clarifications'
const staffPath = '/api/staff/clarification-requests'
const historyPath = '/api/me/questions'
const sourceLabel = '查看正式补充说明'
const newTitle = '体检登记表代领新规'
const newAnswer = '家属带上居民本人的体检通知单和代领家属本人的身份证原件，才能代领登记表。体检当天仍须居民本人到场。'
const button = (page,name) => page.getByRole('button',{name,exact:true})
const read = (base,path,token,status) => call(base,path,undefined,token,status)

function observe(page,path,method = 'GET') {
  return page.waitForResponse(response => new URL(response.url()).pathname === path && response.request().method() === method)
}

async function data(pending) {
  const response = await pending
  assert.equal(response.status(),200)
  const envelope = await response.json()
  assert.equal(envelope.success,true)
  return envelope.data
}

const shot = (node,evidence,name) => node.screenshot({path:join(evidence,name+'.png')})
const refs = rows => (rows ?? []).map(({notice_id,version,paragraph})=>({notice_id,version,paragraph:Number(paragraph)}))
const formal = row => ({id:row.id,notice_id:row.notice_id,version:row.version,title:row.title,answer:row.answer})
const state = row => ({id:row.id,status:row.status,revision:row.revision,reissued_from_id:row.reissued_from_id ?? null})
const query = ({status,basis,answer,message,citations,clarification,modelReceipts}) => ({
  status,basis,answer,message,citations:refs(citations),clarification:clarification ? formal(clarification) : null,modelReceipts,
})

async function verifyUnavailable(context, name, forbiddenAnswer) {
  const {resident,ask,options} = context
  const result = await ask()
  assert.deepEqual([result.status,result.answer,result.citations,result.clarification],['unanswered',null,[],null])
  assert.match(result.message,/通知没有写明/)
  assert.ok(!result.wire.response.clarification_id)
  assert.ok(!result.wire.response.clarification_candidates?.length)
  for (const wire of [result.wire.request,result.wire.response]) {
    const text = JSON.stringify(wire)
    for (const forbidden of [forbiddenAnswer,context.publishedAnswer,context.title]) assert.ok(!text.includes(forbidden))
  }
  await expect(resident.locator('#host')).toContainText('通知没有写明')
  await expect(button(resident,sourceLabel)).toHaveCount(0)
  await expect(resident.locator('#host')).not.toContainText(forbiddenAnswer)
  await shot(resident,options.evidence,name)
  return query(result)
}

async function startReissue(context, withdrawn) {
  const {staff,options,announcement,question} = context
  const redo = button(staff,'重拟正式补充说明')
  await expect(redo).toBeVisible()
  const created = observe(staff,staffPath+'/'+announcement.id+'/reissue','POST')
  const confirmation = async dialog => dialog.accept()
  staff.once('dialog',confirmation)
  try {
    await redo.click()
    const draft = await data(created)
    assert.equal((await created).request().postDataJSON().expected_revision,withdrawn.revision)
    assert.notEqual(draft.id,announcement.id)
    assert.deepEqual([draft.status,draft.revision,draft.reissued_from_id,draft.question],['pending',1,announcement.id,question])
    await expect(staff.getByLabel('澄清标题')).toHaveValue('')
    await expect(staff.getByLabel('标准问题')).toHaveValue(question)
    await expect(staff.getByLabel('公开答复')).toHaveValue('')
    await expect(button(staff,'删除这条依据')).toHaveCount(0)
    await shot(staff,options.evidence,'17-工作台新说明起稿')
    return draft
  } finally {
    staff.off('dialog',confirmation)
  }
}

async function saveDraft({staff,options}, id) {
  const path = staffPath+'/'+id
  await staff.getByLabel('问题类型').selectOption('missing_rule')
  await staff.getByLabel('采纳依据').fill('原通知第5段说明补领，第6段说明陪同和本人参检。社区另行核定代领所需材料。')
  await staff.getByLabel('处置结果').fill('重新起草办理条件，经工作人员单独核准后公开。')
  const disposition = observe(staff,path+'/disposition','PUT')
  await button(staff,'保存处理记录').click()
  await data(disposition)
  await staff.getByLabel('澄清标题').fill(newTitle)
  await staff.getByLabel('公开答复').fill(newAnswer)
  const picker = staff.locator('.form-block').filter({hasText:'核对公告原文依据'}).locator('select')
  for (const number of [5,6]) {
    await picker.selectOption(await picker.locator('option').filter({hasText:new RegExp('第 '+number+' 段')}).getAttribute('value'))
    await button(staff,'添加依据').click()
  }
  const saving = observe(staff,path+'/draft','PUT')
  await button(staff,'保存澄清草稿').click()
  const draft = await data(saving)
  assert.equal(draft.id,id)
  assert.equal(draft.status,'draft')
  await expect(button(staff,'正式发布澄清')).toBeDisabled()
  await shot(staff,options.evidence,'18-工作台已保存新草稿')
  return draft
}

async function publishDraft({staff,options},draft) {
  await staff.getByLabel('我已核准公开文案与原文依据').check()
  await shot(staff,options.evidence,'20-工作人员单独核准代领新规')
  const publication = observe(staff,staffPath+'/'+draft.id+'/publish','POST')
  await button(staff,'正式发布澄清').click()
  const published = await data(publication)
  assert.deepEqual([published.id,published.status],[draft.id,'published'])
  return published
}

async function verifyNewSource({resident,ask,options,publishedAnswer},id) {
  const result = await ask()
  assert.deepEqual([result.status,result.basis,result.answer,result.clarification?.id],['answered','staff_clarification',newAnswer,id])
  assert.deepEqual(refs(result.citations),[5,6].map(paragraph=>({notice_id:6,version:2,paragraph})))
  await expect(resident.locator('#host')).toContainText(newAnswer)
  await expect(resident.locator('#host')).not.toContainText(publishedAnswer)
  await shot(resident,options.evidence,'21-丙同页得到代领新规')
  const source = observe(resident,publicPath+'/'+id)
  await button(resident,sourceLabel).click()
  const clarification = formal(await data(source))
  assert.deepEqual(clarification,{id,notice_id:6,version:2,title:newTitle,answer:newAnswer})
  const panel = resident.locator('#formal-clarification')
  await expect(panel).toContainText(newAnswer)
  await expect(panel).toContainText(newTitle)
  await expect(panel).toContainText('对应通知第 2 版')
  await expect(panel).toContainText('第 5 段')
  await expect(panel).toContainText('第 6 段')
  await shot(panel,options.evidence,'22-丙点击新说明核对原文')
  return {query:query(result),source:clarification,http:200}
}

async function histories(context, id) {
  const {options,users,history,publishedAnswer,announcement,question} = context
  const {base} = options
  const token = users['resident-c']
  const records = await read(base,historyPath,token)
  assert.equal(records.filter(row=>row.question===question).length,5)
  const old = records.find(row=>row.id===history[0].id)
  const current = records.find(row=>row.clarification?.id===id)
  assert.ok(old && current && old.id!==current.id)
  for (const [record,sourceId,answer,status] of [[old,announcement.id,publishedAnswer,'withdrawn'],[current,id,newAnswer,'active']]) {
    assert.deepEqual([record.notice_id,record.version,record.answer,record.clarification.answer,record.clarification.id,record.clarification_status],[6,2,answer,answer,sourceId,status])
    assert.deepEqual(refs(record.background_citations),[5,6].map(paragraph=>({notice_id:6,version:2,paragraph})))
    for (const name of ['resident-a','resident-b']) await read(base,historyPath+'/'+record.id,users[name],404)
  }
  return [old,current].map(row=>({id:row.id,status:row.clarification_status,clarification:formal(row.clarification)}))
}

async function clickHistory(page,{evidence},record,isMini,label) {
  const current = record.status==='active'
  const status = current ? /仍有效/ : /已撤回.*请勿/
  const card = page.locator('.history-card').filter({hasText:record.clarification.answer})
  const name = (isMini ? '小程序' : '网页')+(current ? '新' : '旧')+'历史'
  await expect(card).toContainText(status)
  await shot(card,evidence,label+'-'+name+'列表状态')
  const refresh = observe(page,historyPath+'/'+record.id)
  await card.getByRole(isMini ? 'button' : 'link',{name:sourceLabel,exact:true}).click()
  await expect(page).toHaveURL(new RegExp('questionRecord='+record.id+'$'))
  const dataAfterClick = await data(refresh)
  assert.equal(dataAfterClick.id,record.id)
  assert.equal(dataAfterClick.clarification_status,record.status)
  assert.deepEqual(formal(dataAfterClick.clarification),record.clarification)
  const message = isMini ? page.locator('#recorded-clarification-status') : page.getByTestId('clarification-link-status')
  await expect(message).toContainText(status)
  const panel = isMini ? page.locator('#recorded-clarification') : page.locator('section').filter({has:message}).last()
  await expect(panel).toContainText(record.clarification.answer)
  if (isMini) {
    await panel.evaluate(element=>element.scrollIntoView({block:'start'}))
    await shot(page,evidence,label+'-'+name+'点击复核')
  } else await shot(panel,evidence,label+'-'+name+'点击复核')
  return {id:record.id,status:record.status,http:200,message:await message.innerText()}
}

async function inspectHistory({options,users,browser,resident},records) {
  const web = await browser.newPage({viewport:{width:1050,height:850}})
  const {base} = options
  await web.route('**/*',route=>route.request().url().startsWith(base+'/')?route.continue():route.abort())
  await web.addInitScript(token=>localStorage.setItem('access_token',token),users['resident-c'])
  const miniHistory = [], webHistory = []
  for (const [index,record] of records.entries()) {
    if (index === 0) {
      const list = observe(resident,historyPath)
      await button(resident,'我的问答记录').click()
      await data(list)
    } else await resident.goBack()
    await expect(resident).toHaveURL(/\/__journey\/questions$/)
    miniHistory.push(await clickHistory(resident,options,record,true,String(23+index)))
    await web.goto(base+'/me/questions')
    webHistory.push(await clickHistory(web,options,record,false,String(25+index)))
  }
  return {miniHistory,webHistory}
}

export async function runReissueProof(context) {
  const {staff,resident,options,announcement,navigations,voiceRequests,publishedAnswer} = context
  const {base,evidence} = options
  const {staffRecord,publicAfter} = await withdraw(staff,context)
  const recheck = observe(resident,publicPath+'/'+announcement.id)
  await button(resident,sourceLabel).click()
  assert.equal((await recheck).status(),404)
  const oldSource = resident.locator('#formal-clarification')
  await expect(oldSource).toContainText(/已撤回|已撤下|当前没有可查的正式说明/)
  await expect(oldSource).not.toContainText(publishedAnswer)
  await shot(oldSource,evidence,'15-丙点击旧说明返回404')
  const withdrawn = await verifyUnavailable(context,'16-丙同页撤回后再问',publishedAnswer)
  const pending = await startReissue(context,staffRecord)
  assert.deepEqual(await read(base,publicPath),publicAfter)
  const draft = await saveDraft(context,pending.id)
  const publicDuringDraft = await read(base,publicPath)
  assert.deepEqual(publicDuringDraft,publicAfter)
  await read(base,publicPath+'/'+draft.id,undefined,404)
  const duringDraft = await verifyUnavailable(context,'19-丙同页草稿阶段再问',newAnswer)
  const published = await publishDraft(context,draft)
  const publicAfterPublish = await read(base,publicPath)
  assert.deepEqual(new Set(publicAfterPublish.map(row=>row.id)),new Set([published.id,...publicAfter.map(row=>row.id)]))
  const oldStaff = (await read(base,staffPath,context.users.staff)).find(row=>row.id===announcement.id)
  assert.deepEqual([oldStaff.status,oldStaff.reissued_to_id],['withdrawn',published.id])
  await read(base,publicPath+'/'+announcement.id,undefined,404)
  const after = await verifyNewSource(context,published.id)
  assert.equal(navigations(),0,'从旧版提问到新版来源按键须留在同一详情页')
  if (options.followupProof) return {old:state(oldStaff),published:state(published),after}
  const records = await histories(context,published.id)
  const historyChecks = await inspectHistory(context,records)
  assert.deepEqual(voiceRequests,[])
  return {
    old:{...state(oldStaff),reissued_to_id:oldStaff.reissued_to_id}, pending:state(pending), draft:state(draft), published:state(published),
    oldPublicHttp:[404,404], draftPublicHttp:404,
    publicIds:{withdrawn:publicAfter.map(row=>row.id),duringDraft:publicDuringDraft.map(row=>row.id),afterPublish:publicAfterPublish.map(row=>row.id)},
    withdrawn,duringDraft,after,samePageNavigations:0,records,...historyChecks,
    crossResidentHistoryHttp:[404,404,404,404],realRecordings:0,
  }
}

const escape = value => String(value ?? '').replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;')
const image = name => {
  const path = encodeURI(name+'.png')
  return '<figure><a href="'+path+'"><img alt="'+escape(name)+'" src="'+path+'"></a><figcaption>'+escape(name)+'</figcaption></figure>'
}

export function reissueEvidence(result) {
  const {reissue,question,modelReceipts,deepseekConfigured,correctionId,notice,database,voiceRequests,tencentCalls} = result
  const queries = [...result.queries,
    {resident:'丙撤回后',...reissue.withdrawn},
    {resident:'丙草稿阶段',...reissue.duringDraft},
    {resident:'丙新规发布后',...reissue.after.query},
  ].map(row=>({resident:row.resident,...query(row)}))
  const queryWindowReceiptCount = queries.reduce((total,row)=>total+row.modelReceipts.length,0)
  return {question,notice,database,correctionId,deepseekConfigured,modelReceipts,queryWindowReceiptCount,voiceRequests,tencentCalls,queries,reissue,
    group:{id:result.group.id,memberCount:result.group.member_count,reply:result.groupReply,inboxes:result.inboxes,
      publicChangedByGroupReply:result.publicChangedByGroupReply},
  }
}

export function writeReissueReport(evidence,result) {
  const {reissue,queries,modelReceipts,queryWindowReceiptCount,deepseekConfigured,tencentCalls,correctionId} = result
  const [old,current] = reissue.records
  const sections = [
    ['群答留在甲、乙各自的收件箱','甲、乙提交同一个办理问题后，工作人员发出站内答复。丙的收件箱为空。',['04-工作台一次发送站内答复','05-居民甲收到答复','06-居民乙收到答复','07-居民丙收不到群答']],
    ['旧说明撤下，丙在详情页重问','旧出处返回 HTTP 404，同页查询显示「'+reissue.withdrawn.message+'」。',['10-居民丙同页再问','14-工作台已撤下','15-丙点击旧说明返回404','16-丙同页撤回后再问']],
    ['重拟起草，单独核准发布','新说明保存草稿之后，公开列表维持原样，新出处返回 HTTP 404。丙在同页重问仍显示「'+reissue.duringDraft.message+'」。',['17-工作台新说明起稿','18-工作台已保存新草稿','19-丙同页草稿阶段再问','20-工作人员单独核准代领新规']],
    ['两条本人历史逐条点击复查','小程序编译页和网页各发出两次本人历史详情请求，均返回 HTTP 200。旧记录保留原话并警示撤回，新记录保留新规并标示仍有效。甲、乙各读取这两条记录的详情均为 HTTP 404。',['23-小程序旧历史点击复核','24-小程序新历史点击复核','25-网页旧历史点击复核','26-网页新历史点击复核']],
  ]
  const steps = sections.map(([title,body,images])=>'<section><h2>'+title+'</h2><p>'+escape(body)+'</p><div class="images">'+images.map(image).join('')+'</div></section>').join('')
  const rows = queries.map(row=>'<tr><td>'+escape(row.resident)+'</td><td>'+escape(row.status)+'</td><td>'+escape(row.basis || '无')+'</td><td>'+row.modelReceipts.length+'</td></tr>').join('')
  writeFileSync(join(evidence,'代领新规实演.html'),`<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>代领新规实演</title>
<style>body{margin:0;background:#eef4ef;color:#1b3529;font:16px/1.65 system-ui,sans-serif}main{max-width:1100px;margin:auto;padding:24px}section{background:#fff;border:1px solid #c9dbce;border-radius:14px;padding:22px;margin:18px 0}h1,h2{line-height:1.2}.images{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,205px),1fr));gap:16px;align-items:start}figure{margin:0}img{width:100%;max-height:520px;object-fit:contain;object-position:top;border:1px solid #c9dbce;border-radius:6px}a{color:#155b3a}blockquote{margin:0;padding:10px 14px;border-inline-start:4px solid #328060;background:#eef5ef}table{width:100%;border-collapse:collapse}td,th{border-bottom:1px solid #c9dbce;padding:8px;text-align:left;overflow-wrap:anywhere}dt{font-weight:700}dd{margin:4px 0 12px}</style>
<main><h1>代领新规实演</h1>
<p>青禾里社区体检通知 6/v2 保持原文与北门更正（更正编号 ${correctionId}）。三位虚构居民，真实芋道服务、隔离 MySQL、Vue 网页及在 Edge 中打开的微信 WXML 编译页。真人录音 0 次。</p>
<section><h2>丙留在同一详情页查到新规</h2><p>实测提问「${escape(result.question)}」</p>
<blockquote>${escape(reissue.after.query.answer)}</blockquote>
<dl><dt>${escape(old.clarification.title)} #${old.clarification.id} · 已撤回</dt><dd>${escape(old.clarification.answer)} 旧出处返回 HTTP ${reissue.oldPublicHttp[0]}。</dd>
<dt>${escape(current.clarification.title)} #${current.clarification.id} · 正式发布、仍有效</dt><dd>点击新出处返回 HTTP ${reissue.after.http}，核对到通知第 2 版及原通知第 5、6 段背景。整个同页提问序列的详情页导航次数为 ${reissue.samePageNavigations}。</dd></dl>
<div class="images">${['21-丙同页得到代领新规','22-丙点击新说明核对原文'].map(image).join('')}</div></section>
${steps}<section><h2>逐次提问与云服务回执</h2><table><thead><tr><th>提问人和时点</th><th>服务端状态</th><th>答复依据</th><th>DeepSeek 日志增量</th></tr></thead><tbody>${rows}</tbody></table><p>隔离实例${deepseekConfigured ? '已配置' : '未配置'} DeepSeek。逐问增量按每次发起查询前至收到响应后之间的服务端日志记录计算，七次查询窗口内合计 ${queryWindowReceiptCount} 条。隔离实例全程记录 DeepSeek 回执 ${modelReceipts.length} 条。全程日志包含查询窗口之外的记录。${modelReceipts.length ? ' 全程回执：'+escape(modelReceipts.map(row=>row.model+' '+row.status).join('、'))+'。' : ''} 腾讯调用 ${tencentCalls} 次。</p></section>
<p><a href="${encodeURI('联调结果.json')}">查看机器可读联调结果</a></p></main></html>`)
}
