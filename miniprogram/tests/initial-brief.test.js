const test = require('node:test')
const assert = require('node:assert/strict')
const { initialBrief } = require('../lib/community')
test('原文回退仅可用经提取的首听要点，不可将全量原文冒充简版', () => {
  const full = {speech_mode:'source_fallback', intro_mode:'full_source', speech_token:'full', speech_text:'背景', points:[{text:'背景'}], intro_token:'full', intro_text:'背景', intro_points:[{text:'背景'}]}
  assert.equal(initialBrief(full).speech_token, '')
  assert.deepEqual(initialBrief(full).points, [])
  const extract = {...full,intro_mode:'source_extract',intro_token:'short',intro_text:'请去新地点',intro_points:[{text:'请去新地点',citations:[{paragraph:2}]}]}
  assert.equal(initialBrief(extract).speech_token,'short')
  assert.deepEqual(initialBrief(extract).points,extract.intro_points)
})
