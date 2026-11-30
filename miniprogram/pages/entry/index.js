const { homeFor } = require('../../lib/resident-interface')
Page({
  data: { failed: false },
  onLoad() { this.enter() },
  enter() {
    wx.reLaunch({ url: homeFor(), fail: () => this.setData({ failed: true }) })
  }
})
