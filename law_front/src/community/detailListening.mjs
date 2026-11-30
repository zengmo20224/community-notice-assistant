export function listeningModeLabels(mode) {
  if (mode === 'current_arrangement') return { play: '听当前安排', title: '当前办理安排', text: '当前安排' }
  if (mode === 'brief_recall') return { play: '听纠错说明', title: '之前的播报已更正', text: '纠错说明' }
  return { play: '听最新变化', title: '这条通知有新变化', text: '最新变化' }
}
