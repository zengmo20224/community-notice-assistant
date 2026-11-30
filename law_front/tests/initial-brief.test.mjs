import test from 'node:test'
import assert from 'node:assert/strict'
import { initialBrief } from '../src/community/seniorNoticeState.mjs'
test('fallback first read uses only extracted, cited points', () => {
  const full = {speech_mode:'source_fallback', intro_mode:'full_source', speech_token:'full', intro_token:'full', points:[{text:'background'}]}
  assert.equal(initialBrief(full).speech_token, '')
  assert.deepEqual(initialBrief(full).points, [])
  const extract = {...full, intro_mode:'source_extract', intro_token:'short', intro_text:'action', intro_points:[{text:'action'}]}
  assert.equal(initialBrief(extract).speech_token, 'short')
  assert.deepEqual(initialBrief(extract).points, extract.intro_points)
})
