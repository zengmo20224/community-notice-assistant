import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { createHash, randomBytes } from 'node:crypto'
import { createReadStream, existsSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join, resolve } from 'node:path'
import { setTimeout as delay } from 'node:timers/promises'
import { parseArgs } from 'node:util'
import { chromium } from '@playwright/test'
import { call, healthFixture, withIsolatedApp } from './change-journey-instance.mjs'
import { checkManualFollow, screenshotCheckpoints, screenshotFamily, screenshotResident } from './change-journey-browser.mjs'
import { checkMiniChange } from './check-mini-change.mjs'

const root = join(import.meta.dirname, '..')
const resources = join(root, 'server-spring/src/main/resources')
const FOLLOWS = '/api/me/family-follows'
const STAFF = '/api/staff/notices'
const NOTICE = '/api/notices/6'
const EAST = '请从东门进入'
const NORTH = '请从北门进入'
const ITEM = '长者体检'
const THREE = '3号楼'
const FOUR = '4号楼'
const DAY = 86_400_000

const dateString = value => new Date(value).toISOString().slice(0, 10)
const field = (entry, key) => entry.current.rows.find(row => row.field === key)?.value || ''
const selection = ({ noticeId, building, revision }) => ({ noticeId, building, revision })
const relay = (base, token, entry) => call(base, FOLLOWS + '/relay', selection(entry), token)

async function statusSnapshot(base, token) {
  return Object.fromEntries((await call(base, FOLLOWS, undefined, token)).map(row => [row.building, row]))
}

async function verifyInitialFollows(browser, base, family, other, evidence) {
  await call(base, FOLLOWS, undefined, undefined, 401)
  const before = {}
  for (const building of [THREE, FOUR]) {
    const follow = await call(base, FOLLOWS, { noticeId: 6, building }, family)
    assert.ok(follow.status === 'pending' && field(follow, 'place').includes(EAST), building + ' 应待转告原东门')
    const acknowledged = await relay(base, family, follow)
    assert.equal(acknowledged.status, 'relayed', building + ' 应已转告')
    assert.equal((await relay(base, family, follow)).relayedAt, acknowledged.relayedAt, '重复转告确认必须幂等')
    await call(base, FOLLOWS + '/relay', selection(follow), other, 404)
    before[building] = { status: acknowledged.status, place: field(acknowledged, 'place') }
  }
  assert.deepEqual(await statusSnapshot(base, other), {}, '其他账号不可看到关注项')
  await checkManualFollow(browser, base, other, evidence)
  assert.deepEqual(await statusSnapshot(base, other), {}, '取消第三账户测试项后须保持空列表')
  return before
}

async function createCorrection(base, staff, dates) {
  const { today, tomorrow, nextDay, rescheduled } = dates
  const paragraphs = [
    '自' + today + '起，' + THREE + '长者体检登记' + NORTH + '。服务中心一楼大厅不变。',
    '自' + today + '起，' + THREE + ITEM + '暂停办理。',
    '自' + tomorrow + '起，' + THREE + ITEM + '恢复办理。',
    '自' + nextDay + '起，' + THREE + ITEM + '改期至' + rescheduled + '。',
  ]
  const form = {
    parent_notice_id: 6, parent_version: 2, category: '健康服务', audience: '长者', topic: '健康体检',
    title: '【演示】3号楼体检入口及办理状态更正', body: paragraphs.join('\n\n'),
    rules: [{ building: THREE, field: 'place', value: NORTH, paragraph: 1, effective_from: today }],
  }
  const draft = await call(base, STAFF, form, staff, 201)
  const endpoint = STAFF + '/' + draft.id
  const expected = { expected_revision: draft.revision }
  await call(base, endpoint + '/publish', expected, staff, 409)
  const preview = await call(base, endpoint + '/impact-preview', expected, staff)
  assert.deepEqual(preview.affected_buildings, [THREE], '影响预演必须只标记 3 号楼')
  assert.ok(preview.scenarios.every(row => row.building === THREE || !row.affected), '预演不得影响其他楼栋')
  const source = await call(base, endpoint + '/publish', { ...expected, impact_preview_token: preview.token }, staff)
  return { source, paragraphs, preview }
}

