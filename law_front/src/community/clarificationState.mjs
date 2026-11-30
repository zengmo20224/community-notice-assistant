import { citationKey } from './noticeState.mjs'

export function clarificationKey(noticeId, clarificationId) {
  return `notice-${noticeId}-clarification-${clarificationId}`
}

export function clarificationLocation(item) {
  return { name: 'NoticeDetail', params: { id: item.notice_id },
    query: { version: item.version, clarification: item.id } }
}

export function redactQuestion(value) {
  const redacted = hidePersonalDetails(value)
  const normalized = redacted.normalize('NFKC')
  const normalizedRedacted = hidePersonalDetails(normalized)
  return normalizedRedacted === normalized ? redacted : normalizedRedacted
}

function hidePersonalDetails(value) {
  return value
    .replace(/(?<!\d)(?:\+?86[- ]?)?1[3-9]\d(?:[- ]?\d){8}(?!\d)/g, '[已隐藏]')
    .replace(/(?<!\d)(?:\d{17}[0-9Xx]|\d{15}|\d{3,4}[- ]\d{7,8})(?!\d)/g, '[已隐藏]')
    .replace(/[\w.%+-]+@[\w.-]+\.[a-z]{2,}/gi, '[已隐藏]')
    .replace(/((?:姓名|联系人|住址|家庭住址|家庭地址|详细地址|门牌号|手机号|手机号码|联系电话|身份证号|证件号码|微信号)\s*[:：])(?!\s*(?:\[(?:已隐藏|已脱敏)\]|【(?:已隐藏|已脱敏)】))[^，。！？；、\n,.!?;]+/g, '$1[已隐藏]')
    .replace(/(我是|我叫|本人叫)[\u4e00-\u9fff]{2,4}(?=[，,。；;\s]|$)/g, '$1[已隐藏]')
    .replace(/\d+\s*(?:号楼\s*)?(?:\d+\s*单元\s*)?\d{2,6}\s*(?:室|户)/g, '[已隐藏]')
}

export function clarificationRequest(notice, preview) {
  return {
    version: notice.version,
    sources_signature: notice.sources_signature,
    question: preview.question.trim(),
    confirmed_redacted: true,
    request_id: preview.request_id,
    ...(preview.building ? { building: preview.building } : {}),
    ...(preview.target_date ? { target_date: preview.target_date } : {})
  }
}

export function isUnresolved(row) {
  return ['pending', 'draft'].includes(row?.status)
}

export function mergeCandidates(rows, destination) {
  if (!isUnresolved(destination)) return []
  return rows.filter(row =>
    row.id !== destination.id && isUnresolved(row) && row.eligible !== false &&
    row.notice_id === destination.notice_id && row.version === destination.version &&
    row.sources_signature === destination.sources_signature &&
    (row.building || '') === (destination.building || '') &&
    (row.target_date || '') === (destination.target_date || '')
  )
}

export function clarificationCitationKey(citation) {
  return citationKey(citation.notice_id, citation.version, citation.paragraph) + ':' + citation.text
}

export function citationOptions(documents, matchedRules) {
  const fixed = documents.filter(item => !item.parent_notice_id).flatMap(item => {
    const scheduleParagraphs = new Set((item.rules || []).map(rule => rule.paragraph))
    return item.paragraphs.filter(paragraph => !scheduleParagraphs.has(paragraph.number)).map(paragraph => ({
      notice_id: item.id, version: item.version, title: item.title, paragraph: paragraph.number, text: paragraph.text
    }))
  })
  const scoped = matchedRules.filter(row => row.citation).map(row => ({ ...row.citation, text: row.value }))
  const options = new Map([...fixed, ...scoped]
    .filter(citation => redactQuestion(citation.text) === citation.text)
    .map(citation => [clarificationCitationKey(citation), citation]))
  return Array.from(options, ([key, citation]) => ({ ...citation, key }))
}
export function clarificationHistoryStatus(status) {
  if (status === 'withdrawn') return '当前状态：已撤回，请勿按这条历史答复办理。'
  if (status === 'active') return '当前状态：正式补充说明仍有效，请核对适用范围。'
  return '当前无法核实这条补充说明的效力，请以最新通知为准。'
}

export function publicClarificationError(status) {
  if (status === 404 || status === 410) return '当前没有可查的正式说明，请以最新通知为准。'
  if (status === 409) return '引用的通知版本已有更新，请以最新通知为准。'
  if (status === 401 || status === 403) return '当前没有权限查看这条正式说明。'
  return '暂时无法读取正式补充说明，请稍后重试。'
}
