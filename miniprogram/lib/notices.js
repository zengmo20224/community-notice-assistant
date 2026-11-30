function suggestions(notice, clarifications) {
  return clarifications.filter(item => Number(item.version) === notice.version && item.standard_question)
}

function questionData(notice, text, building, date) {
  return {
    question: text.trim(), building: building.trim(), target_date: date,
    version: notice.version, sources_signature: notice.sources_signature,
  }
}

function recognizedQuestion(text) {
  return text.trim().slice(0, 500).replace(/。$/, '？')
}

const statusMessages = {
  model_unconfigured: '智能问答尚未配置，您仍可查看原文和社区已发布的澄清。',
  model_unavailable: '智能问答暂时不可用，请稍后再试。',
  invalid_evidence: '暂时无法核实答复依据，请查看原文。',
  clarification_conflict: '同一个问题有不同的已发布答复，请查看下方澄清并向社区核实。',
  conflict: '相关办理安排有冲突，请向社区工作人员核实。',
  select_building: '有多个办理批次，请选择您所在的楼栋后再问。',
  needs_clarification: '请核对楼栋和办理日期后再问。',
  redaction_required: '请删除姓名、电话、门牌号等个人信息后再问。',
  context_too_large: '通知原文过长，请查看通知原文或社区澄清。',
  unknown: '原文没有说明该楼栋或日期的安排。',
  insufficient_evidence: '当前公告资料无法确认这个问题，请向社区核实。',
}

function publishedDate(value) {
  if (typeof value !== 'string') return ''
  const date = /^\d{4}-\d{2}-\d{2}/.exec(value)?.[0] || ''
  if (!date || !/(?:Z|[+-]\d{2}:?\d{2})$/i.test(value)) return date
  const utc = Date.parse(value.replace(' ', 'T').replace(/(\.\d{3})\d+/, '$1'))
  return Number.isFinite(utc) ? new Date(utc + 8 * 60 * 60 * 1000).toISOString().slice(0, 10) : date
}

module.exports = { publishedDate, suggestions, questionData, recognizedQuestion, statusMessages }
