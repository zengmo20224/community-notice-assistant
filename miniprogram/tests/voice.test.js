const assert = require('node:assert/strict')
const { test } = require('node:test')
const { Recorder, Player } = require('../lib/voice')
const { suggestions, questionData, recognizedQuestion } = require('../lib/notices')

test('录音参数、取消及下一次录音的归属', () => {
  let started, stopped, start, stop, fail
  const recorder = new Recorder({
    start(options) { started = options }, stop() { stopped = true },
    onStart(fn) { start = fn }, onStop(fn) { stop = fn }, onError(fn) { fail = fn },
  }, () => {})
  const files = [], states = []
  assert.equal(recorder.start({ state: v => states.push(v), file: path => files.push(path) }), true)
  assert.deepEqual(started, { duration: 30000, numberOfChannels: 1, sampleRate: 16000, format: 'mp3', encodeBitRate: 48000 })
  recorder.finish(true)
  assert.equal(recorder.start({}), false)
  start()
  assert.equal(stopped, true)
  stop({ tempFilePath: '/discarded.mp3' })
  assert.deepEqual(files, [])
  recorder.start({ state: v => states.push(v), file: path => files.push(path) })
  start()
  stop({ tempFilePath: '/kept.mp3' })
  assert.deepEqual(files, ['/kept.mp3'])
  assert.deepEqual(states, ['starting', 'stopping', 'idle', 'starting', 'recording', 'idle'])
  assert.equal(typeof fail, 'function')
})

test('逐段播放并清理音频，停止后忽略迟到结果', async () => {
  let ended, nextResolve
  const removed = [], played = [], requested = []
  const player = new Player({
    fetch(part) { requested.push(part); return part === 0 ? Promise.resolve({ audio_base64: 'abc', next_part: 1 }) : new Promise(resolve => { nextResolve = resolve }) },
    write: async () => '/chunk.mp3',
    remove: path => removed.push(path),
    audio() {
      return { onEnded(fn) { ended = fn }, onError() {}, play() { played.push(this.src) }, destroy() {} }
    },
    state() {},
  })
  await player.play()
  assert.deepEqual(played, ['/chunk.mp3'])
  await (ended(), Promise.resolve())
  assert.deepEqual(requested, [0, 1])
  assert.deepEqual(removed, ['/chunk.mp3'])
  player.stop()
  nextResolve({ audio_base64: 'late', next_part: null })
  await Promise.resolve()
  assert.equal(played.length, 1)
})

test('公开建议问题保留适用条件并过滤其他版本', () => {
  const notice = { version: 2, sources_signature: 'sig' }
  const rows = [{ id: 3, version: 2, standard_question: '在哪里办？', building: '3栋', target_date: '2026-12-05' }, { id: 4, version: 1, standard_question: '旧问题' }]
  assert.deepEqual(suggestions(notice, rows), [rows[0]])
  assert.deepEqual(questionData(notice, ' 在哪里办？ ', '3栋', '2026-12-05'), {
    question: '在哪里办？', building: '3栋', target_date: '2026-12-05', version: 2, sources_signature: 'sig',
  })
})

test('只将识别结果句末的中文句号改为问号', () => {
  assert.equal(recognizedQuestion(' 一次可以带几本书。 '), '一次可以带几本书？')
  assert.equal(recognizedQuestion('12月5日不行。12月6日能带3本吗。'), '12月5日不行。12月6日能带3本吗？')
  assert.equal(recognizedQuestion('版本2.5可以吗？'), '版本2.5可以吗？')
})

test('撤销期间迟到的文件保存结果也会删除', async () => {
  let finishWrite, finishAbort = 0
  const removed = [], states = []
  const player = new Player({
    fetch: async (_, register) => {
      register(() => { finishAbort++ })
      return { audio_base64: 'abc', next_part: null }
    },
    write: () => new Promise(resolve => { finishWrite = resolve }),
    remove: path => removed.push(path),
    state: state => states.push(state),
  })
  const pending = player.play()
  await new Promise(resolve => setImmediate(resolve))
  player.stop()
  finishWrite('/cancelled.mp3')
  await pending
  assert.deepEqual(removed, ['/cancelled.mp3'])
  assert.deepEqual(states, ['idle', 'loading', 'idle'])
  assert.equal(finishAbort, 0)
})

test('无效的分段序号提示错误并避免播放', async () => {
  const states = []
  const player = new Player({
    fetch: async () => ({ audio_base64: 'abc', next_part: 3 }),
    state: (state, error) => states.push([state, error]),
  })
  await player.play()
  assert.deepEqual(states.at(-1), ['error', '无效的语音片段'])
})

test('发布时间在社区午夜前后按东八区显示日历日', () => {
  const { publishedDate } = require('../lib/notices')
  assert.equal(publishedDate('2026-11-20T15:59:59.999999+00:00'), '2026-11-20')
  assert.equal(publishedDate('2026-11-20T16:00:00.000000+00:00'), '2026-11-21')
  assert.equal(publishedDate('2026-12-31T16:00:00Z'), '2027-01-01')
  assert.equal(publishedDate('2026-11-21T00:01:00+08:00'), '2026-11-21')
  assert.equal(publishedDate('2026-11-20 23:30:00'), '2026-11-20')
  assert.equal(publishedDate('2026-11-20'), '2026-11-20')
  assert.equal(publishedDate(null), '')
})

test('内存播放跳过文件代理，只有当前片段解码后才播放', async () => {
  const { createMemoryAudio } = require('../lib/voice')
  let decode, source
  const states = [], calls = []
  const api = {
    base64ToArrayBuffer(value) { calls.push(value); return new ArrayBuffer(1) },
    createWebAudioContext() {
      return {
        state: 'running', destination: {},
        decodeAudioData(_, resolve) { decode = resolve },
        createBufferSource() {
          source = {
            connect() {}, start() { calls.push('start') },
            stop() { calls.push('stop') }, disconnect() {},
          }
          return source
        },
        async close() { calls.push('close') },
      }
    },
  }
  const player = new Player({
    fetch: async () => ({ audio_base64: 'mp3', next_part: null }),
    memoryAudio: () => createMemoryAudio(api),
    write() { throw new Error('must bypass file') },
    state: value => states.push(value),
  })
  const pending = player.play()
  await new Promise(resolve => setImmediate(resolve))
  player.stop()
  decode({})
  await pending
  assert.deepEqual(calls, ['mp3', 'close'])

  const active = player.play()
  await new Promise(resolve => setImmediate(resolve))
  decode({})
  await active
  assert.equal(states.at(-1), 'playing')
  source.onended()
  assert.equal(states.at(-1), 'idle')
  assert.deepEqual(calls, ['mp3', 'close', 'mp3', 'start', 'stop', 'close'])
})

test('内存播放不兼容时以同一音频片段回退到普通播放器', async () => {
  const { createMemoryAudio } = require('../lib/voice')
  const calls = []
  const player = new Player({
    async fetch() { calls.push('fetch'); return { audio_base64: 'mp3', next_part: null } },
    memoryAudio: () => createMemoryAudio({
      base64ToArrayBuffer() { return new ArrayBuffer(1) },
      createWebAudioContext() {
        return {
          decodeAudioData(_, resolve, reject) { reject() },
          async close() { calls.push('close') },
        }
      },
    }),
    async write(value) { calls.push(value); return '/fallback.mp3' },
    audio: () => ({ onEnded() {}, onError() {}, play() { calls.push(this.src) } }),
    state() {},
  })
  await player.play()
  assert.deepEqual(calls, ['fetch', 'close', 'mp3', '/fallback.mp3'])
})
