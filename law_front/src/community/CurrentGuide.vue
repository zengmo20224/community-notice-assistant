<template>
  <section class="panel reading" aria-labelledby="current-guide-title">
    <h2 id="current-guide-title">当前办理指引</h2>
    <label v-if="choices.length">要查哪一栋？
      <select :value="building" @change="selectBuilding($event.target.value)">
        <option value="">请选择</option><option v-for="item in choices" :key="item">{{ item }}</option>
        <option value="other">其他楼栋</option>
      </select>
    </label>
    <form v-if="other" @submit.prevent="chooseOther"><label>楼号<input v-model="number" inputmode="numeric" pattern="[1-9][0-9]{0,3}" maxlength="4" required placeholder="如 4"></label><button type="submit">查看这栋</button></form>
    <p v-if="error" role="alert">{{ error }} <button type="button" @click="refresh++">重试</button></p>
    <p v-else-if="!guide" role="status">正在核对最新安排…</p>
    <template v-else>
      <p v-if="guide.message" role="status"><strong>{{ guide.message }}</strong></p>
      <p v-if="guide.lifecycle?.message && guide.lifecycle.message !== guide.message" role="status">
        <strong>{{ guide.lifecycle.message }}</strong>
      </p>
      <ul v-if="!guide.lifecycle_restricted && guide.status!=='select_building'" class="paragraphs">
        <li v-for="p in guide.check_points || []" :key="p.field">
          <strong>{{ fieldNames[p.field] || '办理提示' }}{{ p.status==='changed' ? ' · 已更正' : '' }}</strong>
          <p>{{ p.status==='pending' ? '请向社区核实这一项。' : p.current?.display_value || p.current?.value }}</p>
          <a v-for="ref in citations(p)" :key="ref.notice_id+'-'+ref.paragraph" :href="link(ref)">查看原文第 {{ ref.paragraph }} 段</a>
        </li>
      </ul>
      <template v-for="state in guide.lifecycle?.results || []" :key="state.item+'-'+state.building">
        <a v-if="state.citation" :href="link(state.citation)">查看办理状态依据 · 第 {{ state.citation.paragraph }} 段</a>
      </template>
    </template>
  </section>
</template>
<script setup>
import { ref, watch } from 'vue'
import { request, fieldNames } from './communityApi'
const props=defineProps({notice:Object,building:String,date:String})
const emit=defineEmits(['building'])
const other=ref(false),number=ref('')
function selectBuilding(value){other.value=value==='other';if(!other.value) emit('building',value)}
function chooseOther(){if(/^[1-9][0-9]{0,3}$/.test(number.value)){const b=number.value+'号楼';choices.value=[...new Set([...choices.value,b])];other.value=false;emit('building',b)}}
const guide=ref(null), error=ref(''), choices=ref([]), refresh=ref(0)
function citations(p){return p.status==='pending'?[]:p.current?.citations || (p.current?.citation?[p.current.citation]:[])}
function link(ref){return '/notices/'+ref.notice_id+'?source=1&version='+ref.version+'&paragraph='+ref.paragraph}
watch(()=>[props.notice.id,props.notice.sources_signature,props.building,props.date,refresh.value],async(_,last,onCleanup)=>{
  const controller=new AbortController()
  onCleanup(()=>controller.abort())
  guide.value=null;error.value=''
  if(!last || last[0]!==props.notice.id || last[1]!==props.notice.sources_signature) choices.value=[]
  const params=new URLSearchParams({intent:'overview',version:props.notice.version,sources_signature:props.notice.sources_signature,
    building:props.building || '',date:props.date || ''})
  try {
    const data=await request('/api/notices/'+props.notice.id+'/guide?'+params,{signal:controller.signal})
    if(controller.signal.aborted) return
    if(data.version!==props.notice.version || data.sources_signature!==props.notice.sources_signature) throw new Error('通知已更新，请刷新后查看。')
    guide.value=data
    if(data.buildings?.length) choices.value=[...new Set([...data.buildings,...(props.building?[props.building]:[])])]
  }catch(err){if(!controller.signal.aborted) error.value=err.message}
},{immediate:true})
</script>
