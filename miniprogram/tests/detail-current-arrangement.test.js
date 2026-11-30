const { test } = require('node:test')
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { join } = require('node:path')
const api = require('../lib/api')
const speech = require('../lib/speech')
const listening = require('../lib/listening')
test('长辈详情的次操作与网页同色，当前办理安排标题随简版文字展开', () => {
  const read = file => readFileSync(join(__dirname, '../pages/detail', file), 'utf8')
  const styles = read('index.wxss')
  assert.match(styles, /\.senior-detail \.secondary\.ask-action\s*\{[^}]*background:\s*var\(--surface\)[^}]*border-color:\s*var\(--primary\)/)
  assert.match(styles, /\.senior-detail \.secondary\.source-action\s*\{[^}]*background:\s*var\(--primary-soft\)[^}]*border-color:\s*var\(--field-line\)/)
  const template = read('index.wxml')
  assert.match(template, /wx:if="\{\{\(!compactBrief \|\| briefPlayback \|\| pendingBriefUpdate\) && \(briefPlayback.mode !== 'current_arrangement' \|\| noticeTextOpen\)\}\}" class="subheading brief-title"/)
  assert.match(template, /briefPlayback.mode === 'brief_recall' \? '之前的播报已更正'/)
})
test('详情首次收听改版使用服务端当前安排短简版和对应回执，后续检查不循环当前安排', async () => {
  let definition, started, ended
  const events = []
  let queue, clipRequest, finishClip
  const selected = { notice_id:12, version:3, item_id:'v3', token:'queue', speech_mode:'current_arrangement', building:'3号楼' }
  global.Page = value => { definition = value }
  global.wx = {getStorageSync:()=>''}
  queue = [selected]
  listening.getQueue = async () => queue
  listening.getCorrectionSpeech = async (item, cancel, allowCurrent) => {
    assert.equal(allowCurrent, true)
    clipRequest = item.token
    if (item.speech_mode === 'current_arrangement') return {current_brief:true, speech_text:'当前短简版', speech_token:'short'}
    return new Promise(resolve => { finishClip = resolve })
  }
  listening.start = async () => assert.fail('短简版必须登记精确稿次')
  listening.startBrief = async (...args) => { events.push(['start', ...args]); return {} }
  listening.complete = async item => { events.push(['complete', item.item_id]) }
  speech.speechPlayer = (base, token, state, done, begin) => {
    assert.equal(token,'short'); started = begin; ended = done
    return {play: async()=>{}, stop(){}}
  }
  require('../pages/detail/index')
  const page = {...definition, visible:true, base:'/api/notices/12', data:{...definition.data, notice:{id:12,version:3}, guideBuilding:'3号楼'},
    setData(values){this.data={...this.data,...values}}}
  await page.playBrief()
  assert.equal(page.data.briefPlayback.text,'当前短简版')
  assert.equal(page.data.briefPlayback.mode,'current_arrangement')
  assert.deepEqual(events, [])
  started(); await ended()
  assert.deepEqual(events, [['start',12,'3号楼','short',''],['complete','v3']])
  assert.equal(page.data.pendingBriefUpdate,false)
  const scope = {noticeId:12,version:3,building:'3号楼'}
  const changed = {...selected, token:'changed', speech_mode:'changes'}
  const recalled = {...selected, token:'recall', speech_mode:'brief_recall'}
  assert.equal(page.initialQueueItem([changed], scope), changed)
  assert.equal(page.initialQueueItem([recalled], scope), recalled)
  assert.equal(page.initialQueueItem([{...changed, building:'4号楼'}, {...changed, version:4}], scope), undefined)
  queue = [changed]
  const pending = page.playBrief()
  await Promise.resolve()
  assert.equal(clipRequest,'changed')
  page.stopAnswer()
  finishClip({speech_text:'过期语音',speech_token:'stale'})
  await pending
  assert.equal(page.data.briefPlayback.text,'当前短简版')
  assert.equal(page.data.playState,'idle')
  assert.equal(events.length,2)
})
