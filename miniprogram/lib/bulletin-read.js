const { apiBaseUrl } = require('../config')
const prefix = 'community.bulletin.read.' + encodeURIComponent(apiBaseUrl.replace(/\/$/, '')) + '.'

function isNoticeUnread(storage, notice) {
  try {
    return storage.getStorageSync(prefix + notice.id) !== notice.version
  } catch {
    return true
  }
}

function rememberNoticeRead(storage, notice) {
  if (!Number.isInteger(notice.id) || !Number.isInteger(notice.version)) return
  try {
    storage.setStorageSync(prefix + notice.id, notice.version)
  } catch {
    // Reading remains usable if device storage is unavailable.
  }
}

module.exports = { isNoticeUnread, rememberNoticeRead }
