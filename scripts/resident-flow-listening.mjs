import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'

const staffPath = '/api/staff/notices'
const residentPath = '/api/me/listening'
const guestPath = '/api/listening'
const publishedHealthId = 6
const day = offset => new Date(Date.now() + (8 + offset * 24) * 3_600_000).toISOString().slice(0, 10)

async function invoke(base, path, { token, body, method = body ? 'POST' : 'GET', status = 200 } = {}) {
  const headers = { Accept: 'application/json', ...(token && { Authorization: 'Bearer ' + token }) }
  if (body) headers['Content-Type'] = 'application/json'
  const response = await fetch(base + path, {
    headers, method, body: body ? JSON.stringify(body) : undefined, signal: AbortSignal.timeout(12_000)
  })
  const result = await response.json()
  assert.equal(response.status, status, method + ' ' + path + ' ' + (result.message || ''))
  if (status < 400) assert.equal(result.success, true, path)
  return result.data
}

async function publish(base, token, form) {
  const draft = await invoke(base, staffPath, { token, body: form, status: 201 })
  const endpoint = staffPath + '/' + draft.id
  const body = { expected_revision: draft.revision }
  if (form.parent_notice_id) {
    const preview = await invoke(base, endpoint + '/impact-preview', { token, body })
    assert.deepEqual(preview.affected_buildings, ['3号楼'])
    body.impact_preview_token = preview.token
  }
  return invoke(base, endpoint + '/publish', { token, body })
}

