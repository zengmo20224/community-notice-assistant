export function readMap(value) {
  try {
    const stored = JSON.parse(value)
    return stored && typeof stored === 'object' && !Array.isArray(stored) ? stored : {}
  } catch {
    return {}
  }
}

export function isUnread(notice, read) {
  return read[notice.id] !== notice.version
}

export function filterNotices(notices, { unread, search, read }) {
  const term = search.trim().toLocaleLowerCase()
  return notices.filter(notice => {
    const label = [notice.title, notice.category, notice.summary].filter(Boolean).join(' ').toLocaleLowerCase()
    return (!unread || isUnread(notice, read)) && label.includes(term)
  })
}

export function citationKey(id, version, paragraph) {
  return ['notice', id, version, 'paragraph', paragraph].join('-')
}

const publicationTime = new Intl.DateTimeFormat('zh-CN', {
  dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Shanghai'
})

export function displayDate(value) {
  if (typeof value !== 'string') return ''
  if (/^\d{4}-\d{2}-\d{2}$/.test(value)) return value
  const time = /^\d{4}-\d{2}-\d{2}[ T]\d{2}:\d{2}/.test(value) &&
    !/(?:Z|[+-]\d{2}:?\d{2})$/i.test(value) ? value + '+08:00' : value
  const stamp = new Date(time.replace(' ', 'T').replace(/(\.\d{3})\d+/, '$1'))
  return Number.isNaN(stamp.getTime()) ? value : publicationTime.format(stamp)
}
