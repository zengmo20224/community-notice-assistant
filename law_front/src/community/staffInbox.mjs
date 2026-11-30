export function inboxStatus(row) {
  if (row.status === 'merged') return 'merged'
  if (row.status === 'published') {
    return row.is_public === true ? 'published' : 'inactive'
  }
  if (row.eligible !== false && ['pending', 'draft'].includes(row.status)) return row.status
  return 'inactive'
}

export function inboxOverview(rows) {
  const seen = new Set()
  const counts = { all: 0, pending: 0, draft: 0, merged: 0, published: 0, inactive: 0 }
  const entries = []
  for (const row of rows) {
    if (seen.has(row.id)) continue
    seen.add(row.id)
    const status = inboxStatus(row)
    counts[status] += 1
    entries.push({ status, row })
  }
  return { entries, counts: { ...counts, all: entries.length } }
}

export function filterInbox(inbox, status) {
  return inbox.entries.filter(entry => status === 'all' || entry.status === status).map(entry => entry.row)
}

export function clarificationReadyForApproval(row, dirty) {
  return !row?.reissued_from_id || (row.status === 'draft' && !dirty)
}
