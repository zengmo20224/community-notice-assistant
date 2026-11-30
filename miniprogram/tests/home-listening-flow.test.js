const test=require('node:test')
const assert=require('node:assert/strict')
const {request}=require('../lib/api')

test('播完停在原通知，由老人决定再问还是播放下一条',async () => {
  let definition, onEnd, onStart, playing=0, update
  const played=[], receipts=[], starts=[], briefs=[]
  const cards=[{id:6,version:2,title:'体检'},{id:8,version:1,title:'服务窗口'}]
  const items=cards.map(n=>({notice_id:n.id,version:n.version,item_id:String(n.id),kind:'general'}))
  const api=require('../lib/api'), listening=require('../lib/listening'), speech=require('../lib/speech')
  const originals={queue:listening.getQueue,complete:listening.complete,player:speech.speechPlayer,
    begin:listening.start,brief:listening.startBrief,clip:listening.getCorrectionSpeech}
  global.Page=p=>{definition=p};global.wx={getStorageSync:()=>''}
  api.request=async url=>url==='/api/notices'?cards:{status:'approved',version:url.includes('/6/')?2:1,
    intro_token:'intro',intro_text:'通知大意',intro_points:[],speech_token:'long',corrections:[],points:[]}
  listening.getQueue=async (_building,_cancel,options={})=>
    options.includeCompleted ? items :
      [...(update ? [update] : []),...items].filter(i=>!receipts.includes(i.item_id))
  listening.complete=async i=>{receipts.push(i.item_id)}
  listening.start=async (item)=>{starts.push(item.item_id)}
  listening.startBrief=async (...args)=>{briefs.push(args)}
  listening.getCorrectionSpeech=async()=>({speech_text:'办理地点有更正',speech_token:'changes'})
  speech.speechPlayer=(base,token,state,done,started)=>({async play(){playing++;played.push([base,token]);onEnd=()=>{state('idle');return done()};onStart=started;state('playing')},stop(){state('idle')}})
  try {
    require('../pages/home/index')
    const page={...definition,data:structuredClone(definition.data),setData(data){Object.assign(this.data,data)}}
    await page.load()
    await page.listen()
    assert.deepEqual(played,[['/api/notices/6','intro']])
    assert.deepEqual(starts,[])
    assert.deepEqual(briefs,[])
    assert.deepEqual(receipts,[])
    onStart()
    update={...items[0],item_id:'changed-6',speech_mode:'changes'}
    await onEnd()
    assert.deepEqual(played,[['/api/notices/6','intro'],['/api/notices/6','changes']])
    assert.deepEqual(receipts,['6'])
    onStart()
    await onEnd()
    assert.equal(playing,2);assert.deepEqual(receipts,['6','changed-6']);assert.equal(page.data.finished,true)
    assert.deepEqual(starts,['6','changed-6'])
    assert.deepEqual(briefs,[[6,'','intro','']])
    await page.listen()
    assert.deepEqual(played.at(-1), ['/api/notices/6','intro'])
    onStart()
    update={...items[0],item_id:'recalled-6',speech_mode:'brief_recall'}
    page.onHide()
    await onEnd()
    assert.equal(receipts.length,2)
    assert.equal(playing,3)
    await page.onShow()
    assert.equal(page.data.currentItem.item_id,'recalled-6')
    assert.equal(playing,3)
    await page.listen()
    assert.deepEqual(played.at(-1), ['/api/notices/6','changes'])
    onStart()
    await onEnd()
    assert.equal(page.data.featured.id,6)
    await page.nextNotice()
    assert.equal(page.data.featured.id,8);assert.equal(playing,4);assert.equal(page.data.finished,false)
    await page.listen()
    onStart()
    await onEnd()
    assert.equal(page.data.finished,true)
    assert.equal(page.data.hasNext,false)
    await page.nextNotice()
    assert.equal(page.data.featured,null)
    assert.equal(page.data.finished,false)
    assert.equal(page.data.hasNext,false)
  } finally {
    api.request=request;listening.getQueue=originals.queue;listening.complete=originals.complete;speech.speechPlayer=originals.player
    listening.start=originals.begin;listening.startBrief=originals.brief;listening.getCorrectionSpeech=originals.clip
    delete global.wx;delete global.Page
  }
})

