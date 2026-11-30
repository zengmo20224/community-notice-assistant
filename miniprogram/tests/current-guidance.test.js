const test = require('node:test')
const assert = require('node:assert/strict')
const { presentGuidance } = require('../lib/current-guidance')
const ref={notice_id:7,version:1,paragraph:2,text:'请从北门进。'}
test('已核对的变更有逐段出处，未明确项只显示核实提示',()=>{
 const model=presentGuidance({check_points:[
    {field:'place',status:'changed',current:{value:'从北门进',citation:ref}},
    {field:'materials',status:'pending',previous:{value:'旧资料'}}
 ]})
 assert.match(model.points[0].label,/已更正/)
 assert.match(model.points[0].sources[0].url,/id=7.*paragraph=2/)
 assert.doesNotMatch(JSON.stringify(model),/旧资料/)
})
test('暂停提示优先，不展示原地点；选楼栋时保留选择和提示',()=>{
 const model=presentGuidance({lifecycle_restricted:true,message:'3号楼先别去',lifecycle:{results:[{status:'paused',citation:ref}]},
 check_points:[{field:'place',status:'confirmed',current:{value:'东门'}}]})
 assert.equal(model.message,'3号楼先别去')
 assert.equal(model.points.length,0)
 assert.equal(model.sources[0].paragraph,2)
 const split=presentGuidance({status:'select_building',buildings:['3号楼','4号楼']})
 assert.equal(split.buildings.length,2)
})