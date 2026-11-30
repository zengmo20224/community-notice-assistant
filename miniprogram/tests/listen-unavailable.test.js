const test = require('node:test')
const assert = require('node:assert/strict')
const { speechPlayer } = require('../lib/speech')

test('朗读未开通时提示查看文字安排', async () => {
  const states = []
  global.wx = {request(options) {
    options.success({statusCode:503, data:{success:false,message:'语音服务尚未配置，请使用文字提问'}})
    return {abort() {}}
  }}
  try {
    const player = speechPlayer('/api/notices/6','token',(state,message) => states.push({state,message}))
    await player.play()
    assert.deepEqual(states.at(-1),{state:'error',message:'暂时不能朗读，您可以看下方的文字。'})
  } finally {
    delete global.wx
  }
})
