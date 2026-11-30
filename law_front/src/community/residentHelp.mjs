let draft

export function prepareHelp(noticeId, question, token, purpose) {
  draft = { noticeId: String(noticeId), question, token, purpose }
}

export function consumeHelpQuestion(noticeId, token, onPurpose) {
  if (draft?.noticeId !== noticeId) return ''
  const owned = draft.token === token
  const question = draft.question
  if (owned) onPurpose?.(draft.purpose)
  draft = undefined
  return owned ? (question || '') : ''
}

export function newHelpId() {
  return crypto.randomUUID?.() || 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, digit => {
    const byte = crypto.getRandomValues(new Uint8Array(1))[0]
    return (digit === 'x' ? byte & 15 : (byte & 3) | 8).toString(16)
  })
}
