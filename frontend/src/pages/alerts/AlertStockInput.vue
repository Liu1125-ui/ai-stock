<script setup lang="ts">
import {ref, watch, onBeforeUnmount} from 'vue'
import {searchInstruments,type Instrument} from '../../api/market'
const model=defineModel<string>({required:true})
const props=defineProps<{disabled:boolean;inputId?:string}>()
const matches=ref<Instrument[]>([]),active=ref(-1),hint=ref(''),picked=ref<Instrument>()
let seq=0,timer:ReturnType<typeof setTimeout>|undefined
function close(){
 seq++
 clearTimeout(timer)
 matches.value=[]
 active.value=-1
 hint.value=''
}
watch(model,value=>{if(value!==picked.value?.instrumentId)picked.value=undefined})
watch(()=>props.disabled,close)
onBeforeUnmount(close)
function search(value:string){
 close()
 picked.value=undefined
 const q=value.trim()
 model.value=/^(sh|sz)\d{6}$/i.test(q)?q.toUpperCase():value
 if(!q||props.disabled)return
 const current=seq
 hint.value='正在查找…'
 timer=setTimeout(async()=>{
  try{
   const result=await searchInstruments(q,1,20,{category:'STOCK'})
   if(current!==seq)return
   matches.value=result.items.filter(i=>/^(SH|SZ)\d{6}$/.test(i.instrumentId)&&i.listingStatus==='ACTIVE'&&(!i.category||i.category==='STOCK')).slice(0,6)
   hint.value=matches.value.length?'':'未找到匹配的沪深股票'
  }catch{if(current===seq)hint.value='查询暂不可用，可输入完整股票代码'}
 },250)
}
function choose(item:Instrument){
 if(props.disabled||!matches.value.includes(item))return
 close()
 picked.value=item
 model.value=item.instrumentId
}
function key(e:KeyboardEvent){
 if(e.isComposing||e.keyCode===229)return
 const n=matches.value.length
 if(e.key==='Escape'){close();return}
 if(e.key==='Enter'){
  e.preventDefault()
  const item=matches.value[active.value]??matches.value[0]
  if(item)choose(item)
 }else if(n&&(e.key==='ArrowDown'||e.key==='ArrowUp')){
  e.preventDefault()
  active.value=e.key==='ArrowDown'?(active.value+1)%n:active.value<=0?n-1:active.value-1
 }
}
</script>
<template>
 <div class="stock-picker">
  <el-input :id="props.inputId||'alert-stock'" :model-value="picked?picked.displayName+' · '+picked.instrumentId:model" :disabled="disabled"
   placeholder="输入股票名称或代码" aria-label="股票名称或代码" role="combobox" aria-autocomplete="list"
   :aria-expanded="!!matches.length" aria-controls="alert-options" :aria-activedescendant="active>=0?'alert-opt-'+active:undefined"
   maxlength="48" clearable @input="search" @keydown="key" @blur="close" @compositionstart="close"
   @focus="!picked && model && search(model)" />
  <div v-if="matches.length" id="alert-options" role="listbox" aria-label="匹配股票">
   <button v-for="(item,i) in matches" :id="'alert-opt-'+i" :key="item.instrumentId" role="option" :aria-selected="active===i"
    type="button" tabindex="-1" @mousedown.prevent @click="choose(item)">{{item.displayName}} <span>{{item.instrumentId}}</span></button>
  </div>
  <small role="status">{{hint}}</small>
 </div>
</template>
<style scoped>
.stock-picker{position:relative;width:100%}
[role=listbox]{position:absolute;z-index:15;top:100%;left:0;right:0;background:light-dark(white,#172231);border:1px solid #d8e2ef;border-radius:8px;box-shadow:0 6px 20px #172c501a}
button{display:flex;justify-content:space-between;flex-wrap:wrap;background:none;color:light-dark(#183456,#a8cfff);border:0;padding:11px 12px;width:100%;font:inherit;cursor:pointer}
button:hover,button[aria-selected=true]{background:light-dark(#edf4ff,#22334b);color:light-dark(#2455bf,#a8cfff)}
span,small{color:light-dark(#526684,#a8cfff)}
small:empty{display:none}
</style>
