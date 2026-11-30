const { request } = require('./api')

const receiptStorage = 'community-listening-receipts-v1'
const startedStorage = 'community-listening-started-v1'
const isFollowup = item => ['changes', 'brief_recall'].includes(item?.speech_mode)
const listeningAccount = () => (typeof getApp === 'function' && getApp()?.familyAccessToken) || ''

function authHeader() {
  const token = listeningAccount()
  return token ? { Authorization: 'Bearer ' + token } : null
}

function localKeys(storage) {
  try {
    const value = wx.getStorageSync(storage)
    return Array.isArray(value) ? value.filter(key => typeof key === 'string') : []
  } catch {
    return []
  }
}

function rememberKeys(storage, keys) {
  const existing = localKeys(storage).filter(key => !keys.includes(key))
  wx.setStorageSync(storage, [...new Set([...existing, ...keys])].slice(-1000))
}

function requireAccount(expected) {
  const header = authHeader()
  if (!header || (expected !== undefined && header.Authorization !== 'Bearer ' + expected)) {
    throw new Error('帐号登录已变更，请重新读取通知。')
  }
  return header
}

async function getQueue(building, cancel, { includeCompleted = false, replayFull = false } = {}) {
  const header = authHeader()
  const options = { building: building || '', ...(replayFull ? { replayFull } : {}) }
  if (header) {
    return request('/api/me/listening/queue', { data: { ...options, includeCompleted }, header }, cancel)
  }
  const receipts = includeCompleted ? [] : localKeys(receiptStorage)
  const started = includeCompleted ? [] : localKeys(startedStorage)
  if (receipts.length || started.length) {
    return request('/api/listening/queue', { method: 'POST', data: { ...options, receipts, started } }, cancel)
  }
  return request('/api/listening/queue', { data: options }, cancel)
}

async function complete(item, cancel, expected) {
  if (item.private_queue) {
    return request('/api/me/listening/complete', {
      method: 'POST', header: requireAccount(expected), data: { token: item.token, item_id: item.item_id }
    }, cancel)
  }
  const related = Array.isArray(item.related_receipt_keys) ? item.related_receipt_keys : []
  rememberKeys(receiptStorage, [item.receipt_key, item.base_receipt_key, item.version_receipt_key, ...related].filter(Boolean))
  return { completed: true }
}

async function start(item, speechToken, expected) {
  if (item.private_queue) {
    return request('/api/me/listening/start', {
      method: 'POST', header: requireAccount(expected),
      data: { token: item.token, item_id: item.item_id, speech_token: speechToken }
    })
  }
  const keys = [item.playback_key, item.version_playback_key].filter(Boolean)
  if (keys.length) rememberKeys(startedStorage, keys)
}

async function startBrief(noticeId, building, speechToken, account) {
  const header = account ? requireAccount(account) : undefined
  const result = await request(header ? '/api/me/listening/brief-start' : '/api/listening/brief-start', {
    method: 'POST', header, data: { notice_id: noticeId, building: building || '', speech_token: speechToken }
  })
  const keys = [result?.playback_key, result?.version_playback_key].filter(Boolean)
  if (!header && keys.length) rememberKeys(startedStorage, keys)
  return result
}

function getCorrectionSpeech(item, cancel, allowCurrentBrief = false) {
  const data = allowCurrentBrief ? { token: item.token, allow_current_brief: true } : { token: item.token }
  return request('/api/listening/speech', { method: 'POST', data }, cancel)
}

module.exports = { getQueue, complete, start, startBrief, getCorrectionSpeech, isFollowup, listeningAccount }
