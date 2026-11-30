const test = require('node:test')
const assert = require('node:assert/strict')

test('普通改版通知播审核简版，播放开始登记简版，播完才登记队列完成', async () => {
  const api = require('../lib/api')
  const audio = require('../lib/speech')
  const item = { item_id:'v2', token:'queue-proof', notice_id:6, version:2, speech_mode:'current_arrangement' }
  const events = []
  let begin, end, definition
  global.Page = page => { definition = page }
  global.wx = { getStorageSync: () => '' }
  api.request = async (path, options) => {
    assert.equal(path, '/api/listening/speech')
    assert.deepEqual(options.data, {token:item.token, allow_current_brief:true})
    return {current_brief:true, speech_text:'请带身份证原件和登记表。', speech_token:'brief-proof'}
  }
  delete require.cache[require.resolve('../lib/listening')]
  const fresh = require('../lib/listening')
  fresh.getQueue = async () => [item]
  fresh.start = async () => { throw Error('不应使用普通开始回执') }
  fresh.startBrief = async (id, building, token) => { events.push(['start',id,token]) }
  fresh.complete = async row => { events.push(['end',row.item_id]) }
  audio.speechPlayer = (base, token, state, done, started) => {
    assert.equal(token, 'brief-proof')
    begin=started; end=done
    return {play: async()=>{}, stop(){}}
  }
  require('../pages/home/index')
  const page={...definition,data:{...definition.data,currentItem:item,featured:{id:6,version:2}},
    setData(values){this.data={...this.data,...values}}}
  await page.listen()
  assert.deepEqual(events, [])
  begin()
  await end()
  assert.deepEqual(events, [['start',6,'brief-proof'],['end','v2']])
  assert.equal(page.data.finished,true)
})
