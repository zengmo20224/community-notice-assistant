function redactQuestion(value) {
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

function clarificationRequest(notice, preview) {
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


function newRequestId() {
  // An idempotency identifier, independent of both user identity and question content.
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, digit => {
    const random = Math.floor(Math.random() * 16)
    return (digit === 'x' ? random : (random & 3) | 8).toString(16)
  })
}

function helpAccount() {
  const app = typeof getApp === 'function' ? getApp() : null
  return JSON.stringify([app?.familyAccessToken, app?.actingSeniorId])
}

module.exports = { redactQuestion, clarificationRequest, newRequestId, helpAccount }
