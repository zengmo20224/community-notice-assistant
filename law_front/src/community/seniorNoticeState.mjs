export function seniorNoticePath(id) {
  return '/senior/notices/' + encodeURIComponent(String(id))
}

export function seniorSourceLocation({ notice_id, version, paragraph }) {
  return { path: seniorNoticePath(notice_id), query: { view: 'source', version, paragraph } }
}

export function seniorQuestionPayload(notice, question, building, date, followupToken) {
  return {
    question, version: notice.version, sources_signature: notice.sources_signature,
    ...(building ? { building } : {}), ...(date ? { target_date: date } : {}),
    ...(followupToken ? { followup_token: followupToken } : {}),
  }
}

export function sameQuestionSources(result, notice) {
  return result.version === notice.version && result.sources_signature === notice.sources_signature
}

export function seniorFollowupToken(context, scope) {
  if (!context?.pending || !sameQuestionSources(context, scope)) return ''
  return ['account', 'noticeId', 'building', 'date'].every(key => context[key] === scope[key]) ? context.token : ''
}

export function originalPlaybackAvailable(notice, checked, playable, guided, sourceView = false) {
  return Boolean(sourceView && checked && !playable && !guided && !notice.corrections?.length)
}

export const seniorAnswerStatuses = Object.freeze({
  model_unconfigured: '智能问答暂不可用。可以查看通知原文，或找社区帮忙。',
  model_unavailable: '暂时查不到答复。可以再试一次，或找社区帮忙。',
  invalid_evidence: '暂时无法核实答复依据，请查看通知原文。',
  conflict: '相关安排有冲突，请找社区核实。',
  clarification_conflict: '补充说明有冲突，请找社区核实。',
  select_building: '请先选楼栋，再问一次。',
  needs_clarification: '请确认楼栋和办理日期，再问一次。',
  context_too_large: '通知太长，暂时无法回答。可以查看原文。',
  redaction_required: '请去掉姓名、电话等个人信息，再发送。',
  unknown: '通知没有说明所选楼栋或日期的办理安排。',
})
export function initialBrief(brief) {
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

export function readingParagraphs(points = []) {
  const paragraphs = []
  let current = ''
  for (const { text } of points) {
    if (!text) continue
    if (current && current.length + text.length > 260) {
      paragraphs.push(current)
      current = ''
    }
    current += text
  }
  if (current) paragraphs.push(current)
  return paragraphs
}

