import { test } from 'node:test';
import assert from 'node:assert/strict';
import { runBatch } from './backfill-senior-briefs.mjs';
const fixture = [
  {id: 1, version: 1}, {id: 2, version: 2}, {id: 3, version: 1},
  {id: 4, version: 1}, {id: 5, version: 1}, {id: 6, version: 1}
];
function mock() {
  const statuses = ['correction_present','approved','pending_review','not_generated','pending','invalid_evidence'];
  const calls = [];
  return { calls, call: async (path, body) => {
    if (path === '/api/notices') return fixture;
    const id = Number(path.match(/notices\/(\d+)/)[1]);
    if (body) { calls.push({id, body}); statuses[id-1] = 'pending_review'; return {status:'pending',version:fixture[id-1].version}; }
    return { id, version: fixture[id-1].version, status: statuses[id-1] };
  }};
}
test('dry-run is read-only and accounts for all public items', async () => {
  const {call,calls}=mock();
  const {rows}=await runBatch({call});
  assert.equal(rows.length,6);
  assert.equal(rows[3].action,'eligible');
  assert.equal(rows[5].action,'skipped');
  assert.deepEqual(calls,[]);
});
test('execute generates only missing briefs; re-running preserves existing drafts',async()=>{
  const {call,calls}=mock();
  const options={call,execute:true,sleep:async()=>{}};
  const {rows}=await runBatch(options);
  assert.deepEqual(calls,[{id:4,body:{version:1}}]);
  assert.equal(rows[3].status,'pending_review');
  await runBatch(options);
  assert.equal(calls.length,1);
});
test('explicit retry failures never overwrites approval or drafts',async()=>{
  const {call,calls}=mock();
  await runBatch({call,execute:true,retryFailures:true,sleep:async()=>{}});
  assert.deepEqual(calls.map(row=>row.id),[4,6]);
});
test('version mismatch and rejected mutation do not retry automatically',async()=>{
  const {call,calls}=mock();
  const {rows}=await runBatch({execute:true,call:async(path,body)=>{
    if(path.includes('/4/') && body) throw Object.assign(new Error('Conflict'),{status:409});
    if(path.includes('/6/'))return {id:6,version:2,status:'not_generated'};
    return call(path,body);
  },sleep:async()=>{}});
  assert.equal(rows[3].action,'conflict');
  assert.equal(rows[5].action,'version_changed');
  assert.equal(calls.length,0);
});
test('staff generation skips resident lifecycle protection',async()=>{
  const {call,calls}=mock();
  const {rows}=await runBatch({execute:true,call:async(path,body)=>{
    if(path==='/api/notices/4/senior-brief')return {id:4,version:1,status:'correction_present'};
    return call(path,body);
  },sleep:async()=>{}});
  assert.equal(rows[3].action,'lifecycle_protected');
  assert.equal(calls.length,0);
});
test('timeout reports full inventory count and actual processed count',async()=>{
  const {call}=mock();
  let timeoutSubmitted=false;
  const result=await runBatch({execute:true,timeoutMs:0,sleep:async()=>{},call:async(path,body)=>{
    if(path.includes('/4/') && body){timeoutSubmitted=true;return {status:'pending',version:1};}
    if(path.includes('/4/') && !body) {
      if(path.endsWith('/retry'))throw new Error('Unexpected retry');
      return {id:4,version:1,status:timeoutSubmitted?'pending':'not_generated'};
    }
    return call(path,body);
  },});
  assert.equal(result.total,6);
  assert.equal(result.processed,4);
  assert.equal(result.rows[3].action,'timeout');
});


