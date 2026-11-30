const assert = require('node:assert/strict')
const test = require('node:test')
const { getQueue, complete, start, getCorrectionSpeech } = require('../lib/listening')

test('guest reads change-specific local progress and can replay the queue intentionally', async () => {
  const requests = []
  const storage = new Map()
  let token = null
  global.getApp = () => ({ familyAccessToken: token })
  global.wx = {
    getStorageSync: key => storage.get(key),
    setStorageSync: (key, value) => { storage.set(key, value) },
    request(options) {
      requests.push(options)
      options.success({ statusCode: 200, data: { success: true, data: [] } })
      return { abort() {} }
    }
  }
  const item = {
    item_id: '7:2:8:1::0', receipt_key: '8:1:', base_receipt_key: '7:2:', token: 'signed-correction',
    playback_key: 'ordinary-notice'
  }
  await getQueue('')
  assert.equal(requests[0].method, 'GET')
  await complete(item)
  await complete(item)
  const local = storage.get('community-listening-receipts-v1')
  assert.deepEqual(local, ['8:1:', '7:2:'])
  await start(item, 'actual-clip')
  await getQueue('4号楼')
  assert.equal(requests[1].method, 'POST')
  assert.deepEqual(requests[1].data, { building: '4号楼', receipts: local, started: ['ordinary-notice'] })
  await getQueue('', undefined, { includeCompleted: true })
  assert.equal(requests[2].method, 'GET')
  await getCorrectionSpeech(item)
  assert.equal(requests[3].data.token, 'signed-correction')

  token = 'private-account'
  await getQueue('')
  assert.equal(requests[4].header.Authorization, 'Bearer private-account')
  await complete({ ...item, private_queue: true })
  assert.match(requests[5].url, /api\/me\/listening\/complete$/)
  assert.equal(requests[5].data.item_id, item.item_id)
  await start({ ...item, private_queue:true }, 'actual-clip', token)
  assert.match(requests[6].url, /api\/me\/listening\/start$/)
  assert.equal(requests[6].data.speech_token, 'actual-clip')
  token = null
  await assert.rejects(complete({ ...item, private_queue: true }), /登录/)
  assert.deepEqual(local, ['8:1:', '7:2:'])
})