async function publishStatus(base, staff, correction, index, date, status, newDate) {
  const { source, paragraphs } = correction
  const endpoint = STAFF + '/6/service-status'
  const request = {
    source_notice_id: source.id, source_version: source.published_version, paragraph: index,
    item: ITEM, building: THREE, status, effective_from: date, evidence: paragraphs[index - 1],
    ...(newDate && { rescheduled_to: newDate }),
  }
  const preview = await call(base, endpoint + '/preview', request, staff)
  assert.equal(preview.after.status, status, status + ' 预演结论错误')
  const result = await call(base, endpoint + '/publish', { ...request, preview_token: preview.preview_token }, staff)
  assert.equal(result.status, status, status + ' 发布结果错误')
}

function verifyUnchangedRequirements(checkpoints, building) {
  for (const [key, paragraph, fragments] of [
    ['time', 3, ['10:30']],
    ['materials', 5, ['身份证原件', '体检登记表', '补领']],
  ]) {
    const point = checkpoints[key]
    const text = point.current?.display_value || point.current?.value || ''
    const citation = point.current?.citation
    assert.ok(point.status === 'confirmed' && fragments.every(fragment => text.includes(fragment)),
      building + ' 须保留已核准的原通知 ' + key + ' 条款')
    assert.deepEqual([citation?.notice_id, citation?.version, citation?.paragraph], [6, 2, paragraph],
      building + ' 的 ' + key + ' 条款须引用 6/v2 第 ' + paragraph + ' 段')
  }
}

async function verifyCorrection(base, family, today, correction) {
  const changed = await statusSnapshot(base, family)
  assert.ok(changed[THREE].status === 'relay_again' && field(changed[THREE], 'place').includes(NORTH), '3 号楼须因改北门待重新转告')
  assert.ok(changed[FOUR].status === 'relayed' && field(changed[FOUR], 'place').includes(EAST), '4 号楼须保留东门和已转告')
  assert.ok(Object.values(changed).every(row =>
    ['身份证原件', '体检登记表'].every(fragment => field(row, 'materials').includes(fragment))), '改入口后须保留正式材料要求')
  const guide = async building => {
    const params = new URLSearchParams({ building, date: today, intent: 'overview' })
    const result = await call(base, NOTICE + '/guide?' + params)
    return Object.fromEntries(result.check_points.map(item => [item.field, item]))
  }
  const [checkpoints, fourth] = await Promise.all([guide(THREE), guide(FOUR)])
  verifyUnchangedRequirements(checkpoints, THREE)
  verifyUnchangedRequirements(fourth, FOUR)
  assert.ok(checkpoints.place.status === 'changed' && checkpoints.materials.status === 'confirmed',
    '居民行动清单应分别标出地点变更、材料仍适用')
  assert.ok(Object.values(fourth).every(item => item.status !== 'changed'), '4 号楼行动清单不得误报')
  assert.equal(checkpoints.place.current.citation.notice_id, correction.source.id, '北门引用应指向正式更正')
  assert.equal(checkpoints.materials.current.citation.notice_id, 6, '材料应引用原长通知')
  return { changed, checkpoints }
}

async function verifyPause(base, family, today, correction) {
  const paused = await statusSnapshot(base, family)
  const rows = paused[THREE].current.rows
  assert.ok(paused[THREE].status === 'relay_again' && paused[THREE].current.schedule_restricted, '暂停应重新待转告')
  assert.ok(rows.every(row => !['time', 'place'].includes(row.field)), '暂停阶段仍暴露旧时间或旧地点')
  assert.ok(paused[FOUR].status === 'relayed' && field(paused[FOUR], 'place').includes(EAST), '4 号楼须保持正常安排')
  const upcoming = paused[THREE].serviceStatuses[0].upcoming
  assert.deepEqual(upcoming.map(row => row.status), ['resumed', 'rescheduled'], '未来恢复和改期均须展示')
  const current = await call(base, NOTICE)
  const answer = await call(base, NOTICE + '/questions', {
    building: THREE, target_date: today, question: '3号楼长者体检还能去吗？',
    version: current.version, sources_signature: current.sources_signature,
  })
  assert.ok(answer.status === 'answered' && answer.basis === 'service_status', '居民问题须由正式状态直接答复')
  assert.ok(answer.answer.includes('暂停') && !answer.answer.includes('门'), '暂停答复不应指引仍到原门办理')
  const citation = answer.citations[0]
  assert.deepEqual([citation.notice_id, citation.paragraph], [correction.source.id, 2], '暂停必须引用正式更正第 2 段')
  return { paused, rows, upcoming, answer, citation }
}

