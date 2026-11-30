import assert from 'node:assert/strict'
import test from 'node:test'
import { filterInbox, inboxOverview } from '../src/community/staffInbox.mjs'

test('one current case contributes to one count, including inactive history', () => {
  const rows = [
    { id: 7, status: 'pending' }, { id: 6, status: 'draft' },
    { id: 5, status: 'merged' }, { id: 4, status: 'published', is_public: true },
    { id: 3, status: 'published', expired: true }, { id: 2, status: 'withdrawn' },
    { id: 1, status: 'pending', eligible: false }, { id: 7, status: 'pending' },
    { id: 8, status: 'published', is_public: false }, { id: 9, status: 'published' }
  ]
  const inbox = inboxOverview(rows)
  assert.deepEqual(inbox.counts, { all: 9, pending: 1, draft: 1, merged: 1, published: 1, inactive: 5 })
  assert.deepEqual(filterInbox(inbox, 'inactive').map(row => row.id), [3, 2, 1, 8, 9])
  assert.deepEqual(filterInbox(inbox, 'merged').map(row => row.id), [5])
})

test('重拟记录只能核准已单独保存且没有修改的草稿', async () => {
  const { clarificationReadyForApproval } = await import('../src/community/staffInbox.mjs')
  const reissue = { reissued_from_id: 7 }
  assert.equal(clarificationReadyForApproval({ ...reissue, status: 'pending' }, false), false)
  assert.equal(clarificationReadyForApproval({ ...reissue, status: 'draft' }, true), false)
  assert.equal(clarificationReadyForApproval({ ...reissue, status: 'draft' }, false), true)
  assert.equal(clarificationReadyForApproval({ status: 'pending' }, true), true)
})
