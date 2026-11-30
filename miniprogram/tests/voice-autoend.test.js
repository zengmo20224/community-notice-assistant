const { Recorder } = require('../lib/voice')
const { test } = require('node:test')
const assert = require('node:assert/strict')

const frame = (amplitude, samples = 1536) => Int16Array.from({length:samples}, (_, i) => i % 2 ? amplitude : -amplitude).buffer
function fixture() {
  let start, stop, frameEvent, options, stopped=0, raw
  const removed=[], files=[], states=[], errors=[], writes=[], readiness=[]
  const recorder = new Recorder({
    onStart(cb) {start=cb}, onStop(cb) {stop=cb}, onError(){}, onFrameRecorded(cb){frameEvent=cb},
    start(opts){options=opts;start()}, stop(){stopped++},
  }, path => removed.push(path), { env:{USER_DATA_PATH:'/user'}, getFileSystemManager:()=>({
    readFileSync:()=>raw, writeFileSync:(path,data)=>writes.push({path,data}),
  }) })
  recorder.start({autoEnd:true,autoEndAvailable:value=>readiness.push(value),state:s=>states.push(s),file:p=>files.push(p),error:e=>errors.push(e)})
  return {recorder,removed,files,states,errors,writes,readiness,options,frame:(buffer,last=false)=>frameEvent({frameBuffer:buffer,isLastFrame:last}), stop:(buffer)=>{raw=buffer;stop({tempFilePath:'/raw.pcm'})}, stopped:()=>stopped}
}

test('native PCM auto-end requires sustained speech and sustained silence, emits one canonical WAV', () => {
  const f=fixture()
  assert.equal(f.options.format,'PCM')
  assert.equal(f.options.frameSize,3)
  for(let i=0;i<20;i++) f.frame(frame(0))
  f.frame(frame(3000))
  for(let i=0;i<20;i++) f.frame(frame(0))
  assert.equal(f.stopped(),0)
  for(let i=0;i<5;i++) f.frame(frame(3000))
  for(let i=0;i<6;i++) f.frame(frame(0))
  f.frame(frame(3000))
  assert.equal(f.stopped(),0)
  for(let i=0;i<14;i++) f.frame(frame(0))
  assert.equal(f.stopped(),1)
  f.frame(frame(0),true)
  f.recorder.finish(false)
  assert.equal(f.stopped(),1)
  f.stop(frame(3000,16000))
  assert.equal(f.files.length,1)
  assert.match(f.files[0],/\.wav$/)
  const v=new DataView(f.writes[0].data)
  assert.equal(v.getUint32(0),0x52494646)
  assert.equal(v.getUint32(4,true),32036)
  assert.equal(v.getUint16(20,true),1)
  assert.equal(v.getUint16(22,true),1)
  assert.equal(v.getUint32(24,true),16000)
  assert.equal(v.getUint16(34,true),16)
  assert.equal(v.getUint32(40,true),32000)
  assert.deepEqual(f.removed,['/raw.pcm'])
})

test('cancel wins during pending native stop; silence is rejected on manual or timeout stop', () => {
  const a=fixture(); a.recorder.finish(false); a.recorder.finish(true); a.stop(frame(3000,16000));
  assert.deepEqual(a.files,[]); assert.deepEqual(a.removed,['/raw.pcm']); assert.equal(a.writes.length,0)
  const b=fixture(); b.stop(frame(0,16000)); assert.deepEqual(b.files,[]); assert.equal(b.errors.length,1)
})

test('unsupported frame recording falls back to MP3 manual recording, and a different owner cannot stop it', () => {
  let onStart, onStop, options, stops=0, available, file
  const owner = {}
  const recorder = new Recorder({
    onStart(cb){onStart=cb}, onStop(cb){onStop=cb}, onError(){},
    onFrameRecorded(){throw Error('unsupported')}, start(opts){options=opts; onStart()}, stop(){stops++;onStop({tempFilePath:'/manual.mp3'})},
  },()=>{})
  recorder.start({ owner, autoEnd:true, autoEndAvailable:value=>available=value,state(){},file:path=>file=path })
  assert.equal(available,false)
  assert.equal(options.format,'mp3')
  recorder.finish(true,{})
  assert.equal(stops,0)
  recorder.finish(false,owner)
  assert.equal(stops,1)
  assert.equal(file,'/manual.mp3')
})

test('actual frames enable auto-end; without frames manual stop supports even a short quiet recording', () => {
  const f=fixture()
  assert.deepEqual(f.readiness,[false])
  f.recorder.finish(false)
  f.stop(frame(100,1600))
  assert.equal(f.files.length,1)
  const actual=fixture()
  actual.frame(frame(0))
  assert.equal(actual.readiness.at(-1),true)
  actual.recorder.finish(true); actual.stop(frame(0))
})

test('background noise does not look like speech, and a return to a calibrated steady background ends recording', () => {
  const f=fixture()
  for(let i=0;i<20;i++) f.frame(frame(500))
  assert.equal(f.stopped(),0)
  for(let i=0;i<5;i++) f.frame(frame(2500))
  for(let i=0;i<13;i++) f.frame(frame(500))
  assert.equal(f.stopped(),1)
  f.stop(frame(2500,16000))
})

test('intermittent quiet syllables above a quiet background enable auto-end, not isolated noise', () => {
  const f=fixture()
  for(let i=0;i<6;i++) f.frame(frame(30))
  for(let i=0;i<4;i++){f.frame(frame(260)); f.frame(frame(30))}
  assert.equal(f.stopped(),0)
  for(let i=0;i<13;i++) f.frame(frame(30))
  assert.equal(f.stopped(),1)
  f.stop(frame(260,16000))
})

test('PCM from another JS realm or a typed view is read without trusting instanceof', () => {
  const {runInNewContext}=require('node:vm')
  const foreign=runInNewContext('Int16Array.from({length:1600}, (_,i)=>i%2?180:-180).buffer')
  assert.equal(foreign instanceof ArrayBuffer,false)
  const f=fixture(); f.frame(foreign); f.recorder.finish(false); f.stop(foreign)
  assert.equal(f.files.length,1)
  const g=fixture(); g.recorder.finish(false); g.stop(new Uint8Array(frame(180,1600))); assert.equal(g.files.length,1)
})

test('frame stream degradation restores manual text and does not automatically upload stationary noise at timeout', t => {
  t.mock.timers.enable({apis: ['setTimeout']})
  const f=fixture()
  f.frame(frame(0))
  assert.equal(f.readiness.at(-1),true)
  t.mock.timers.tick(1400)
  assert.equal(f.readiness.at(-1),false)
  f.stop(frame(500,16000))
  assert.equal(f.files.length,0)
  assert.equal(f.errors.length,1)
})
