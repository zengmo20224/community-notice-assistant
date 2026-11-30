const { apiBaseUrl } = require('../config')

const readPrefix = 'community.notice.read.v1.' + encodeURIComponent(apiBaseUrl.replace(/\/$/, '')) + '.'
const fields = { place: '办理地点', time: '办理时间', materials: '办理材料', action: '办理事项', exception: '例外条件' }

function validMarker(snapshot) {
  return Boolean(snapshot && Number.isInteger(snapshot.base_id) && Number.isInteger(snapshot.base_version) &&
    /^\d{4}-\d{2}-\d{2}$/.test(snapshot.as_of) && typeof snapshot.sources_signature === 'string' &&
    Array.isArray(snapshot.sources) && snapshot.sources.every(source =>
      source && Number.isInteger(source.id) && Number.isInteger(source.version)))
}

function validSnapshot(snapshot) {
  return validMarker(snapshot) && snapshot.sources.every(source => ['base', 'structured', 'text'].includes(source.kind) &&
    Array.isArray(source.effective_from) && Array.isArray(source.fields))
}

function readSnapshot(storage, id) {
  try {
    const snapshot = JSON.parse(storage.getStorageSync(readPrefix + id))
    return validMarker(snapshot) && snapshot.base_id === id ? snapshot : null
  } catch {
    return null
  }
}

function describe(source, asOf, entered = []) {
  const { id, title, kind, effective_from: dates, has_immediate_rules: immediate } = source
  const selected = entered.length ? source.fields.filter(rule => entered.includes(rule.effective_from)) : source.fields
  const scopes = [...new Set(selected.map(rule => [rule.building, fields[rule.field] || '办理安排'].filter(Boolean).join(' · ')).filter(Boolean))]
  const future = dates.filter(date => date > asOf)
  const applicable = immediate || dates.some(date => date <= asOf)
  const timing = kind === 'text' ? 'text' : entered.length ? 'effective' :
    future.length === 0 ? 'applicable' : applicable ? 'mixed' : 'future'
  return { id, version: source.version, kind, title, timing, scope: scopes.join('；'), date: (entered.length ? entered : future).join('、') }
}

function compareSnapshots(previous, current) {
  if (!validSnapshot(current)) return { state: 'unavailable', items: [], review: false }
  const corrections = current.sources.filter(source => source.kind !== 'base')
  if (!validMarker(previous) || previous.base_id !== current.base_id) {
    return { state: 'first', items: corrections.map(source => describe(source, current.as_of)), review: false }
  }
  const key = source => source.id + ':' + source.version
  const before = new Set(previous.sources.map(key))
  const after = new Set(current.sources.map(key))
  const added = current.sources.some(source => !before.has(key(source)))
  const items = current.sources.flatMap(source => {
    if (!before.has(key(source)) && source.kind !== 'base') return [describe(source, current.as_of)]
    if (!before.has(key(source))) return []
    const entered = source.effective_from.filter(date => date > previous.as_of && date <= current.as_of)
    return entered.length ? [describe(source, current.as_of, entered)] : []
  })
  const review = current.base_version !== previous.base_version || previous.sources.some(source => !after.has(key(source))) ||
    current.as_of < previous.as_of || (current.sources_signature !== previous.sources_signature && !added)
  return { state: items.length || review ? 'changed' : 'same', items, review }
}

function rememberSnapshot(storage, snapshot, previous) {
  if (!validSnapshot(snapshot)) return compareSnapshots(null, null)
  const baseline = previous === undefined ? readSnapshot(storage, snapshot.base_id) : previous
  const { base_id, base_version, as_of, sources_signature, sources } = snapshot
  const marker = { base_id, base_version, as_of, sources_signature, sources: sources.map(({ id, version }) => ({ id, version })) }
  try {
    storage.setStorageSync(readPrefix + base_id, JSON.stringify(marker))
  } catch {
    // Reading the announcement still works when local storage is unavailable.
  }
  return compareSnapshots(baseline, snapshot)
}

module.exports = { compareSnapshots, readSnapshot, rememberSnapshot }
