import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'

export async function runHelp(base, users) {
  const noticeId = 6
  const origin = base.replace(/\/$/, '')
  async function call(path, { token, method = 'GET', data, status = 200 } = {}) {
    const headers = {}
    if (token) headers.Authorization = token.startsWith('Bearer ') ? token : 'Bearer ' + token
    if (data) headers['Content-Type'] = 'application/json'
    const response = await fetch(origin + '/api' + path, {
      method, headers, body: data ? JSON.stringify(data) : undefined,
    })
    const payload = await response.json()
    assert.equal(response.status, status, path + ' ' + (payload.message || ''))
    if (status < 400) assert.equal(payload.success, true, path)
    return payload.data
  }
  const inbox = token => call('/me/help', { token })
  const queue = () => call('/staff/help', { token: users.staff })
  const submit = (data, status) => call('/me/help/' + noticeId, { token: users.senior, method: 'POST', data, status })
  const action = (id, operation, data, status) => call('/staff/help/' + id + '/' + operation, {
    token: users.staff, method: 'POST', data, status,
  })
  await call('/me/help', { status: 401 })
  await call('/me/help/options/' + noticeId, { status: 401 })
  await call('/me/help/' + noticeId, {
    method: 'POST', data: { id: randomUUID(), recipient: 'staff', question: '' }, status: 401,
  })
  await call('/staff/help', { token: users.other, status: 403 })

  const options = await call('/me/help/options/' + noticeId, { token: users.senior })
  assert.equal(Number(options.family.id), Number(users.familyId))
  assert.equal(options.callbackAvailable, true)

  const familyMessage = {
    id: randomUUID(), recipient: 'family', familyId: users.familyId, question: '请帮我看看办理材料。', callback: false,
  }
  await submit({ ...familyMessage, familyId: users.otherId }, 409)
  await submit(familyMessage)
  await submit(familyMessage)
  const familyInbox = await inbox(users.family)
  const received = familyInbox.filter(row => row.id === familyMessage.id)
  assert.equal(received.length, 1)
  assert.equal(received[0].direction, 'received')
  assert.equal(received[0].question, familyMessage.question)
  assert.equal(received[0].read_at, null)
  assert.equal((await inbox(users.other)).some(row => row.id === familyMessage.id), false)
  assert.equal((await queue()).some(row => row.id === familyMessage.id), false)
  await call('/me/help/' + familyMessage.id + '/read', { token: users.family, method: 'POST' })
  assert.ok((await inbox(users.senior)).find(row => row.id === familyMessage.id).read_at)

  const staffMessage = { id: randomUUID(), recipient: 'staff', question: '请问需要带哪些材料？', callback: true }
  await submit(staffMessage)
  let staffRow = (await queue()).find(row => row.id === staffMessage.id)
  assert.equal(staffRow.state, 'pending')
  assert.equal(staffRow.callback_phone, null)
  await action(staffMessage.id, 'complete', undefined, 409)
  await action(staffMessage.id, 'claim')
  staffRow = (await queue()).find(row => row.id === staffMessage.id)
  assert.equal(staffRow.state, 'claimed')
  assert.ok(staffRow.callback_phone)
  const reply = '您好，请携带公告列出的材料，到社区服务站办理。'
  await action(staffMessage.id, 'reply', { body: reply })
  await action(staffMessage.id, 'complete')
  const result = (await inbox(users.senior)).find(row => row.id === staffMessage.id)
  assert.equal(result.state, 'completed')
  assert.equal(result.reply, reply)
  assert.equal(result.read_at, null)
  assert.equal((await inbox(users.family)).some(row => row.id === staffMessage.id), false)
  await call('/me/help/' + staffMessage.id + '/speech', { token: users.family, method: 'POST', status: 404 })
  await call('/me/help/' + staffMessage.id + '/read', { token: users.senior, method: 'POST' })
  assert.ok((await inbox(users.senior)).find(row => row.id === staffMessage.id).read_at)

  const faqForm = {
    version: staffRow.notice_version, signature: staffRow.sources_signature,
    question: '到哪里办理？', answer: '请到公告注明的社区服务点办理。',
  }
  const published = await call('/staff/help/faq/' + noticeId, { token: users.staff, method: 'POST', data: faqForm })
  const faq = published.find(row => row.answer === faqForm.answer && row.question === faqForm.question)
  assert.ok(faq)
  const publicFaq = await call('/notices/' + noticeId + '/help-faq')
  const entry = publicFaq.find(row => row.id === faq.id)
  assert.equal(entry.answer, faqForm.answer)
  assert.deepEqual(Object.keys(entry).sort(), ['answer', 'id', 'published_at', 'question'])
  const originalClarifications = await call('/notices/' + noticeId + '/clarifications')
  assert.equal(originalClarifications.some(row => row.answer === faqForm.answer), false)
  await call('/staff/help/faq/' + noticeId + '/' + faq.id, { token: users.staff, method: 'DELETE' })
  assert.equal((await call('/notices/' + noticeId + '/help-faq')).some(row => row.id === faq.id), false)
}
