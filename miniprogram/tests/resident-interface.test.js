const { test } = require('node:test')
const assert = require('node:assert/strict')
const { homeFor, switchInterface } = require('../lib/resident-interface')
const { preferenceKey } = require('../lib/community')

test('首次进入标准首页，兼容历史模式并记住手动选择', () => {
  let value = ''
  let url
  const device = {
    getStorageSync: () => value,
    setStorageSync(key, next) { assert.equal(key, preferenceKey + '.mode'); value = next },
    reLaunch(options) { url = options.url }
  }
  assert.equal(homeFor(device), '/pages/notices/index')
  value = 'adult'
  assert.equal(homeFor(device), '/pages/notices/index')
  switchInterface('senior', device)
  assert.equal(url, '/pages/home/index')
  assert.equal(homeFor(device), url)
  switchInterface('standard', device)
  assert.equal(homeFor(device), '/pages/notices/index')
})
