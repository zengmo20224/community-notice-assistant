const RECEIPTS = 'community-listening-receipts-v1'
const STARTED = 'community-listening-started-v1'

export function listeningHistory(read, write) {
  function keys(name) {
    try {
      const value = JSON.parse(read(name))
      return Array.isArray(value) ? value.filter(key => typeof key === 'string') : []
    } catch {
      return []
    }
  }
  function append(name, entries) {
    const added = entries.filter(Boolean)
    write(name, JSON.stringify([...new Set([...keys(name).filter(key => !added.includes(key)), ...added])].slice(-1000)))
  }
  return {
    queueData: building => ({ building, receipts: keys(RECEIPTS), started: keys(STARTED) }),
    markStarted: item => append(STARTED, [item.playback_key, item.version_playback_key]),
    markCompleted: item => append(RECEIPTS, [
      item.receipt_key, item.base_receipt_key, item.version_receipt_key, ...(item.related_receipt_keys || []),
    ]),
  }
}
export const playbackStartEvent = 'community-playback-start'

