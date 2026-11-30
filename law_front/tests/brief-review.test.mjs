import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { parse } from '@vue/compiler-sfc'

const component = readFileSync(new URL('../src/community/SeniorBriefPanel.vue', import.meta.url), 'utf8')
const { descriptor } = parse(component)
const { sourceFallbackMessage, createBriefDraft, canAddBriefPoint, validBriefDraft, sourceAlreadySelected, briefPointLimit } = await import('data:text/javascript,' + encodeURIComponent(descriptor.script.content))

const checks = { time: 'consistent', place: 'not_applicable', materials: 'not_applicable',
  audience: 'not_applicable', conditions: 'consistent' }

test('explains source fallback after all five AI checks are clear', () => {
  assert.equal(sourceFallbackMessage({ review_status: 'source_fallback', checks }),
    'AI 分项核对均通过或不涉及，系统复核未通过，本句使用原文。')
})

test('does not infer failed system review from a missing or uncertain AI check', () => {
  for (const incomplete of [undefined, {}, { ...checks, place: 'uncertain' }, { ...checks, time: 'unavailable' }]) {
    assert.equal(sourceFallbackMessage({ review_status: 'source_fallback', checks: incomplete }), '')
  }
  assert.equal(sourceFallbackMessage({ review_status: 'verified', checks }), '')
})


test('long notices seed every required sentence without truncating and allow distinct additional points', () => {
  const sources = Array.from({ length: 18 }, (_, i) => ({ paragraph: i+1, quote: `第${i+1}条要求`, required: i < 15 }))
  const rows = createBriefDraft([], sources, () => 1)
  assert.equal(rows.length,15)
  assert.equal(briefPointLimit(sources),18)
  assert.equal(canAddBriefPoint(rows,sources),true)
  assert.equal(validBriefDraft(rows,sources),true)
  assert.equal(sourceAlreadySelected(rows,rows[0],0),false)
  assert.equal(sourceAlreadySelected(rows,rows[0],1),true)
  const expanded = [...rows,...sources.slice(15).map((source,i)=>({sourceIndex:15+i,text:source.quote}))]
  assert.equal(validBriefDraft(expanded,sources),true)
  assert.equal(canAddBriefPoint(expanded,sources),false)
  assert.equal(validBriefDraft([...rows,rows[0]],sources),false)
  assert.equal(validBriefDraft(rows.slice(1),sources),false)
})

test('editing an existing long draft preserves every point and its exact reference', () => {
  const sources = Array.from({length:16},(_,i)=>({paragraph:i+1,quote:'相同原句',required:true}))
  const points = sources.map((source,i)=>({quote:source.quote,text:`已改写${i}`,citations:[{paragraph:source.paragraph}]}))
  const rows = createBriefDraft(points,sources,()=>1)
  assert.deepEqual(rows.map(row=>row.sourceIndex), sources.map((_,i)=>i))
  assert.deepEqual(rows.map(row=>row.text),points.map(point=>point.text))
  assert.equal(validBriefDraft(rows,sources),true)
  assert.equal(briefPointLimit(sources.slice(0,2)),12)
  assert.equal(canAddBriefPoint(rows.slice(0,2),sources.slice(0,2)),false)
})
