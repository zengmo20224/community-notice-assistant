export function canSelectRuleHelp(row) {
  return row.purpose === 'notice_rule' && !row.group_id && !row.reply && !row.callback_phone &&
    (row.state === 'pending' || (row.state === 'claimed' && Boolean(row.assigned_to_me)))
}

export function sameRuleNotice(first, second) {
  return first.notice_id === second.notice_id && first.notice_version === second.notice_version &&
    first.sources_signature === second.sources_signature
}

export function canGroupHelp(rows) {
  const [first] = rows
  return rows.length >= 2 && rows.length <= 10 && new Set(rows.map(row => row.id)).size === rows.length &&
    rows.every(row => canSelectRuleHelp(row) && sameRuleNotice(first, row))
}
