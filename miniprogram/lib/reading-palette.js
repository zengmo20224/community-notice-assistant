function setReadingPalette(native, seniorMode) {
  const backgroundColor = seniorMode ? '#FAF8F2' : '#F7F8F5'
  native.setNavigationBarColor?.({ foregroundColor: '#000000', backgroundColor })
  native.setBackgroundColor?.({
    backgroundColor,
    backgroundColorTop: backgroundColor,
    backgroundColorBottom: backgroundColor,
  })
}

module.exports = { setReadingPalette }
