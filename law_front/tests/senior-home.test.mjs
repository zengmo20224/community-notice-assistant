import test from 'node:test'
import assert from 'node:assert/strict'
import { listeningService, offlineChinesePlayback, nextNotice } from '../src/community/seniorHomeListening.mjs'

const normal = { item_id: 'old', notice_id: 10, version: 1, speech_mode: 'normal', token: 'queue', receipt_key: 'r' }
const changed = { ...normal, item_id: 'new', speech_mode: 'changes', token: 'changed' }
const brief = { id: 10, version: 1, status: 'approved', speech_text: '办理时间为周一。', speech_token: 'full' }

function setup(rows = [normal], response = brief) {
  const calls = []
  const starts = []
  const receipts = []
  const service = listeningService(async (path, options) => {
    calls.push({ path, ...options })
    if (path.includes('/queue')) return rows
    if (path.endsWith('/senior-brief') || path.endsWith('/speech')) return response
    if (path.includes('brief-start')) return { playback_key: 'start' }
    return {}
  }, {
    queueData: building => ({ building, receipts: ['heard'], started: ['partial'] }),
    markStarted: value => starts.push(value),
    markCompleted: value => receipts.push(value),
  })
  return { service, calls, starts, receipts }
}

test('guest preparation uses the existing device history before requesting signed text', async () => {
  const { service, calls } = setup()
  const result = await service.prepare(normal, '', false)
  assert.equal(result.token, brief.speech_token)
  assert.equal('text' in result, false)
  assert.deepEqual(calls.map(call => call.path), ['/api/listening/queue', '/api/notices/10/senior-brief'])
  assert.deepEqual(calls[0].data, { building: '', receipts: ['heard'], started: ['partial'] })
})

test('a new correction is used before the original, even on replay', async () => {
  const { service, calls } = setup([changed, normal], { speech_text: '最新办理指引。' })
  const result = await service.prepare(normal, 'account', true)
  assert.equal(result.item, changed)
  assert.equal('text' in result, false)
  assert.equal(calls[0].accessToken, 'account')
  assert.deepEqual(calls[1].data, { token: 'changed', allow_current_brief: true })
})

test('full replay requests completed items only after checking the unread queue', async () => {
  const calls = []
  const service = listeningService(async (path, options) => {
    calls.push({ path, ...options })
    return path.endsWith('/senior-brief') ? brief : calls.length === 1 ? [] : [normal]
  }, {})
  await service.prepare(normal, 'account', true)
  assert.match(calls[1].path, /includeCompleted=true&replayFull=true$/)
})

test('normal text requires the matching current notice version', async () => {
  const { service } = setup([normal], { ...brief, version: 2 })
  await assert.rejects(() => service.prepare(normal, '', false), { status: 409 })
})

test('start records do not mark completion and start uses the full brief token', async () => {
  const { service, calls, starts, receipts } = setup()
  const prepared = await service.prepare(normal, '', false)
  await service.start(prepared, '')
  assert.equal(calls.at(-1).data.speech_token, 'full')
  assert.deepEqual(starts, [{ playback_key: 'start' }])
  assert.deepEqual(receipts, [])
  await service.complete(prepared, '')
  assert.deepEqual(receipts, [normal])
})

test('next notice follows server order and skips only manually passed identical items', () => {
  assert.equal(nextNotice([changed, normal], new Set(['old'])), changed)
})

test('a completed notice is retained only if its edition remains public', async () => {
  for (const response of [{ id: 10, version: 1 }, { id: 10, version: 2 }, 404, 410, 503]) {
    const service = listeningService(async (path, { signal }) => {
      assert.equal(path, '/api/notices/10')
      assert.equal(signal, controller.signal)
      if (typeof response === 'number') throw Object.assign(new Error('unavailable'), { status: response })
      return response
    }, {})
    const controller = new AbortController()
    const check = service.keepCompletedNotice(normal, controller.signal)
    if (response === 503) await assert.rejects(check, { status: 503 })
    else assert.equal(await check, response.version === 1)
  }
})

