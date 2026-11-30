import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'
import { compileScript, parse } from '@vue/compiler-sfc'

test('only the selected claimed exam request exposes the verification and private send controls', () => {
  const source = readFileSync(new URL('../src/community/StaffHelp.vue', import.meta.url), 'utf8')
  const { descriptor } = parse(source)
  const { content } = compileScript(descriptor, { id: 'staff-help', inlineTemplate: true })
  assert.match(content, /verify-registration/)
  assert.match(content, /reply-registration/)
  assert.match(content, /verification_id: check\.verification_id/)
  assert.match(content, /sendRegistration\(row\)/)
  assert.match(content, /核实体检报名/)
  assert.match(content, /examCheck\.value\?\.id === row\.id/)
})
