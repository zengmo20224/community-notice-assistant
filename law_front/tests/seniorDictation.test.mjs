import test from 'node:test'
import assert from 'node:assert/strict'
import { Mp3Encoder } from '@breezystack/lamejs'
import { dictationScope, encodeSpeech, speechRate, maxSpeechSamples, transcribeRecording } from '../src/community/seniorDictation.mjs'

const notice = { id: 17, version: 2, sources_signature: 'e'.repeat(64) }

test('scopes requests to one published notice and source fingerprint', () => {
  assert.deepEqual(dictationScope(notice), { id: '17', version: '2', signature: 'e'.repeat(64) })
  for (const update of [
    { id: '../other' }, { id: null }, { version: 0 }, { sources_signature: '' }, { sources_signature: 'e'.repeat(65) },
  ]) assert.equal(dictationScope({ ...notice, ...update }), null)
})

test('encodes bounded 16 kHz mono MPEG-2 Layer III at 48 kbps', async () => {
  const samples = Float32Array.from({ length: speechRate }, (_, i) => 0.4 * Math.sin(2 * Math.PI * 250 * i / speechRate))
  const audio = encodeSpeech(samples, Mp3Encoder)
  assert.equal(audio.type, 'audio/mpeg')
  const bytes = new Uint8Array(await audio.arrayBuffer())
  let frames = 0
  for (let offset = 0; offset < bytes.length;) {
    assert.equal(bytes[offset], 0xff)
    assert.equal(bytes[offset + 1] & 0xfe, 0xf2)
    assert.equal(bytes[offset + 2] & 0xfc, 0x68)
    assert.equal(bytes[offset + 3] & 0xc0, 0xc0)
    const size = 216 + ((bytes[offset + 2] >>> 1) & 1)
    offset += size
    assert.ok(offset <= bytes.length)
    frames++
  }
  assert.ok(frames > 27 && frames < 34)
  assert.throws(() => encodeSpeech(new Float32Array(0), Mp3Encoder), /录音时间/)
  assert.throws(() => encodeSpeech(new Float32Array(maxSpeechSamples + 1), Mp3Encoder), /录音时间/)
})

test('uploads only the scoped MP3 multipart body and returns editable text', async () => {
  const signal = new AbortController().signal
  const result = await transcribeRecording(async (path, options) => {
    assert.equal(path, '/api/notices/17/voice/transcribe')
    assert.equal(options.method, 'POST')
    assert.equal(options.signal, signal)
    assert.deepEqual([...options.body.keys()], ['audio', 'version', 'sources_signature'])
    assert.equal(options.body.get('audio').name, 'recording.mp3')
    assert.equal(options.body.get('audio').type, 'audio/mpeg')
    assert.equal(options.body.get('version'), '2')
    assert.equal(options.body.get('sources_signature'), 'e'.repeat(64))
    return new Response(JSON.stringify({ success: true, data: { text: ' 在哪里办理？ ' } }))
  }, dictationScope(notice), new Blob(['fake'], { type: 'audio/mpeg' }), signal)
  assert.deepEqual(result, { text: '在哪里办理？', auto_submit: false })
})

test('reports stale notice, unavailable service and empty results', async () => {
  const clip = new Blob(['fake'], { type: 'audio/mpeg' })
  const call = (status, payload) => transcribeRecording(
    async () => new Response(JSON.stringify(payload), { status }), dictationScope(notice), clip)
  await assert.rejects(call(409, {}), { status: 409 })
  await assert.rejects(call(503, {}), /快捷问题/)
  await assert.rejects(call(200, { success: true, data: { text: '' } }), /没听清/)
})
