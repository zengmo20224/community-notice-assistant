import { setTimeout as delay } from 'node:timers/promises';
import { parseArgs } from 'node:util';
import { pathToFileURL } from 'node:url';

const failureStates = new Set(['model_unavailable','model_unconfigured','invalid_evidence','context_too_large']);
const eligible = (status, retryFailures) => status === 'not_generated' || (retryFailures && failureStates.has(status));
const key = row => `/api/staff/notices/${row.id}/senior-brief`;
const summary = row => ({ id:row.id, version:row.version, title:row.title });

async function waitForResult(call,path,row,sleep,timeoutMs) {
  const until = Date.now() + timeoutMs;
  do {
    await sleep(2000);
    const result = await call(path);
    if (result.version !== row.version) return {...summary(row),status:result.status,action:'version_changed'};
    if (result.status !== 'pending') return {...summary(row),status:result.status,action:'submitted'};
  } while(Date.now() < until);
  return {...summary(row),status:'pending',action:'timeout'};
}

export async function runBatch({call, execute=false, retryFailures=false, staff=true, sleep=delay, timeoutMs=240000}) {
  const notices=await call('/api/notices');
  if(!Array.isArray(notices)) throw new Error('Unexpected notices response');
  if(execute && !staff) throw new Error('Staff credentials required');
  const rows=[];
  let submissions=0;
  for(const row of notices) {
    if(!Number.isSafeInteger(row.id)||!Number.isSafeInteger(row.version)) throw new Error('Invalid notice identity');
    const path=staff?key(row):`/api/notices/${row.id}/senior-brief`;
    const current=await call(path).catch(error=>{
      if(error.status===404)return {version:row.version,status:'withdrawn'};
      throw error;
    });
    const base={...summary(row),status:current.status};
    if(staff){
      const visible=await call("/api/notices/"+row.id+"/senior-brief").catch(error=>{
        if(error.status===404)return {version:row.version,status:'withdrawn'};
        throw error;
      });
      if(visible.version!==row.version){rows.push({...base,action:'version_changed'});continue;}
      if(['correction_present','withdrawn'].includes(visible.status)){rows.push({...base,status:visible.status,action:'lifecycle_protected'});continue;}
    }
    if(current.version!==row.version){rows.push({...base,action:'version_changed'});continue;}
    if(!eligible(current.status,retryFailures)){rows.push({...base,action:'skipped'});continue;}
    if(!execute){rows.push({...base,action:'eligible'});continue;}
    // Keep within the server's per-staff-account limit (8 retry attempts/minute).
    if(submissions>0) await sleep(8000);
    submissions++;
    try {
      await call(path+'/retry',{version:row.version});
      const result=await waitForResult(call,path,row,sleep,timeoutMs);
      rows.push(result);
      if(result.action==='timeout')break;
    }catch(error){
      if(error.status===404||error.status===409){rows.push({...base,action:'conflict'});continue;}
      // Unknown outcomes must not be blindly resubmitted. Re-run inventory instead.
      rows.push({...base,action:'interrupted',httpStatus:error.status??null});break;
    }
  }
  return { total:notices.length, processed:rows.length, rows };
}

async function main(){
  const {values}=parseArgs({options:{base:{type:'string',default:'http://127.0.0.1:8765'},execute:{type:'boolean'},'retry-failures':{type:'boolean'}}});
  const base=new URL(values.base);
  if(base.protocol!=='http:'||base.hostname!=='127.0.0.1'||base.pathname!=='/'||base.username||base.password||base.search||base.hash)throw new Error('Only an explicit local http://127.0.0.1:<port> base is accepted');
  let token=process.env.COMMUNITY_BATCH_TOKEN;
  async function call(path,body){
    const response=await fetch(new URL(path,base),{method:body?'POST':'GET',redirect:'error',signal:AbortSignal.timeout(15000),headers:{...(token&&{'Authorization':`Bearer ${token}`}),...(body&&{'Content-Type':'application/json'})},...(body&&{body:JSON.stringify(body)})});
    if(!response.ok)throw Object.assign(new Error(`HTTP ${response.status}: ${path}`),{status:response.status});
    const payload=await response.json();
    if(payload.success!==true)throw new Error(`API rejected: ${path}`);
    return payload.data;
  }
  const health=await call('/api/health');
  if(health.backend!=='spring-boot'||health.database!=='MySQL')throw new Error('Unexpected service');
  if(!token && process.env.COMMUNITY_BATCH_USERNAME && process.env.COMMUNITY_BATCH_PASSWORD){
    const loggedIn=await call('/api/auth/login',{username:process.env.COMMUNITY_BATCH_USERNAME,password:process.env.COMMUNITY_BATCH_PASSWORD});
    if(loggedIn.user?.role!=='admin')throw new Error('Staff account required');
    token=loggedIn.access_token;
  }
  if(token){const profile=await call('/api/auth/profile');if(profile.role!=='admin')throw new Error('Staff account required');}
  const {total,processed,rows}=await runBatch({call,execute:values.execute,retryFailures:values['retry-failures'],staff:Boolean(token)});
  console.log(JSON.stringify({mode:values.execute?'execute':'inventory',publicNotices:total,total,processed,rows},null,2));
  if(rows.some(row=>['interrupted','timeout','conflict','version_changed'].includes(row.action)||failureStates.has(row.status)))process.exitCode=2;
}
if(process.argv[1] && import.meta.url===pathToFileURL(process.argv[1]).href){main().catch(error=>{console.error(`Batch stopped: ${error.message}`);process.exitCode=1;});}


