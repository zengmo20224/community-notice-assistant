import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'

const board = readFileSync(new URL('../src/community/NoticeList.vue', import.meta.url), 'utf8')

test('the announcement board renders every visible notice in one list', () => {
  assert.ok(board.includes('v-for="notice in shown"'))
  assert.ok(!board.includes('featuredNotice'))
  assert.ok(board.includes('v-model="search"'))
  assert.ok(board.includes('@click="familyOnly = true"'))
})

test('each announcement links its title directly to the notice detail', () => {
  const row = board.match(/<li v-for="notice in shown"[\s\S]*?<\/li>/)?.[0] ?? ''
  assert.match(row, /name: 'NoticeDetail', params: \{ id: notice.id \} \}">\{\{ notice.title \}\}/)
  assert.equal((row.match(/<RouterLink\b/g) ?? []).length, 1)
})

test('announcement rows show publication metadata without a summary or reading shortcut', () => {
  const row = board.match(/<li v-for="notice in shown"[\s\S]*?<\/li>/)?.[0] ?? ''
  for (const field of ['category', 'published_at', 'issuer', 'effective_at']) {
    assert.ok(row.includes(`notice.${field}`))
  }
  assert.doesNotMatch(row, /summary|摘要|去听通知|#notice-listening-action/iu)
})
