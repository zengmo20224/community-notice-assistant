const preferenceKey = 'community.resident.preferences.v1'
const householdOptions = ['暂不填写', '有', '没有']
const householdValues = ['unset', 'yes', 'no']
const voiceSamples = ['长者体检什么时候，去哪里？', '我要带什么？', '家人能代办吗？']

function normalizePreferences(value) {
  return {
    household: householdValues.includes(value?.household) ? value.household : 'unset',
    seniorHealth: value?.seniorHealth === true,
  }
}

function seniorHealthNotices(rows) {
  return rows.filter(row => row.audience === '长者' && row.topic === '健康体检')
}

function matchedNotices(rows, preferences) {
  return preferences.seniorHealth ? seniorHealthNotices(rows) : []
}

function initialBrief(brief) {
  if (brief.status === 'correction_present') return { ...brief, points: [], speech_text: '', speech_token: '' }
  const source = brief.speech_mode === 'source_fallback'
  if (brief.intro_mode === 'full_source' || (source && brief.intro_mode !== 'source_extract')) {
    return { ...brief, points: [], speech_text: '', speech_token: '', message: '暂没有可核对的简版，请主动查看通知原文。' }
  }
  if (source || brief.intro_token || brief.intro_text) {
    return { ...brief, points: brief.intro_points || [], speech_text: brief.intro_text || '', speech_token: brief.intro_token || '' }
  }
  return brief.status === 'approved' ? brief : { ...brief, points: [], speech_text: '', speech_token: '' }
}

function briefPoints(brief) {
  const points = (brief.points || []).filter(point => typeof point?.text === 'string' && point.text.trim())
  return points.map(({ text, citations }, index) => {
    const schedule = /\d{1,2}月\d{1,2}日|\d{1,2}[:：]\d{2}|上午|下午|服务中心|大厅/.test(text)
    const label = schedule ? '时间地点' : /携带|带上|证件|材料/.test(text) ? '材料' :
      /面向|周岁|参加对象/.test(text) ? '对象' : '通知要点'
    const sources = (citations || []).map(reference => ({
      paragraph: reference.paragraph,
      url: noticeLink({ ...reference, sources_signature: brief.sources_signature }),
    }))
    return { index, text, label, schedule, sources }
  })
}

function readingParagraphs(texts) {
  const joined = texts.filter(text => typeof text === 'string' && text.trim()).map(text => {
    const clean = text.trim()
    return /[。！？!?；;.]$/.test(clean) ? clean : clean + '。'
  }).join('')
  if (!joined) return []
  if (joined.length <= 260) return [joined]
  const sentences = joined.match(/[^。！？!?；;]+[。！？!?；;]*|[。！？!?；;]+/g) || [joined]
  const paragraphs = []
  let paragraph = ''
  for (const sentence of sentences) {
    if (paragraph && paragraph.length + sentence.length > 180) {
      paragraphs.push(paragraph)
      paragraph = ''
    }
    paragraph += sentence
  }
  if (paragraph) paragraphs.push(paragraph)
  return paragraphs
}

function noticeLink(reference) {
  const scope = /^[0-9a-f]{64}$/.test(reference.sources_signature || '') ? '&scope=' + reference.sources_signature : ''
  return '/pages/detail/index?id=' + Number(reference.notice_id) +
    '&original=1&version=' + Number(reference.version) + '&paragraph=' + Number(reference.paragraph) + scope
}

module.exports = {
  preferenceKey, householdOptions, householdValues, voiceSamples,
  normalizePreferences, seniorHealthNotices, matchedNotices, initialBrief, briefPoints, readingParagraphs, noticeLink,
}
