import test from 'node:test'
import assert from 'node:assert/strict'
import { voiceFollowupDisposition, recordingPause, ambiguousVoiceBuilding } from '../src/community/seniorDictation.mjs'

test('only explicit clear follow-up recognition may auto-submit', () => {
  assert.equal(voiceFollowupDisposition({ text: '登记表丢了怎么办', auto_submit: true }, true), 'submit')
  assert.equal(voiceFollowupDisposition({ text: '嗯', auto_submit: true }, true), 'confirm')
  assert.equal(ambiguousVoiceBuilding('3号楼还是4号楼能办理'), true)
  assert.equal(ambiguousVoiceBuilding('4号楼办理材料', '3号楼'), true)
  assert.equal(ambiguousVoiceBuilding('3号楼办理材料', '3号楼'), false)
  for (const value of [false, undefined, 'true', 1, null]) {
    assert.equal(voiceFollowupDisposition({ text: '在哪里办理？', auto_submit: value }, true), 'confirm')
  }
  assert.equal(voiceFollowupDisposition({ text: '在哪里办理？', auto_submit: true }, false), 'confirm')
})

test('recording pause waits for audible input followed by a sustained gap', () => {
  let state = { speechMs: 0, silenceMs: 0 }
  for (let i = 0; i < 50; i++) state = recordingPause(state, 0, 100)
  assert.equal(state.done, false)
  for (let i = 0; i < 3; i++) state = recordingPause(state, 0.07, 100)
  assert.equal(state.done, false)
  for (let i = 0; i < 9; i++) state = recordingPause(state, 0, 100)
  assert.equal(state.done, false)
  state = recordingPause(state, 0.05, 100)
  assert.equal(state.silenceMs, 0)
  for (let i = 0; i < 15; i++) state = recordingPause(state, 0, 100)
  assert.equal(state.done, true)
})
