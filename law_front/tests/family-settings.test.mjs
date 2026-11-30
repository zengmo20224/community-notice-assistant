import { test } from 'node:test'
import assert from 'node:assert/strict'
import { matchesFamilyHealth, readFamilySettings, familyTopic, familyAudience } from '../src/community/familySettings.mjs'

test('family health requires explicit subscription and both published tags', () => {
  const health = { audience: familyAudience, topic: familyTopic }
  assert.equal(matchesFamilyHealth(health, { household: 'none', health: true }), true)
  assert.equal(matchesFamilyHealth(health, { household: 'senior', health: false }), false)
  assert.equal(matchesFamilyHealth({ category: familyTopic, title: '长者健康体检' }, { health: true }), false)
  assert.equal(matchesFamilyHealth({ ...health, audience: '全体' }, { health: true }), false)
})

test('saved family settings default to no subscription and reject malformed values', () => {
  for (const invalid of [null, 'null', '"yes"', '{', '{"household":"other","health":"false"}']) {
    assert.deepEqual(readFamilySettings(invalid), { household: '', health: false })
  }
  assert.deepEqual(readFamilySettings('{"household":"senior","health":true}'), { household: 'senior', health: true })
})
