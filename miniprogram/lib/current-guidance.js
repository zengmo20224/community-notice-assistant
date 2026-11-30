const { noticeLink } = require('./community')
const names={time:'办理时间',place:'办理地点',materials:'携带材料',action:'办理事项',exception:'特别说明'}
function presentGuidance(guide) {
  const signature=guide.sources_signature
  const links=refs=>refs.filter(ref=>ref && ref.notice_id && ref.version && ref.paragraph)
    .map(ref=>({paragraph:ref.paragraph,url:noticeLink({...ref,sources_signature:signature})}))
  const choose=guide.status==='select_building'
  const restricted=Boolean(guide.lifecycle_restricted)
  const states=guide.lifecycle?.results || []
  const sources=links(states.map(state=>state.citation))
  const points=(choose || restricted ? [] : guide.check_points || []).map(point=>{
    const current=point.current || {}
    const label=names[point.field] || '办理提示'
    const pending=point.status==='pending'
    return {label:label+(point.status==='changed'?' · 已更正':pending?' · 待核实':''),
      text:pending?'这一项请向社区核实。':current.display_value || current.value || '',
      sources:pending?[]:links(current.citations || [current.citation])}
  }).filter(point=>point.text)
  return {message:guide.message || guide.lifecycle?.message || '',points,sources,
    buildings:choose?guide.buildings || []:[],restricted}
}
module.exports={presentGuidance}