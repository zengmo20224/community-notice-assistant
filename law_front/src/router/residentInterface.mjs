export const interfaceKey = 'community-resident-interface'

export function prefersSeniorHome(route, preference) {
  return preference === 'senior' && route.path === '/' && !route.hash && !Object.keys(route.query).length
}

export function interfaceTarget(route) {
  const id = route.params?.id
  const query = route.query || {}
  const fromSenior = route.name === 'SeniorNotice'
  const source = fromSenior ? query.view === 'source' : route.name === 'NoticeDetail' && query.source === '1'
  if (source && /^\d+$/.test(query.version) && !query.questionRecord && !query.clarification) {
    const params = new URLSearchParams(fromSenior ? { source: '1' } : { view: 'source' })
    params.set('version', query.version)
    if (/^\d+$/.test(query.paragraph)) params.set('paragraph', query.paragraph)
    return (fromSenior ? '/notices/' : '/senior/notices/') + id + '?' + params
  }
  if (fromSenior) return '/notices/' + id
  if (route.name === 'SeniorHome') return '/'
  if (route.name === 'NoticeDetail' && !Object.keys(route.query || {}).some(key => !['senior'].includes(key))) {
    return '/senior/notices/' + id
  }
  if (route.name === 'ResidentHelp' || route.name === 'ResidentAccount') {
    return { path: route.path, query: { ...query, senior: '1' }, hash: route.hash || '' }
  }
  return '/senior'
}