test('offline playback uses local Chinese voice and reports completion only after natural end', () => {
  const spoken = []
  const synth = {
    getVoices: () => [{ lang: 'zh-CN', localService: false }, { lang: 'zh-TW', localService: true }],
    speak: utterance => spoken.push(utterance),
    cancel() {},
  }
  const events = []
  const play = () => offlineChinesePlayback({ speechSynthesis: synth, SpeechSynthesisUtterance: class {
    constructor(text) { this.text = text }
  } }, '第一句。第二句。', {
    start: () => events.push('start'), complete: () => events.push('complete'), error: assert.fail,
  })
  const stop = play()
  assert.equal(spoken[0].voice.lang, 'zh-TW')
  spoken[0].onstart()
  spoken[0].onend()
  stop()
  spoken[1].onend()
  assert.deepEqual(events, ['start'])
  play()
  spoken[2].onstart()
  spoken[2].onend()
  spoken[3].onstart()
  spoken[3].onend()
  assert.deepEqual(events, ['start', 'start', 'complete'])
})


test('playback requests verified MP3 parts for the signed speech notice', async () => {
  const { service, calls } = setup([changed], {
    speech_notice_id: 20, speech_token: 'corrected-full', speech_text: '请以新安排为准。',
  })
  const prepared = await service.prepare(normal, 'resident', false)
  await service.readPart(prepared, 0)
  assert.deepEqual(calls.at(-1), {
    path: '/api/notices/20/voice/synthesize',
    method: 'POST',
    data: { speech_token: 'corrected-full', part: 0, allow_device_fallback: true },
    signal: undefined,
  })
})

test('a guest playback finishing after a correction keeps the outdated item unread', async () => {
  const rows = [normal]
  const { service, receipts } = setup(rows)
  const prepared = await service.prepare(normal, '', false)
  rows.splice(0, 1, changed)
  await assert.rejects(() => service.complete(prepared, ''), { status: 409 })
  assert.deepEqual(receipts, [])
})

test('signed completion stays pinned to the initiating account and canceled jobs make no receipt request', async () => {
  const { service, calls } = setup([changed], { speech_text: '新安排。' })
  const prepared = await service.prepare(changed, 'resident', false)
  const controller = new AbortController()
  controller.abort()
  await service.complete(prepared, 'resident', controller.signal)
  assert.equal(calls.length, 2)
  await service.complete(prepared, 'resident')
  assert.equal(calls.at(-1).path, '/api/me/listening/complete')
  assert.equal(calls.at(-1).accessToken, 'resident')
  assert.deepEqual(calls.at(-1).data, { token: 'changed', item_id: 'new' })
})

test('only successful first-part server device text is paired with the exact speech token', async () => {
  let result = { device_text: '经服务端核验的内容。' }
  const calls = []
  const service = listeningService(async (path, options) => {
    calls.push({ path, ...options })
    if (result instanceof Error) throw result
    return result
  }, {})
  const prepared = { noticeId: 20, token: 'current-signed-token', text: '旧简版' }
  assert.deepEqual(await service.readPart(prepared, 0), {
    device_text: '经服务端核验的内容。', deviceToken: 'current-signed-token',
  })
  assert.equal(calls[0].data.allow_device_fallback, true)
  assert.equal('deviceToken' in (await service.readPart(prepared, 1)), false)
  assert.equal('allow_device_fallback' in calls[1].data, false)
  result = { content_type: 'audio/mpeg', audio_base64: 'A', next_part: null }
  assert.deepEqual(await service.readPart(prepared, 0), result)
  result = Object.assign(new Error('unavailable'), { status: 503 })
  await assert.rejects(() => service.readPart(prepared, 0), { status: 503 })
})

test('an approved brief for an updated version records its precise attempt and keeps the queue receipt', async () => {
  const revised = { ...changed, speech_mode: 'current_arrangement' }
  const { service, calls, receipts } = setup([revised], {
    speech_token: 'version-approved', current_brief: true
  })
  const prepared = await service.prepare(revised, '', false)
  await service.start(prepared, '')
  assert.equal(calls.at(-1).path, '/api/listening/brief-start')
  assert.equal(calls.at(-1).data.speech_token, 'version-approved')
  await service.complete(prepared, '')
  assert.deepEqual(receipts, [revised])
})
