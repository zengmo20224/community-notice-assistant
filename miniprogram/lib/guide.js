const chineseDigits = '零一二三四五六七八九'
const buildingPattern = /[0-9零〇一二两三四五六七八九十百]+\s*(?:号\s*)?[楼栋]/g

function normalizeBuilding(text) {
  const digits = text.replace(/\s*(?:号\s*)?[楼栋]$/, '').replace(/两/g, '二').replace(/〇/g, '零')
  if (/^\d+$/.test(digits)) return Number(digits) + '号楼'
  const result = [...digits].reduce(({ total, last }, digit) => {
    if (digit === '百' || digit === '十') return { total: total + (last || 1) * (digit === '百' ? 100 : 10), last: 0 }
    return { total, last: last * 10 + chineseDigits.indexOf(digit) }
  }, { total: 0, last: 0 })
  return (result.total + result.last) + '号楼'
}

function mentionedBuildings(text) {
  const matches = text.normalize('NFKC').match(buildingPattern) || []
  return [...new Set(matches.map(normalizeBuilding))]
}

function voiceBuildingChoices(text, selected) {
  const mentioned = mentionedBuildings(text)
  if (mentioned.length > 1) return [...new Set([selected, ...mentioned].filter(Boolean))]
  if (selected && mentioned.length && !mentionedBuildings(selected).includes(mentioned[0]) && selected !== mentioned[0]) {
    return [selected, ...mentioned]
  }
  return []
}

function replaceVoiceBuilding(text, selected) {
  const normalized = text.normalize('NFKC')
  return mentionedBuildings(normalized).length === 1 ? normalized.replace(buildingPattern, selected) : normalized
}

function questionIntent(question) {
  if (/代办|替.{0,5}办|代理|复印件|能否|可不可以|能不能|必须|是否|例外|取消|延期|推迟|不需要|不用|不必|无需|不带|如果|假如|除外|改到哪里后/.test(question)) return ''
  if (/(?:[0-9一二三四五六七八九十]+\s*[日月号点]|星期|明天|后天|下周|上午|下午)/.test(question.replace(buildingPattern, ''))) return ''
  if (/(?:哪里|哪儿|哪栋|哪些|什么时候|几点|哪天|什么).*(?:哪里|哪儿|哪栋|哪些|什么时候|几点|哪天|什么)/.test(question)) return ''
  if (/哪里办|哪儿办|在哪办|去哪里|去哪儿|办理地点|在哪儿|在哪里/.test(question)) return 'place'
  if (/带什么|带哪些|带啥|需要什么材料|所需材料/.test(question)) return 'materials'
  if (/什么时候办|哪天办|几点办|办理时间/.test(question)) return 'time'
  return ''
}

const helpStatuses = new Set([
  'unknown', 'insufficient_evidence', 'conflict', 'clarification_conflict', 'partial',
  'model_unconfigured', 'model_unavailable', 'invalid_evidence', 'unanswered',
])
const guideQuestions = { overview: '请确认这条公告的办理安排。', place: '请确认办理地点。', materials: '请确认需要携带的材料。', time: '请确认办理时间。' }

module.exports = { voiceBuildingChoices, mentionedBuildings, replaceVoiceBuilding, questionIntent, helpStatuses, guideQuestions }
