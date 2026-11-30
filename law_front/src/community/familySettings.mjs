export const familyAudience = '长者'
export const familyTopic = '健康体检'
export const familyStorageKey = 'community-family-settings'

export function readFamilySettings(value) {
  let settings
  try {
    settings = JSON.parse(value)
  } catch {
    settings = null
  }
  return {
    household: ['senior', 'none'].includes(settings?.household) ? settings.household : '',
    health: settings?.health === true
  }
}

export function matchesFamilyHealth(notice, settings) {
  return settings.health === true &&
    notice.audience === familyAudience && notice.topic === familyTopic
}