export async function runListening(base, users) {
  assert.equal(new URL(base).hostname, '127.0.0.1', '收听演练须使用本机独立实例')
  const guestQueue = building => invoke(base, guestPath + '/queue?building=' + encodeURIComponent(building))
  const speech = item => invoke(base, guestPath + '/speech', { body: { token: item.token } })
  const queue = (token = users.senior, building = '') => invoke(base,
    residentPath + '/queue?' + new URLSearchParams({ building }), { token })
  const recommend = (notice, requestId, token = users.family, status = 200) => invoke(base, residentPath + '/recommend', {
    token, status, body: { elder_id: users.seniorId, notice_id: notice, request_id: requestId }
  })
  const progress = (token = users.family, status = 200) => invoke(base,
    residentPath + '/progress?' + new URLSearchParams({ elder_id: users.seniorId, notice_id: publishedHealthId }),
    { token, status })
  const receipt = (action, item, token, status) => invoke(base, residentPath + '/' + action, {
    token, status, body: { item_id: item.item_id, token: item.token }
  })
  const start = (item, token = users.senior, status = 200) => receipt('start', item, token, status)
  const complete = (item, token = users.senior, status = 200) => receipt('complete', item, token, status)
  const policy = (notice, input, token = users.staff, status = 200) => invoke(base, staffPath + '/' + notice.id + '/listening', {
    token, status, method: 'PUT', body: { version: notice.published_version, ...input }
  })

  assert.ok((await guestQueue('')).some(entry => entry.notice_id === publishedHealthId), '近七天正式通稿可收听')
  if (users.oldNoticeId != null) {
    const initial = await guestQueue('')
    const recentPosition = initial.findIndex(entry => entry.notice_id === publishedHealthId)
    const olderPosition = initial.findIndex(entry => entry.notice_id === users.oldNoticeId)
    assert.ok(olderPosition > recentPosition, '超过七天仍未听的一般通知保留在近期通知之后')
  }

  const requestId = randomUUID()
  const first = await recommend(publishedHealthId, requestId)
  assert.deepEqual(await recommend(publishedHealthId, requestId), first, '原推荐请求可安全重试')
  assert.deepEqual(await recommend(publishedHealthId, randomUUID()), first, '未听完时连续推荐仍只有一项')
  assert.deepEqual(await recommend(publishedHealthId, randomUUID(), users.other), first, '两位家属推荐同一未听通知合并为一条')
  await recommend(publishedHealthId, randomUUID(), users.stranger, 403)
  assert.equal((await progress()).status, 'pending')
  await progress(users.stranger, 403)
  const familyItem = (await queue()).find(entry => entry.notice_id === publishedHealthId)
  assert.equal(familyItem.kind, 'family')
  assert.ok((await queue(users.other)).every(entry => entry.family_pending_id === 0), '其他账号看不到家属推荐')
  await start(familyItem, users.other, 403)
  await complete(familyItem, users.other, 403)
  const brief = await invoke(base, '/api/notices/' + publishedHealthId + '/senior-brief')
  assert.equal(brief.status, 'approved')
  assert.ok(brief.speech_token, '从正式适老简版取得起播凭证')
  const startedBrief = await invoke(base, residentPath + '/brief-start', {
    token: users.senior, body: { notice_id: publishedHealthId, building: '3号楼', speech_token: brief.speech_token }
  })
  assert.equal(startedBrief.version_playback_key, familyItem.playback_key)
  assert.equal(startedBrief.item.item_id, familyItem.item_id)
  assert.equal((await progress()).status, 'pending', '简版起播不能结清家属推荐')

  const correction = await publish(base, users.staff, {
    parent_notice_id: publishedHealthId, parent_version: 2, category: '健康服务',
    title: '【演练】3号楼健康体检临时更正',
    body: '3号楼健康体检登记请从便民通道进入。',
    rules: [{ building: '3号楼', field: 'place', value: '便民通道', paragraph: 1, effective_from: day(0) }]
  })
  const relevant = (await queue()).filter(entry => entry.notice_id === publishedHealthId)
  assert.equal(relevant.length, 1, '更正与同通知家属推荐去重')
  assert.equal(relevant[0].kind, 'correction')
  assert.equal(relevant[0].event_notice_id, correction.id)
  assert.equal(relevant[0].family_pending_id, first.recommendation_id)
  assert.equal(relevant[0].speech_mode, 'changes', '起播后发布同版本更正，应先播变化')
  const unknown = (await guestQueue('')).find(entry => entry.event_notice_id === correction.id)
  assert.match(unknown.scope_notice, /涉及3号楼/)
  assert.ok((await guestQueue('4号楼')).every(entry => entry.event_notice_id !== correction.id), '4号楼不收到无关更正')
  const guestSpeech = await speech(unknown)
  assert.match(guestSpeech.speech_text, /3号楼.*便民通道/)
  assert.ok(guestSpeech.citations.some(ref => ref.notice_id === correction.id))
  assert.ok(guestSpeech.speech_token, '正式更正应给出可合成的语音凭证')

  assert.deepEqual(await start(familyItem), { started: true }, '允许迟到的起播回执记录实际播放过的旧安排')
  await complete(familyItem, users.senior, 409)
  assert.equal((await queue()).find(entry => entry.notice_id === publishedHealthId).family_pending_id,
    first.recommendation_id, '旧队列状态不能提前消费尚未收听的更正')
  const otherBuildingItem = (await queue(users.senior, '4号楼')).find(entry => entry.notice_id === publishedHealthId)
  assert.notEqual(otherBuildingItem.event_notice_id, correction.id, '另一楼栋不应收到更正')
  assert.notEqual(otherBuildingItem.playback_key, relevant[0].playback_key, '两栋楼的同版本起播记录应独立')
  await start(otherBuildingItem)
  await complete(otherBuildingItem)
  assert.equal((await progress()).status, 'pending', '听完其他楼栋安排不能结清本楼栋推荐')

  assert.match((await speech(relevant[0])).speech_text, /便民通道/)
  assert.deepEqual(await start(relevant[0]), { started: true })
  assert.equal((await progress()).status, 'pending', '更正起播后仍需等播完回执')
  await complete(relevant[0])
  await complete(relevant[0])
  const resumed = (await queue()).find(entry => entry.notice_id === publishedHealthId)
  assert.equal(resumed.kind, 'arrangement_resume', '听完变化后补听尚未播完的完整安排')
  assert.equal(resumed.speech_mode, 'current_arrangement')
  assert.notEqual(resumed.receipt_key, relevant[0].receipt_key, '同版本变化与补听使用不同回执')
  assert.equal((await progress()).status, 'pending', '仅播完变化时，家属仍看到待听')
  const resumedSpeech = await speech(resumed)
  assert.match(resumedSpeech.speech_text, /便民通道/)
  assert.match(resumedSpeech.speech_text, /身份证/)
  await start(resumed)
  await complete(resumed)
  await complete(resumed)
  assert.ok((await queue()).every(entry => entry.notice_id !== publishedHealthId))
  assert.equal((await progress()).status, 'heard')
  const repeated = await recommend(publishedHealthId, randomUUID())
  assert.notEqual(repeated.recommendation_id, first.recommendation_id, '听完后再次推荐是独立队列项')
  await complete(relevant[0])
  const repeatItem = (await queue()).find(entry => entry.family_pending_id === repeated.recommendation_id)
  assert.ok(repeatItem, '迟到的旧完成请求不得消费新推荐')
  await start(repeatItem)
  await complete(repeatItem)
  assert.equal((await progress()).status, 'heard')

  const notice = await publish(base, users.staff, {
    title: '【演练】便民活动报名', category: '便民服务', body: '请社区居民查看活动安排。'
  })
  const announced = await policy(notice, {
    priority: true, senior: true, registration_until: day(-1), expires_on: day(0)
  })
  assert.equal(announced.registration_until, day(-1))
  assert.equal((await guestQueue('')).find(entry => entry.notice_id === notice.id).kind, 'priority',
    '停止收听当天和报名截止后仍应提供播报')
  await policy(notice, { priority: true, expires_on: day(-1) }, users.other, 403)
  await policy(notice, { priority: true, expires_on: day(-1) })
  const expired = await invoke(base, '/api/notices/' + notice.id + '/listening-period')
  assert.equal(expired.ended, true)
  assert.equal(expired.expires_on, day(-1))
  assert.ok((await guestQueue('')).every(entry => entry.notice_id !== notice.id), '已过停止收听日期的通知应退出')
  await policy(notice, { priority: true, expires_on: day(1) })
  assert.ok((await guestQueue('')).some(entry => entry.notice_id === notice.id))
  await invoke(base, staffPath + '/' + notice.id + '/withdraw', {
    token: users.staff, body: { expected_revision: notice.revision }
  })
  assert.ok((await guestQueue('')).every(entry => entry.notice_id !== notice.id), '撤回通知应退出队列')
  return { correction: correction.id, policyNotice: notice.id, repeatedRecommendation: repeated.recommendation_id }
}



