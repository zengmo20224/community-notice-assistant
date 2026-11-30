import assert from 'node:assert/strict'
import { writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { expect } from '@playwright/test'
import { call } from './change-journey-instance.mjs'

const questions = [
  ['我女儿能帮我领吗？', [/^(?:可以|能)/u, /(?:代领|领.{0,5}登记表)/u, /您的体检通知单/u, /女儿自己的身份证原件/u]],
  ['她要带谁的身份证？', [/^要带(?:您)?女儿自己的身份证原件/u, /您的体检通知单/u]],
  ['那我体检当天还要去吗？', [/^要去/u, /体检当天.{0,6}(?:您|老人|居民)本人.{0,8}(?:到场|参加)/u]],
]
const noticePath = '/api/notices/6'
const historyPath = '/api/me/questions'
const button = (page,name) => page.getByRole('button',{name,exact:true})
const shot = (node,evidence,name) => node.screenshot({path:join(evidence,name+'.png')})

function responseFor(page,path,method) {
  return page.waitForResponse(response => new URL(response.url()).pathname===path && response.request().method()===method,
    {timeout:65000})
}

async function payload(response) {
  assert.equal(response.status(),200)
  const envelope = await response.json()
  assert.equal(envelope.success,true)
  return envelope.data
}

async function ask(page,options,question,number) {
  const field = page.locator('#question-text')
  await field.click()
  for (const character of question) {
    // The local WXML host replaces the textarea after each input event.
    await field.press('End')
    await page.keyboard.insertText(character)
  }
  await expect(field).toHaveValue(question)
  if (number) await shot(page.locator('#questions'),options.evidence,`${number}-输入原话`)
  const offset = options.modelReceipts().length
  const pending = responseFor(page,noticePath+'/questions','POST')
  await button(page,'查询答复').click()
  const response = await pending
  const result = await payload(response)
  const modelReceipts = options.modelReceipts().slice(offset)
  const body = response.request().postDataJSON()
  assert.equal(body.question,question)
  return {result,body,modelReceipts}
}

async function historyRecord({base},token,known,question,result) {
  const rows = await call(base,historyPath,undefined,token)
  const additions = rows.filter(row=>!known.has(row.id))
  assert.equal(additions.length,1,'必须写入一条全新的本人问答记录')
  const {id} = additions[0]
  const row = await call(base,historyPath+'/'+id,undefined,token)
  assert.deepEqual([row.question,row.notice_id,row.version,row.answer,row.clarification?.id,row.clarification_status],
    [question,6,2,result.answer,result.clarification.id,'active'])
  known.add(id)
  return id
}

async function checkSource(page,{evidence},id,official,number) {
  const pending = responseFor(page,noticePath+'/clarifications/'+id,'GET')
  await button(page,'查看正式补充说明').click()
  const source = await payload(await pending)
  assert.deepEqual([source.id,source.notice_id,source.version,source.title,source.answer],
    [id,6,2,official.title,official.answer])
  const paragraphs = source.citations.map(row=>Number(row.paragraph))
  assert.deepEqual(paragraphs,[5,6])
  const panel = page.locator('#formal-clarification')
  await expect(panel).toContainText(source.answer)
  await expect(panel).toContainText('对应通知第 2 版')
  await expect(panel).toContainText('第 5 段')
  await expect(panel).toContainText('第 6 段')
  await shot(panel,evidence,`${number}-正式来源`)
  await panel.getByRole('button',{name:'回到答复',exact:true}).click()
  await expect(page.locator('#notice-answer')).toBeVisible()
  return {http:200,id,title:source.title,answer:source.answer,noticeId:6,version:2,paragraphs}
}

async function checkStandalone(page,options) {
  await page.goto(options.base+'/__journey/detail?id=6&ask=1')
  const question = questions[1][0]
  const {result,body,modelReceipts} = await ask(page,options,question)
  assert.ok(!body.followup_token,'新页面单独提问不应携带追问凭据')
  assert.equal(result.status,'needs_clarification')
  assert.ok(!result.answer && !result.clarification?.id && !result.clarification_candidates?.length,
    '没有前文时，不应擅自把「她」解释成代领人')
  await expect(page.locator('#question-result')).toContainText(result.message)
  await shot(page.locator('#questions'),options.evidence,'04-没有前文的同一句')
  return {question,status:result.status,message:result.message,modelReceipts}
}

export async function runFollowupProof({options,users,resident,navigations,reissue,voiceRequests,publishedAnswer,newPage}) {
  const {evidence,base} = options
  const token = users['resident-c']
  const official = reissue.after.source
  const known = new Set((await call(base,historyPath,undefined,token)).map(row=>row.id))
  const rounds = []
  await resident.locator('#formal-clarification').getByRole('button',{name:'回到答复',exact:true}).click()
  let previousProof
  for (const [index,[question,meaning]] of questions.entries()) {
    const number = '0'+(index+1)
    const start = await resident.evaluate(()=>window.taps.length)
    await resident.locator('#notice-answer').getByRole('button',{name:'继续追问',exact:true}).click()
    const {result,body,modelReceipts} = await ask(resident,options,question,number)
    assert.deepEqual([result.status,result.basis,result.clarification?.id],['answered','staff_clarification',official.id],question)
    assert.deepEqual(result.citations.map(row=>[row.notice_id,row.version,Number(row.paragraph)]),[[6,2,5],[6,2,6]])
    assert.equal(result.clarification_followup,true)
    for (const requirement of meaning) assert.match(result.answer,requirement,question)
    assert.ok(result.answer!==official.answer && result.answer!==publishedAnswer && !rounds.some(row=>row.answer===result.answer),
      '每轮必须产生对应问题的独立答复')
    assert.doesNotMatch(result.answer,/居民本人(?:的)?身份证|老人(?:本人)?(?:的)?身份证|女儿(?:本人)?(?:的)?体检通知单|无需.{0,8}(?:本人)?到场/u)
    assert.ok(typeof body.followup_token==='string' && body.followup_token.length>0,'每轮由详情页携带续问凭据')
    if (previousProof) assert.ok(body.followup_token===previousProof,'只沿用刚收到的追问凭据')
    previousProof = result.followup_token
    assert.ok(typeof previousProof==='string' && previousProof.length>0,'服务端返回可供下一次追问的凭据')
    const panel = resident.locator('#notice-answer')
    await expect(panel).toContainText(result.answer)
    await expect(panel).not.toContainText(publishedAnswer)
    await shot(panel,evidence,`${number}-页面答复`)
    const source = await checkSource(resident,options,official.id,official,number)
    const actions = await resident.evaluate(offset=>window.taps.slice(offset).map(row=>row.label),start)
    assert.deepEqual(actions,['继续追问','点入问题输入框','查询答复','查看正式补充说明','回到答复'])
    assert.equal(navigations(),0,'三问及来源往返均须留在同一详情页')
    const id = await historyRecord(options,token,known,question,result)
    rounds.push({id,question,answer:result.answer,status:result.status,basis:result.basis,source,actions,modelReceipts})
  }
  const standalone = await checkStandalone(await newPage(),options)
  assert.deepEqual(voiceRequests,[])
  return {rounds,standalone,old:{...reissue.old,http:404},samePageNavigations:navigations(),recordings:0}
}

const escape = value => String(value ?? '').replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;')
const image = name => {
  const path = encodeURI(name+'.png')
  return `<figure><a href="${path}"><img alt="${name}" src="${path}"></a><figcaption>${name}</figcaption></figure>`
}

export function writeFollowupReport(evidence,result) {
  const {rounds,standalone,old,samePageNavigations,deepseekConfigured,modelReceipts,correctionId,recordings,tencentCalls} = result
  const cards = rounds.map((row,index)=>`<article><h2>${escape(row.question)}</h2><p>${escape(row.answer)}</p>
<small>问答记录 #${row.id} · <a href="#round${index+1}">${escape(row.source.title)} #${row.source.id}</a></small></article>`).join('')
  const details = rounds.map((row,index)=>{
    const number = '0'+(index+1)
    return `<section id="round${index+1}"><h2>${escape(row.question)}</h2><p>点开「查看正式补充说明」，HTTP ${row.source.http}。依据为通知 6/v2 第 5、6 段及仍有效的正式补充说明。</p>
<blockquote>${escape(row.source.answer)}</blockquote>
<div class="images">${[`${number}-输入原话`,`${number}-页面答复`,`${number}-正式来源`].map(image).join('')}</div></section>`
  }).join('')
  const lists = [...rounds,standalone].map(row=>`<li>${escape(row.question)} · 查询窗口内 ${row.modelReceipts.length} 条</li>`).join('')
  const receipts = modelReceipts.map(row=>`<li>${escape(row.model)} · ${escape(row.status)} · ${row.elapsedMs} ms</li>`).join('')
  writeFileSync(join(evidence,'体检代领连续追问.html'),`<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>体检代领连续追问</title>
<style>body{margin:0;background:#eef4ef;color:#183729;font:16px/1.62 system-ui,sans-serif}main{max-width:1120px;margin:auto;padding:22px}h1,h2{line-height:1.25}h1{margin:.35em 0}h2{font-size:1.16rem}article,section{background:white;border:1px solid #cadacf;border-radius:12px;padding:16px}section{margin-top:18px}.cards,.images{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,260px),1fr));gap:14px}article p{font-size:1.13rem;font-weight:600}a{color:#155b3a}blockquote{margin:0 0 12px;padding:8px 14px;border-inline-start:4px solid #308361;background:#edf5ee}figure{margin:0}img{display:block;width:100%;height:auto;border:1px solid #cadacf;border-radius:5px}figcaption{font-size:.87rem;color:#3f5e4d}</style>
<main><h1>体检代领连续追问</h1><p>居民丙先问过标准问题，随后在同一张小程序编译详情页逐字输入三句口语问题。</p><div class="cards">${cards}</div>
<p>三轮答复均依据同一条已核准的正式补充说明，由系统按提问内容组织。每轮均点击正式来源并回到答复。期间详情页导航 ${samePageNavigations} 次。已撤回的补充说明 #${old.id} 返回 HTTP ${old.http}。正式通知为 6/v2，北门更正编号 ${correctionId}。</p>
${details}<section><h2>单独问「她要带谁的身份证？」</h2><p>${escape(standalone.message)}</p><div class="images">${image('04-没有前文的同一句')}</div></section>
<section><h2>运行环境与 DeepSeek 回执</h2><p>真实芋道服务、隔离 MySQL、三位虚构居民、微信 WXML 编译后由 Edge 打开。真人录音 ${recordings} 次，腾讯调用 ${tencentCalls} 次。隔离实例${deepseekConfigured?'已配置':'未配置'} DeepSeek。</p>
<h3>逐轮查询窗口</h3><ul>${lists}</ul><h3>隔离实例全程 · ${modelReceipts.length} 条</h3>${receipts?`<ul>${receipts}</ul>`:''}
<p>查询窗口由点下查询前到收到接口答复后之间的日志统计。全程统计含场景准备和查询窗口之外的回执。</p></section>
<p><a href="${encodeURI('联调结果.json')}">查看机器可读联调结果</a></p></main></html>`)
}
