const { preferenceKey } = require('./community')
const seniorHome = '/pages/home/index'
const standardHome = '/pages/notices/index'
const key = preferenceKey + '.mode'

function homeFor(device = wx) {
  try { return device.getStorageSync(key) === 'senior' ? seniorHome : standardHome }
  catch { return standardHome }
}

function switchInterface(mode, device = wx) {
  const senior = mode === 'senior'
  try { device.setStorageSync(key, senior ? 'senior' : 'adult') }
  catch { device.showToast?.({ title: '本次可切换，下次需重新选择', icon: 'none' }) }
  device.reLaunch({ url: senior ? seniorHome : standardHome })
}

module.exports = { homeFor, switchInterface }
