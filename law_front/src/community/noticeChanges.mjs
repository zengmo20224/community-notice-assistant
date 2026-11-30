export function noticeSnapshotKey(baseId) {
  return 'community-notice-snapshot:' + baseId
}

export function readingMarker({ base_id, base_version, sources_signature, as_of, sources }) {
  return { base_id, base_version, sources_signature, as_of, sources: sources.map(({ id, version }) => ({ id, version })) }
}

export function readNoticeSnapshot(value) {
  try {
    const snapshot = JSON.parse(value)
    if (Number.isInteger(snapshot?.base_id) && Number.isInteger(snapshot.base_version)
      && typeof snapshot.sources_signature === 'string' && typeof snapshot.as_of === 'string'
      && Array.isArray(snapshot.sources) && snapshot.sources.every(source =>
        Number.isInteger(source?.id) && Number.isInteger(source.version))) return snapshot
  } catch {
    // Disabled storage or a malformed local record is equivalent to a first visit.
  }
  return null
}

export function compareNoticeSnapshots(previous, current) {
  const empty = { verify: false, entries: [] }
  if (!current) return { status: 'unavailable', ...empty }
  if (!previous || previous.base_id !== current.base_id) return { status: 'first', ...empty }

  const oldSources = new Map(previous.sources.map(source => [source.id, source]))
  const currentIds = new Set(current.sources.map(source => source.id))
  let verify = previous.sources.some(source => !currentIds.has(source.id)) ||
    previous.base_version !== current.base_version
  const entries = []
  for (const source of current.sources) {
    const before = oldSources.get(source.id)
    const fields = source.fields || []
    if (!before || before.version !== source.version) {
      verify ||= Boolean(before)
      entries.push({ type: before ? 'updated' : 'added', source, fields })
      continue
    }
    const started = fields.filter(field => field.effective_from &&
      previous.as_of < field.effective_from && field.effective_from <= current.as_of)
    if (started.length) entries.push({ type: 'effective', source, fields: started })
  }
  verify ||= previous.sources_signature !== current.sources_signature &&
    !entries.some(entry => entry.type === 'added' || entry.type === 'updated')
  return { status: verify || entries.length ? 'changed' : 'unchanged', verify, entries }
}
