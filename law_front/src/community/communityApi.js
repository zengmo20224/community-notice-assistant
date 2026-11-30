import { buildApiUrl, getAuthHeaders, getUploadHeaders } from '../utils/api'

export { displayDate } from './noticeState.mjs'

export async function request(path, { staff = false, method = 'GET', data, file, signal, accessToken } = {}) {
  const useIdentity = staff || /^\/api\/notices\/\d+\/questions$/.test(path)
  const headers = accessToken ? { Authorization: 'Bearer ' + accessToken } :
    (useIdentity ? (file ? getUploadHeaders() : getAuthHeaders()) : {})
  if (data) headers['Content-Type'] = 'application/json'
  const body = file ? new FormData() : data ? JSON.stringify(data) : undefined
  if (file) body.append('file', file)
  const response = await fetch(buildApiUrl(path), { method, body, headers, signal, cache: 'no-store' })
  const result = await response.json().catch(() => ({}))
  if (!response.ok || result.success === false) {
    throw Object.assign(new Error(result.message || '暂时无法连接服务，请稍后再试。'), {
      status: response.status,
      data: result.data
    })
  }
  return result.data
}

export const fieldNames = {
  time: '办理时间', place: '地点', materials: '携带材料', action: '办理事项', exception: '特殊情况'
}

export function localDate() {
  const now = new Date()
  return [now.getFullYear(), now.getMonth() + 1, now.getDate()]
    .map((value, index) => String(value).padStart(index ? 2 : 4, '0')).join('-')
}

export function stored(key) {
  try { return localStorage.getItem(key) } catch { return null }
}

export const accountChanged = 'community-account-changed'

export function remember(key, value) {
  try { localStorage.setItem(key, value) } catch { return }
  if (key === 'access_token') window.dispatchEvent(new Event(accountChanged))
}

export function clearAccount() {
  for (const key of ['access_token', 'refresh_token', 'user']) {
    try { localStorage.removeItem(key) } catch { /* Storage may be disabled. */ }
  }
  window.dispatchEvent(new Event(accountChanged))
}
