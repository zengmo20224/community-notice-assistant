const test = require('node:test')
const assert = require('node:assert/strict')
const { Player } = require('../lib/voice')

test('完整播完最后一段才回执，暂停、失效回调与重复结束不会回执', async () => {
  let finish, count = 0
  const player = new Player({
    fetch: async () => ({audio_base64:'ok', next_part:null}), write: async () => '/part',
    audio: () => ({onEnded(cb){finish=cb},destroy(){},play(){}}), remove(){}, state(){}, completed(){count++}
  })
  await player.play()
  const cancelled = finish
  player.stop()
  cancelled()
  assert.equal(count,0)
  await player.play()
  finish()
  finish()
  assert.equal(count,1)
})

test('首段真实开始播放才登记，即使播放器已收到合成结果', async () => {
  const clips = []
  const starts = []
  const player = new Player({
    fetch: async part => ({ audio_base64: 'ok', next_part: part === 0 ? 1 : null }),
    write: async () => '/part',
    audio: () => {
      const clip = {
        onPlay(cb) { this.begin = cb }, onEnded(cb) { this.finish = cb },
        play() {}, destroy() {},
      }
      clips.push(clip)
      return clip
    },
    remove() {}, state() {}, started: () => starts.push('played'),
  })
  await player.play()
  assert.deepEqual(starts, [])
  clips[0].begin()
  clips[0].begin()
  clips[0].finish()
  await new Promise(resolve => setImmediate(resolve))
  clips[1].begin()
  assert.deepEqual(starts, ['played'])
  player.stop()
  clips[1].begin()
  assert.deepEqual(starts, ['played'])
})

test('播放前备齐分段，首段开始后公告更新不再请求已锁定的音频', async () => {
  const requested = [], played = []
  let ended, unlock
  const player = new Player({
    prefetch: true,
    async fetch(part) {
      requested.push(part)
      if (part === 1) await new Promise(resolve => { unlock = resolve })
      return {audio_base64: 'clip-' + part, next_part: part === 0 ? 1 : null}
    },
    write: async value => value,
    audio: () => ({
      onEnded(callback) { ended = callback },
      play() { played.push(this.src) },
      destroy() {},
    }),
    remove() {}, state() {},
  })
  const pending = player.play()
  await new Promise(resolve => setImmediate(resolve))
  assert.deepEqual(requested, [0, 1])
  assert.deepEqual(played, [])
  unlock()
  await pending
  assert.deepEqual(played, ['clip-0'])
  ended()
  await new Promise(resolve => setImmediate(resolve))
  assert.deepEqual(played, ['clip-0', 'clip-1'])
  assert.deepEqual(requested, [0, 1])
})