async function runJourney(base, passwords, workspace, evidence, residentProof) {
  const time = Date.now() + 8 * 3600_000
  const dates = {
    today: dateString(time), tomorrow: dateString(time + DAY), nextDay: dateString(time + 2 * DAY),
    rescheduled: dateString(Math.max(Date.UTC(2026, 11, 10), time + 4 * DAY)),
  }
  const original = await call(base, NOTICE)
  assert.ok(original.version === 2 && original.body === healthFixture(resources).body &&
    original.paragraphs.length === 7 && original.rules.length === 0, '演示须使用原版七段 6/v2 通知及空楼栋规则')
  const login = async username => (await call(base, '/api/auth/login', { username, password: passwords[username] })).access_token
  const staff = await login('journey-staff')
  const family = await login('journey-family')
  const other = await login('journey-other-family')
  const browser = await chromium.launch({ channel: 'chrome' })
  try {
    const before = await verifyInitialFollows(browser, base, family, other, evidence)
    const correction = await createCorrection(base, staff, dates)
    const { changed, checkpoints } = await verifyCorrection(base, family, dates.today, correction)
    await screenshotFamily(browser, base, family, evidence, '入口更正')
    await screenshotCheckpoints(browser, base, evidence)
    await relay(base, family, changed[THREE])
    await publishStatus(base, staff, correction, 2, dates.today, 'paused')
    await publishStatus(base, staff, correction, 3, dates.tomorrow, 'resumed')
    await publishStatus(base, staff, correction, 4, dates.nextDay, 'rescheduled', dates.rescheduled)
    if (residentProof) await checkMiniChange({ base, workspace, evidence, root })
    const { paused, rows, upcoming, answer, citation } = await verifyPause(base, family, dates.today, correction)
    await screenshotResident(browser, base, evidence, citation)
    await screenshotFamily(browser, base, family, evidence, '暂停与后续')
    return {
      '日期': dates.today, '底座': '芋道 Spring Boot / 独立 MySQL / 真实 Chrome', '正式原通知': '6/v2',
      '原版段落数': original.paragraphs.length, '首次转告': before, '手填楼栋并取消关注': true,
      '预演受影响楼栋': correction.preview.affected_buildings, '更正编号': correction.source.id,
      '入口更正': Object.fromEntries(Object.entries(changed).map(([building, row]) =>
        [building, { '状态': row.status, '地点': field(row, 'place'), '材料': field(row, 'materials') }])),
      '两栋原文依据': { '最晚到场': '6/v2 第3段，10:30', '体检材料': '6/v2 第5段，身份证原件、体检登记表、遗失时补领' },
      '居民行动清单': Object.fromEntries(Object.entries(checkpoints).map(([key, value]) =>
        [key, { '状态': value.status, '依据': value.current?.citation.notice_id ?? null }])),
      '暂停': {
        [THREE]: {
          '状态': paused[THREE].status, '字段': rows.map(row => row.field), '正式状态': paused[THREE].serviceStatuses[0].status,
          '未来状态': upcoming.map(row => ({ '状态': row.status, '生效': row.effective_from, '新日期': row.rescheduled_to ?? null })),
        },
        [FOUR]: { '状态': paused[FOUR].status, '地点': field(paused[FOUR], 'place') },
      },
      '居民答复': answer.answer, '暂停依据': citation, '小程序编译页联调': residentProof,
    }
  } finally {
    await browser.close()
  }
}

