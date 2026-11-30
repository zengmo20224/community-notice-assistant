function historyPresentation(record) {
  const status = record.clarification_status
  const statusText = status === 'withdrawn' ? '当前状态：已撤回，请勿按这条历史答复办理。'
    : status === 'active' ? '当前状态：正式补充说明仍有效，请核对适用范围。'
      : '当前无法核实这条补充说明的效力，请以最新通知为准。'
  const separateAnswer = record.clarification && record.answer?.trim() !== record.clarification.answer?.trim()
    ? record.answer || '' : ''
  return { ...record, statusText, separateAnswer }
}

function publicClarificationError(status) {
  if (status === 404 || status === 410) return '当前没有可查的正式说明，请以最新通知为准。'
  if (status === 409) return '引用的通知版本已有更新，请以最新通知为准。'
  if (status === 401 || status === 403) return '当前没有权限查看这条正式说明。'
  return '暂时无法读取正式补充说明，请稍后重试。'
}

function historyError(status) {
  if (status === 401 || status === 403) return '请登录原提问账户后查看。'
  if (status === 404) return '当前账户找不到这条问答记录。'
  return '暂时无法核验问答记录，请稍后重试。'
}

module.exports = { historyPresentation, historyError, publicClarificationError }
