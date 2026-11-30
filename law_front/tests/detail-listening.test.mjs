import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { listeningModeLabels } from '../src/community/detailListening.mjs'
const component = readFileSync(new URL('../src/community/ResidentSeniorBrief.vue',import.meta.url),'utf8')
test('首次完整安排、真正变化及已播稿纠错按队列模式区别', () => {
  assert.equal(listeningModeLabels('current_arrangement').play,'听当前安排')
  assert.equal(listeningModeLabels('changes').play,'听最新变化')
  assert.equal(listeningModeLabels('brief_recall').play,'听纠错说明')
  assert.match(component, /:label="followupLabels.play"/)
  assert.match(component, /allow_current_brief: true/)
  assert.match(component, /@started="trackFollowupStart"/)
})