async function main() {
  const { values: options } = parseArgs({ options: {
    'private-reply-proof': {type:'boolean'}, 'group-reply-proof': {type:'boolean'}, 'withdraw-proof': {type:'boolean'}, 'reissue-proof': {type:'boolean'}, 'followup-proof': {type:'boolean'},
    'ask-proof': {type:'boolean'}, 'playback-proof': {type:'boolean'}, 'live-brief-audit': {type:'boolean'}, 'resident-flow': { type:'boolean', default:false }, jar: { type: 'string' }, evidence: { type: 'string' }, 'resident-proof': { type: 'boolean', default: false },
    'native-handoff-seconds': {type:'string'},
  } })
  const privateReplyProof = options['private-reply-proof']
  const withdrawProof = options['withdraw-proof']
  const reissueProof = options['reissue-proof']
  const followupProof = options['followup-proof']
  const handoffSeconds = Number(options['native-handoff-seconds'] ?? 0)
  assert.ok(Number.isInteger(handoffSeconds) && handoffSeconds>=0 && handoffSeconds<=900 && (!handoffSeconds || followupProof),
    '仅连续追问联调支持保留原生模拟器验证实例，最长 900 秒')
  assert.ok([withdrawProof, reissueProof, followupProof, options['group-reply-proof']].filter(Boolean).length <= 1, '群答、撤回、重拟和连续追问实演须分别运行')
  const groupReplyProof = options['group-reply-proof'] || withdrawProof || reissueProof || followupProof
  assert.ok(!groupReplyProof || !['private-reply-proof','ask-proof','playback-proof','live-brief-audit','resident-flow','resident-proof'].some(name => options[name]), '群答实演须单独运行')
  assert.ok(!privateReplyProof || !['ask-proof','playback-proof','live-brief-audit','resident-flow','resident-proof'].some(name => options[name]), '私信演练须单独运行')
  const db = Object.fromEntries(['COMMUNITY_DB_URL', 'COMMUNITY_DB_USER', 'COMMUNITY_DB_PASSWORD']
    .map(key => [key, process.env[key]]))
  const schema = /^jdbc:mysql:\/\/127\.0\.0\.1:13316\/(raglex_demo_[a-f0-9]{32})\?.+$/.exec(db.COMMUNITY_DB_URL)?.[1]
  assert.ok(schema && db.COMMUNITY_DB_USER && db.COMMUNITY_DB_PASSWORD, '请通过 verify-change-journey.ps1 创建专用演示库')
  assert.ok(options.jar && options.evidence, '请提供芋道 JAR 和证据目录')
  const jar = resolve(options.jar)
  const evidence = resolve(options.evidence)
  const workspace = mkdtempSync(join(tmpdir(), 'raglex-change-journey-'))
  const cancellation = new AbortController()
  const onInterrupt = () => cancellation.abort(new Error('三期业务联调已中断'))
  process.on('SIGINT', onInterrupt)
  process.on('SIGTERM', onInterrupt)
  try {
    mkdirSync(evidence, { recursive: true })
    const accounts = groupReplyProof ? ['staff','resident-a','resident-b','resident-c'] : options['playback-proof'] ? ['staff','first','old','mistake','inflight'] : (options['resident-flow'] || options['ask-proof'] || privateReplyProof) ? ['staff','senior','family','other','stranger'] : ['journey-staff', 'journey-family', 'journey-other-family']
    const passwords = Object.fromEntries(accounts
      .map(user => [user, randomBytes(24).toString('base64url')]))
    const result = await withIsolatedApp({ workspace, jar, resources, passwords, db, signal: cancellation.signal, historicalError:options['playback-proof'], liveBriefAudit:options['live-brief-audit'], askProof:options['ask-proof'] || groupReplyProof, privateReplyProof }, async (base, diagnostics) => {
      if (options['playback-proof'] || options['live-brief-audit']) {
        const {runPlaybackProof,runLiveBriefAudit} = await import('./playback-proof.mjs')
        const scenario = {base, passwords, workspace, evidence, root, fixture:healthFixture(resources)}
        return options['live-brief-audit'] ? runLiveBriefAudit(scenario) : runPlaybackProof(scenario)
      }
      if (!options['resident-flow'] && !options['ask-proof'] && !privateReplyProof && !groupReplyProof) return runJourney(base, passwords, workspace, evidence, options['resident-proof'])
      const users = {oldNoticeId:8}
      for (const [index, name] of accounts.entries()) {
        users[name] = (await call(base,'/api/auth/login',{username:name,password:passwords[name]})).access_token
        users[name+'Id'] = index+1
      }
      if (groupReplyProof) {
        const {runGroupReplyProof} = await import('./group-reply-proof.mjs')
        const result = await runGroupReplyProof({base,workspace,evidence,root,fixture:healthFixture(resources),withdrawProof,reissueProof,followupProof,...diagnostics},users)
        if (handoffSeconds) await holdForNative({base,workspace,password:passwords['resident-c'],seconds:handoffSeconds,signal:cancellation.signal})
        return result
      }
      const {runContacts} = await import('./resident-flow-contacts.mjs')
      const {runHelp} = await import('./resident-flow-help.mjs')
      const {runListening} = await import('./resident-flow-listening.mjs')
      await runContacts(base,users)
      if (privateReplyProof) {
        const {runPrivateReplyProof} = await import('./private-reply-proof.mjs')
        return runPrivateReplyProof({base,workspace,evidence,root,fixture:healthFixture(resources),...diagnostics},users)
      }
      if (options['ask-proof']) {
        const {runAskProof} = await import('./ask-proof.mjs')
        return runAskProof({base,workspace,evidence,root,fixture:healthFixture(resources),...diagnostics},users)
      }
      await runHelp(base,users)
      const browser = await chromium.launch({channel:'msedge'})
      try {
        const page = await browser.newPage({viewport:{width:420,height:870},deviceScaleFactor:1})
        await page.addInitScript(token => localStorage.setItem('access_token',token), users.senior)
        await page.goto(base + '/me/help')
        await page.getByText('您好，请携带公告列出的材料，到社区服务站办理。',{exact:false}).waitFor()
        await page.screenshot({path:join(evidence,'居民站内回复.png'),fullPage:true})
      } finally {
        await browser.close()
      }
      await runListening(base,users)
      return {date:new Date().toISOString(),database:'MySQL',notice:'6/v2',contacts:'passed',help:'passed',listening:'passed',cloudCalls:0}
    })
    const hash = createHash('sha256')
    for await (const chunk of createReadStream(join(workspace, 'community.jar'))) hash.update(chunk)
    if (followupProof) {
      const {writeFollowupReport} = await import('./followup-proof.mjs')
      writeFollowupReport(evidence,result)
    }
    writeFileSync(join(evidence, '联调结果.json'), JSON.stringify({ ...result, '芋道 JAR SHA-256': hash.digest('hex') }, null, 2) + '\n')
  } finally {
    try {
      execFileSync('mysql.exe', ['--host=127.0.0.1', '--port=13316', '--protocol=TCP', '--user=' + db.COMMUNITY_DB_USER], {
        input: 'DROP DATABASE IF EXISTS ' + schema + ';\n',
        env: { ...process.env, MYSQL_PWD: db.COMMUNITY_DB_PASSWORD }, windowsHide: true,
      })
    } finally {
      try {
        rmSync(workspace, { recursive: true, force: true, maxRetries: 3 })
      } finally {
        process.off('SIGINT', onInterrupt)
        process.off('SIGTERM', onInterrupt)
      }
    }
  }
  cancellation.signal.throwIfAborted()
  console.log('业务联调通过，证据位于 ' + evidence)
}

async function holdForNative({base,workspace,password,seconds,signal}) {
  const path = join(workspace,'native-handoff.json')
  const done = join(workspace,'native-handoff.done')
  writeFileSync(path,JSON.stringify({base,username:'resident-c',password}),{mode:0o600})
  console.log('原生模拟器隔离测试入口（临时文件） ' + path)
  const end = Date.now()+seconds*1000
  while (!existsSync(done) && Date.now()<end) await delay(500,undefined,{signal})
}

await main()
