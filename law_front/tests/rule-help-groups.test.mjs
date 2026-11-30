import assert from 'node:assert/strict'
import test from 'node:test'
import { canGroupHelp, canSelectRuleHelp } from '../src/community/ruleHelpGroups.mjs'

test('only unresolved rule requests for the same current notice and sources can be grouped', () => {
  const first = { id: 'a', notice_id: 7, notice_version: 2, sources_signature: 's', purpose: 'notice_rule', state: 'pending', group_id: null }
  const second = { ...first, id: 'b', state: 'claimed', assigned_to_me: true }
  assert.ok(canSelectRuleHelp(first))
  assert.ok(canGroupHelp([first, second]))
  for (const change of [
    { purpose: 'exam_registration' }, { purpose: undefined }, { callback_phone: '12345' },
    { notice_id: 8 }, { notice_version: 3 }, { sources_signature: 'updated' },
    { state: 'completed' }, { group_id: 5 }, { assigned_to_me: false }, { reply: '已回信' },
  ]) assert.equal(canGroupHelp([first, { ...second, ...change }]), false)
  assert.equal(canGroupHelp([first]), false)
  assert.equal(canGroupHelp([first, first]), false)
})
