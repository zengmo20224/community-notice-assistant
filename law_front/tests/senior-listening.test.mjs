import test from 'node:test'
import assert from 'node:assert/strict'
import { listeningHistory } from '../src/community/listeningHistory.mjs'

test('guest playback starts and completed items keep independent histories', () => {
  const storage = new Map()
  const history = listeningHistory(key => storage.get(key), (key, value) => storage.set(key, value))
  history.markStarted({ playback_key: 'brief-start', version_playback_key: 'version-start' })
  assert.deepEqual(history.queueData('2号楼'), { building: '2号楼', receipts: [], started: ['brief-start', 'version-start'] })
  history.markCompleted({ receipt_key: 'played', base_receipt_key: 'covered' })
  assert.deepEqual(history.queueData('2号楼'), { building: '2号楼', receipts: ['played', 'covered'], started: ['brief-start', 'version-start'] })
})
