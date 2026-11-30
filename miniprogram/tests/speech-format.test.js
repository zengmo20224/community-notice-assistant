const test = require('node:test')
const assert = require('node:assert/strict')
const { speechPlayer } = require('../lib/speech')

for (const [format, bytes] of [['mp3', 'ID3']]) {
  test(`file fallback preserves ${format} media extension and ends naturally`, async () => {
    let clip, written, removed, completed = 0
    global.wx = {
      env: { USER_DATA_PATH: '/tmp' },
      request(options) {
        options.success({ statusCode: 200, data: { success: true, data: {
          audio_base64: Buffer.from(bytes).toString('base64'), next_part: null,
        } } })
        return { abort() {} }
      },
      getFileSystemManager() { return {
        writeFile(options) { written = options.filePath; options.success() },
        unlink(options) { removed = options.filePath },
      } },
      createInnerAudioContext() { clip = { onPlay(cb) { this.start = cb }, onEnded(cb) { this.finish = cb }, play() { this.start() }, destroy() {} }; return clip },
    }
    const player = speechPlayer('/api', 'token', () => {}, () => completed++)
    await player.play()
    assert.ok(written.endsWith(`.${format}`))
    assert.equal(clip.src, written)
    assert.equal(completed, 0)
    clip.finish()
    assert.equal(completed, 1)
    assert.equal(removed, written)
  })
}
