import {writeFileSync} from 'node:fs'
import {join} from 'node:path'
const escape = text => String(text).replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'})[c])
export function saveReport(folder,result) {
  const cases=[
    ['第一次听','1-第一次听','这位居民没播放过旧版。工作人员把3号楼的体检入口改为北门后，他第一次点开这份通知。',result.first],
    ['听过旧安排','2-听过旧版','这位居民在入口变更前已经开始收听，随后退出。再次点开时，系统单独播报有效变化。',result.changes],
    ['听过播错的简版','3-播错后的纠正','隔离演示中有一份历史简版误报最晚到场时间。工作人员修订后发出纠错，只有播放过该错误版本的人收到。',result.recall]
  ]
  const panels=cases.map(([label,file,scenario,item],i)=>`<section id="p${i}" ${i?'hidden':''}><div><h2>${label}</h2><p>${scenario}</p><h3>老人听到的话</h3><blockquote>${escape(item.text)}</blockquote><audio controls preload="none" src="${file}.mp3"></audio><p class="source">${item.sources.map(escape).join(' · ')}</p></div><figure><img src="${file}.png" alt="${label}的小程序实测截图"><figcaption>小程序编译页实测</figcaption></figure></section>`).join('')
  const labels=cases.map(([label],i)=>`<button aria-pressed="${i===0}" onclick="show(${i})">${label}</button>`).join('')
  const document=`<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>长者体检通知 · 收听实演</title><style>
  *{box-sizing:border-box}body{margin:0;color:#17392f;background:#f6f6ef;font:17px/1.7 system-ui,'Microsoft YaHei',sans-serif}main{max-width:980px;margin:auto;padding:42px 26px}header{border-bottom:1px solid #cdd7ce;padding-bottom:20px}h1{font-size:clamp(28px,4vw,43px);line-height:1.25;margin:.3em 0}h2{font-size:27px;margin:0}h3{font-size:17px;margin:24px 0 4px}nav{display:flex;gap:8px;flex-wrap:wrap;margin:22px 0}button{font:inherit;border:1px solid #adc2b5;background:white;border-radius:8px;padding:7px 13px;color:inherit;cursor:pointer}button[aria-pressed=true]{background:#245b49;color:white}section{display:grid;grid-template-columns:minmax(0,1fr) minmax(220px,34%);gap:26px;align-items:start;border:1px solid #d9dfd4;background:white;padding:24px;border-radius:12px}section[hidden]{display:none}blockquote{margin:8px 0 15px;border-left:4px solid #438267;padding:10px 16px;background:#f0f6f1;white-space:pre-line}figure{margin:0}img{border:1px solid #d9dfd4;width:100%}audio{width:100%}figcaption,.source,footer{color:#4d6058;font-size:14px}footer{margin-top:20px}@media(max-width:650px){main{padding:18px 12px}section{display:block;padding:16px}figure{max-width:320px;margin:20px auto 0}}</style><main><header><h1>同一份体检通知，三种收听情形</h1><div>青禾里社区长者免费体检</div></header><nav aria-label="收听情形">${labels}</nav>${panels}<footer>业务结果来自本机芋道服务和独立 MySQL。试听使用 Windows 普通话朗读服务端生成的播报词。未调用腾讯语音，未采集真人录音。 <a href="../适老简版云端审核/简版逐项核对.html">查看这份通知的逐项核对</a></footer></main><script>function show(index){document.querySelectorAll('audio').forEach(a=>a.pause());document.querySelectorAll('section').forEach((s,i)=>s.hidden=i!==index);document.querySelectorAll('nav button').forEach((b,i)=>b.setAttribute('aria-pressed',String(i===index)))}</script></html>`
  writeFileSync(join(folder,'收听实演.html'),document)
}

export function saveAuditReport(folder,result) {
  const names={time:'时间',place:'地点',materials:'材料',audience:'对象',conditions:'条件'}
  const states={verified:'通过',consistent:'通过',not_applicable:'不涉及',uncertain:'存疑',unavailable:'未能核实'}
  const sections=result.points.map((p,index)=>{
    const checks=Object.entries(names).map(([key,label])=>label+' · '+(states[p.checks[key]]||'未能核实')).join('　')
    return `<article><h2>原文第 ${p.paragraph} 段 · 第 ${index+1} 项</h2><p><strong>原文：</strong>${escape(p.quote)}</p><p><strong>实际采用：</strong>${escape(p.text)}</p><small>${p.review_status==='source_fallback'?'采用原句':'采用核对过的口语改写'}　｜　${escape(checks)}</small></article>`
  }).join('')
  writeFileSync(join(folder,'简版逐项核对.html'),`<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>体检通知 · 简版核对</title><style>html{background:#f6f6f0;color:#19392e;font:17px/1.7 system-ui,'Microsoft YaHei',sans-serif}main{max-width:850px;margin:auto;padding:28px 15px}h1{line-height:1.35}h2{font-size:18px;margin:0}p{margin:8px 0}article{background:white;margin:14px 0;padding:17px;border:1px solid #d2ded2;border-radius:10px}small{color:#466052}footer{margin:20px 0}</style><main><h1>长者体检通知的简版核对</h1><p>同一份七段正式通知。DeepSeek 对候选句核对时间、地点、材料、对象和条件，系统同时校验原文依据。“不涉及”表示该句没有这一类办事信息。</p>${sections}</main></html>`)
}
