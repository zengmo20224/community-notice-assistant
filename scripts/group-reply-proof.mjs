import assert from 'node:assert/strict'
import { writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { chromium, expect } from '@playwright/test'
import { openMiniHome } from './check-mini-change.mjs'
import { call } from './change-journey-instance.mjs'
import { publishNewEntrance } from './playback-proof.mjs'

const question = '家属能不能代领登记表'
const groupReply = '这次可以请家属代领登记表。体检当天仍要您本人来。'
const publishedAnswer = '这次体检登记表可以由家属代领。体检当天仍须居民本人到场。'
const title = '体检登记表代领补充说明'
const notice = '/api/notices/6'
const help = '/api/me/help'
const staffHelp = '/api/staff/help/groups'
const miniPages = { detail:'pages/detail/index', help:'pages/help/help', inbox:'pages/inbox/inbox', questions:'pages/questions/index' }
const button = (page, name) => page.getByRole('button', { name, exact:true })
const shot = (page, evidence, name) => page.screenshot({path:join(evidence,name+'.png'),fullPage:true})
const read = (base, path, token) => call(base,path,undefined,token)

function observe(page, path, method = 'POST') {
  return page.waitForResponse(response => new URL(response.url()).pathname === path && response.request().method() === method, {timeout:65000})
}

async function payload(pending) {
  const response = await pending
  const envelope = await response.json()
  assert.ok(response.ok() && envelope.success, response.url() + ' ' + JSON.stringify(envelope))
  return envelope.data
}

async function mini(browser, options, token) {
  const page = await openMiniHome({...options,browser,pages:miniPages})
  await page.addInitScript(({token,pages}) => {
    window.localSpeechHost = true
    window.localMiniPages = pages
    const app = {
      familyAccessToken:token,
      get pendingResidentHelp() { return JSON.parse(sessionStorage.getItem('pendingResidentHelp')) },
      set pendingResidentHelp(value) { sessionStorage.setItem('pendingResidentHelp',JSON.stringify(value)) },
    }
    window.getApp = () => new Proxy(app, {
      deleteProperty(target,key) {
        if (key === 'pendingResidentHelp') sessionStorage.removeItem(key)
        else Reflect.deleteProperty(target,key)
        return true
      },
    })
  }, {token,pages:Object.fromEntries(Object.entries(miniPages).map(([name,path])=>['/'+path,name]))})
  return page
}

async function ask(page, {modelReceipts}, repeat = false, captureWire = false) {
  const input = page.locator('#question-text')
  if (repeat && !await input.isVisible()) await button(page,'继续追问').click()
  await input.fill(question)
  const offset = modelReceipts().length
  const pending = observe(page,notice+'/questions')
  await button(page,'查询答复').click()
  const response = await payload(pending)
  const request = (await pending).request().postDataJSON()
  assert.equal(request.question,question)
  return {...(captureWire ? {wire:{request,response}} : {}),status:response.status,basis:response.basis ?? null,answer:response.answer ?? null,
    message:response.message ?? null,citations:response.citations ?? [],clarification:response.clarification ?? null,
    modelReceipts:modelReceipts().slice(offset)}
}

function conservative(result) {
  assert.equal(result.status,'unanswered',JSON.stringify(result))
  assert.equal(result.answer,null)
  assert.deepEqual(result.citations,[])
  assert.match(result.message,/通知没有写明/)
}

async function send(page, options, token, label) {
  const {base,evidence} = options
  await page.goto(base+'/__journey/detail?id=6&ask=1')
  const result = await ask(page,options)
  conservative(result)
  await button(page,'请社区核实办理规则').click()
  await expect(page).toHaveURL(/__journey\/help\?noticeId=6/)
  await expect(page.locator('textarea')).toHaveValue(question)
  await page.getByText('我确认这是通用办理规则，且没有个人信息',{exact:true}).click()
  assert.deepEqual(await read(base,help,token),[])
  await shot(page,evidence,label+'-确认发送前')
  const pending = observe(page,help+'/6')
  await button(page,'确认发送').click()
  const {id} = await payload(pending)
  await expect(page.locator('.success')).toContainText('已发送给社区工作人员')
  const body = (await pending).request().postDataJSON()
  assert.deepEqual([body.purpose,body.recipient,body.question,Boolean(body.callback)],['notice_rule','staff',question,false])
  const rows = await read(base,help,token)
  assert.deepEqual(rows.map(row=>row.id),[id])
  return {id,questionResult:result}
}

async function openStaff(browser,base,token) {
  const page = await browser.newPage({viewport:{width:1320,height:950}})
  await page.route('**/*',route=>route.request().url().startsWith(base+'/')?route.continue():route.abort())
  await page.addInitScript(value=>localStorage.setItem('access_token',value),token)
  await page.goto(base+'/staff/questions')
  return page
}

async function replyToGroup(page, evidence, first, second) {
  const selects = page.getByRole('group',{name:'选择同规则求助'}).getByRole('checkbox')
  await expect(selects).toHaveCount(2)
  await selects.nth(0).check()
  await selects.nth(1).check()
  await page.getByLabel('归纳后的通用问题').fill(question)
  const created = observe(page,staffHelp)
  await button(page,'合并所选求助').click()
  const group = await payload(created)
  assert.deepEqual((await created).request().postDataJSON().ids.sort(),[first,second].sort())
  assert.equal(group.member_count,2)
  await page.getByLabel('给这组居民的站内答复').fill(groupReply)
  await shot(page,evidence,'03-工作台合并两条同类留言')
  const replied = observe(page,staffHelp+'/'+group.id+'/reply')
  await button(page,'一次发送站内答复').click()
  const result = await payload(replied)
  assert.equal(result.member_count,2)
  await expect(button(page,'新建正式补充说明')).toBeVisible()
  await shot(page,evidence,'04-工作台一次发送站内答复')
  return result
}

async function inbox(page, options, token, ownId, name) {
  const {base,evidence} = options
  await page.goto(base+'/__journey/inbox')
  const rows = await read(base,help,token)
  assert.deepEqual(rows.map(row=>row.id),ownId ? [ownId] : [])
  if (ownId) {
    assert.equal(rows[0].reply,groupReply)
    await expect(page.locator('#host')).toContainText('社区答复：'+groupReply)
  } else {
    await expect(page.locator('#host')).toContainText('暂时没有求助或答复。')
    await expect(page.locator('#host')).not.toContainText(groupReply)
  }
  await shot(page,evidence,name)
  return rows.map(({id,reply,unread})=>({id,reply,unread}))
}

async function publish(page, {base,evidence}, groupId, publicBefore) {
  const requested = observe(page,staffHelp+'/'+groupId+'/clarification')
  await button(page,'新建正式补充说明').click()
  const draft = await payload(requested)
  const draftPath = '/api/staff/clarification-requests/'+draft.id
  await page.getByLabel('问题类型').selectOption('missing_rule')
  await page.getByLabel('采纳依据').fill('第5段说明补领登记表，第6段说明陪同和本人参检，原文未规定代领。')
  await page.getByLabel('处置结果').fill('答复已单独核准后，发布供居民查阅。')
  const disposition = observe(page,draftPath+'/disposition','PUT')
  await button(page,'保存处理记录').click()
  await payload(disposition)
  await page.getByLabel('澄清标题').fill(title)
  const standard = page.getByLabel('标准问题')
  await standard.fill(question)
  await page.getByLabel('公开答复').fill(publishedAnswer)
  const refs = page.locator('.form-block').filter({hasText:'核对公告原文依据'}).locator('select')
  for (const number of [5,6]) {
    const option = await refs.locator('option').filter({hasText:new RegExp('第 '+number+' 段')}).getAttribute('value')
    await refs.selectOption(option)
    await button(page,'添加依据').click()
  }
  const saved = observe(page,draftPath+'/draft','PUT')
  await button(page,'保存澄清草稿').click()
  await payload(saved)
  assert.deepEqual(await read(base,notice+'/clarifications'),publicBefore)
  await page.getByLabel('我已核准公开文案与原文依据').check()
  await shot(page,evidence,'09-单独核准正式补充说明')
  const published = observe(page,draftPath+'/publish')
  await button(page,'正式发布澄清').click()
  const result = await payload(published)
  assert.equal(result.id,draft.id,draftPath)
  assert.equal(result.status,'published')
  return result
}

function report(evidence, result) {
  const escape = value => String(value ?? '').replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;')
  const image = name => '<figure><a href="'+encodeURI(name+'.png')+'"><img alt="'+name+'" src="'+encodeURI(name+'.png')+'"></a><figcaption>'+name+'</figcaption></figure>'
  const receipts = result.queries.map(({resident,status,basis,modelReceipts})=>'<tr><td>'+resident+'</td><td>'+status+'</td><td>'+escape(basis || '无')+'</td><td>'+modelReceipts.length+(modelReceipts.length ? ' · '+escape(modelReceipts.map(row=>row.model+' '+row.status).join('、')) : '')+'</td></tr>').join('')
  const sections = [
    ['两位居民分别确认发送',question+'。在各自点确认发送之前，两个收件箱均为空。',['01-居民甲-确认发送前','02-居民乙-确认发送前']],
    ['工作人员合并并一次回复',groupReply,['03-工作台合并两条同类留言','04-工作台一次发送站内答复']],
    ['两个收件箱有答复，第三位没有',result.before.message,['05-居民甲收到答复','06-居民乙收到答复','07-居民丙收不到群答','08-居民丙发布前提问']],
    ['单独核准、正式发布并核对来源',publishedAnswer+' 居民丙保留已打开的详情页，再提交同一个问题。正式说明给出代领规则，原通知第5段提供登记表背景，第6段规定陪同和本人参检。',['09-单独核准正式补充说明','10-居民丙同页再问','11-正式补充原句和公告背景','12-原通知6-v2第6段']],
  ].map(([heading,copy,images])=>'<section><h2>'+heading+'</h2><p>'+escape(copy)+'</p><div class="images">'+images.map(image).join('')+'</div></section>').join('')
  writeFileSync(join(evidence,'同类留言与正式补充实演.html'),`<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>同类留言与正式补充实演</title>
<style>body{margin:0;background:#eef4ef;color:#1b3529;font:17px/1.65 system-ui,sans-serif}main{max-width:1110px;margin:auto;padding:24px}section{background:#fff;border:1px solid #c9dbce;border-radius:14px;padding:22px;margin:18px 0}.images{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,220px),1fr));gap:16px;align-items:start}figure{margin:0}img{width:100%;border:1px solid #c9dbce;border-radius:6px}a{color:#155b3a}td,th{border-bottom:1px solid #c9dbce;padding:8px;text-align:left;overflow-wrap:anywhere}table{width:100%}</style>
<main><h1>同类留言与正式补充实演</h1><p>青禾里社区七段体检通知 6/v2，沿用 3 号楼北门更正。三位独立虚构居民，真实芋道与隔离 MySQL、Vue 工作台和微信 WXML 编译页。全程文字操作。</p>${sections}
<section><h2>逐次问答与调用记录</h2><table><thead><tr><th>提问人和时点</th><th>状态</th><th>服务端依据</th><th>DeepSeek 日志增量</th></tr></thead><tbody>${receipts}</tbody></table><p>发布前，服务端按正式来源核验，无法从登记表补领或家属陪同推出家属可以或不可以代领。发布后直接匹配正式说明并返回原句。表中 DeepSeek 数量取同一隔离进程在本次提问前后的服务端日志增量。此轮隔离实例${result.deepseekConfigured ? "已" : "未"}配置 DeepSeek。浏览器未提出任何语音请求，腾讯调用为 0。</p></section>
<p><a href="${encodeURI('联调结果.json')}">查看机器可读联调记录</a></p></main></html>`)
}

export async function runGroupReplyProof(options, users) {
  const preparation = options.followupProof ? {...options,evidence:options.workspace} : options
  const {base,evidence,fixture} = preparation
  const original = await read(base,notice)
  assert.equal(original.version,2)
  assert.equal(original.body,fixture.body)
  assert.equal(original.paragraphs.length,7)
  const correction = await publishNewEntrance(base,users.staff)
  const guide = await read(base,notice+'/guide?'+new URLSearchParams({building:'3号楼',intent:'overview'}))
  const place = guide.check_points.find(row=>row.field==='place').current
  assert.match(place.display_value || place.value,/北门/)
  assert.equal(place.citation.notice_id,correction.id)
  const browser = await chromium.launch({channel:'msedge'})
  let step = '初始化'
  try {
    const tokens = ['resident-a','resident-b','resident-c'].map(name=>users[name])
    const [a,b,c] = await Promise.all(tokens.map(token=>mini(browser,options,token)))
    const voiceRequests = []
    for (const page of [a,b,c]) {
      page.on('request', request => {
        const path = new URL(request.url()).pathname
        if (/\/voice\/|\/speech$/.test(path)) voiceRequests.push(path)
      })
    }
    const publicPath = notice+'/clarifications'
    const publicBefore = await read(base,publicPath)
    step = '居民甲留言'
    const first = await send(a,preparation,tokens[0],'01-居民甲')
    step = '居民乙留言'
    const second = await send(b,preparation,tokens[1],'02-居民乙')
    step = '工作人员群答'
    const staff = await openStaff(browser,base,users.staff)
    const group = await replyToGroup(staff,evidence,first.id,second.id)
    assert.deepEqual(await read(base,publicPath),publicBefore)
    step = '分别检查收件箱'
    const inboxes = await Promise.all([
      inbox(a,preparation,tokens[0],first.id,'05-居民甲收到答复'),
      inbox(b,preparation,tokens[1],second.id,'06-居民乙收到答复'),
      inbox(c,preparation,tokens[2],null,'07-居民丙收不到群答'),
    ])
    step = '第三位正式发布前提问'
    await c.goto(base+'/__journey/detail?id=6&ask=1')
    const before = await ask(c,options)
    conservative(before)
    await shot(c,evidence,'08-居民丙发布前提问')
    let navigations = 0
    c.on('framenavigated',frame=>{if(frame===c.mainFrame()) navigations++})
    step = '工作台单独正式发布'
    const announcement = await publish(staff,preparation,group.id,publicBefore)
    step = '第三位在同一页面重复提问'
    const after = await ask(c,options,true)
    assert.deepEqual([after.status,after.basis,after.answer,after.clarification?.id],
      ['answered','staff_clarification',publishedAnswer,announcement.id])
    if (!options.reissueProof && !options.followupProof) assert.deepEqual(after.modelReceipts,[])
    assert.deepEqual(after.citations.map(ref=>[ref.notice_id,ref.version,ref.paragraph]),[[6,2,5],[6,2,6]])
    assert.equal(navigations,0,'发布前后需留在同一详情页')
    await shot(c,evidence,'10-居民丙同页再问')
    step = '检查正式原句和原通知背景'
    const sourceRequest = observe(c,notice+'/clarifications/'+announcement.id,'GET')
    await button(c,'查看正式补充说明').click()
    const officialSource = await payload(sourceRequest)
    assert.deepEqual([officialSource.id,officialSource.notice_id,officialSource.version,officialSource.answer],[announcement.id,6,2,publishedAnswer])
    const source = c.locator('#formal-clarification')
    await expect(source).toBeVisible()
    await expect(source).toContainText(publishedAnswer)
    await expect(source).toContainText(title)
    await expect(source).toContainText('对应通知第 2 版')
    await expect(source).toContainText('第 5 段')
    await expect(source).toContainText('第 6 段')
    await source.screenshot({path:join(evidence,'11-正式补充原句和公告背景.png')})
    await source.getByRole('button',{name:/第 6 段.*第 2 版/}).click()
    const originalSource = c.locator('#paragraph-6')
    await expect(originalSource).toBeVisible()
    await expect(originalSource).toContainText('行动不便的居民可由家属陪同到场，体检须由居民本人参加。')
    await shot(c,evidence,'12-原通知6-v2第6段')
    const history = (await read(base,'/api/me/questions',tokens[2])).filter(row=>row.question===question)
    assert.deepEqual(history.map(row=>row.status),['answered','unanswered'])
    assert.equal(history[0].clarification.answer,publishedAnswer)
    assert.equal(history[0].clarification.id,announcement.id)
    assert.deepEqual(history[0].citations,[])
    assert.deepEqual(history[0].background_citations.map(ref=>Number(ref.paragraph)),[5,6])
    assert.deepEqual(voiceRequests,[])
    const record = {deepseekConfigured:Boolean(process.env.DEEPSEEK_API_KEY),voiceRequests,notice:'6/v2',database:'MySQL',correctionId:correction.id,question,group,groupReply,inboxes,
      publicChangedByGroupReply:false,publicChangedByDraft:false,officialSource,history,clarification:announcement,before,after,navigationsBetweenQuestions:navigations,
      queries:[['甲留言前',first.questionResult],['乙留言前',second.questionResult],['丙正式发布前',before],['丙正式发布后',after]]
        .map(([resident,result])=>({resident,...result})),tencentCalls:0}
    if (options.reissueProof || options.followupProof) {
      step = '代领新规重拟与同页复查'
      const {runReissueProof,writeReissueReport,reissueEvidence} = await import('./reissue-proof.mjs')
      const reissue = await runReissueProof({options:preparation,users,browser,staff,resident:c,announcement,history,
        ask:() => ask(c,options,true,true),navigations:() => navigations,voiceRequests,publishedAnswer,title,question})
      if (options.followupProof) {
        step = '丙在原详情页逐轮追问'
        const {runFollowupProof} = await import('./followup-proof.mjs')
        const followup = await runFollowupProof({options,users,resident:c,navigations:() => navigations,reissue,voiceRequests,publishedAnswer,
          newPage:() => mini(browser,options,users['resident-c'])})
        return {notice:record.notice,database:record.database,correctionId:record.correctionId,
          deepseekConfigured:record.deepseekConfigured,tencentCalls:0,
          seed:{question,answer:reissue.after.query.answer,sourceId:reissue.published.id},
          group:{memberCount:group.member_count,thirdResidentInbox:inboxes[2]},...followup}
      }
      const result = reissueEvidence({...record,modelReceipts:options.modelReceipts(),reissue})
      writeReissueReport(evidence,result)
      return result
    }
    if (options.withdrawProof) {
      step = '正式说明撤回与历史复查'
      const {runWithdrawal,writeWithdrawalReport} = await import('./withdraw-proof.mjs')
      const withdrawal = await runWithdrawal({options,users,browser,staff,resident:c,announcement,history,
        ask:() => ask(c,options,true,true),navigations:() => navigations,voiceRequests,publishedAnswer,title,question})
      const result = {...record,modelReceipts:options.modelReceipts(),withdrawal}
      writeWithdrawalReport(evidence,result)
      return result
    }
    report(evidence,record)
    return record
  } catch (error) {
    console.error('群答实演失败步骤：'+step)
    for (const [index,page] of browser.contexts().flatMap(context=>context.pages()).entries()) {
      const prefix = options.followupProof ? '连续追问失败现场-' : options.reissueProof ? '代领新规失败现场-' : options.withdrawProof ? '撤回失败现场-' : '群答失败现场-'
      await shot(page,join(options.root,'.run'),prefix+index).catch(()=>{})
    }
    throw error
  } finally {
    await browser.close()
  }
}
