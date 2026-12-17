<script setup lang="ts">
import {monitors,saveMonitors} from './monitor'
import {ref,watch,onUnmounted} from 'vue'
import {daily} from '../api/market'
import {signals} from './userTools'
const props=defineProps<{id:string;owner:string}>(),msg=ref(''),busy=ref(false)
const list=ref(monitors(props.owner))
function load(){list.value=monitors(props.owner)}
window.addEventListener('stock:monitor-list',load)
onUnmounted(()=>window.removeEventListener('stock:monitor-list',load))
function toggle(id:string){
 const all=monitors(props.owner)
 const removing=all.some(x=>x.id===id)
 if(!removing&&all.length>=6){msg.value='每个标签页最多跟踪六只股票';return}
 try{
  saveMonitors(props.owner,removing?all.filter(x=>x.id!==id):[...all,{id,date:'',result:'等待检查',seen:''}])
  if(!removing)window.dispatchEvent(new Event('stock:scan-now'))
 }catch{msg.value='无法保存本次会话的跟踪设置'}
}
let seq=0
watch(()=>props.id,()=>{seq++;msg.value='';busy.value=false})
async function check(){
 const n=++seq
 busy.value=true
 try{
  const r=await daily(props.id)
  if(n!==seq)return
  const bars=[...r.bars].sort((a,b)=>a.date.localeCompare(b.date))
  msg.value=!bars.length||r.missingTradingDates.length?'日线缺失，暂不判断':r.instrumentId+' · 截至 '+bars.at(-1)!.date+' · '+signals(bars).join('，')
 }catch{if(n===seq)msg.value='读取失败，请稍后重试'}finally{if(n===seq)busy.value=false}
}
</script>
<template><details style="margin:18px 0"><summary>均线、放量与区间突破检查</summary>
<p>使用上方选定股票的已发布日线。检查最近 21 个正常交易日：MA5 与 MA20 交叉、成交量是否达到前五日均量的两倍（不含当日）、连续 3 个交易日收盘上涨或下跌、收盘是否突破前 20 日最高价/最低价（历史窗口均不含当日）。跟踪仅在本标签页登录期间运行，每 15 分钟检查最新日线。首次会提示最新一期信号，每只股票每日最多提示一次，不发送邮件，不自动下单。</p>
<button :disabled="busy||!/^(SH|SZ)[0-9]{6}$/.test(id)" @click="check">{{busy?'检查中…':'检查所选沪深股票'}}</button>
<button v-if="/^(SH|SZ)[0-9]{6}$/.test(id)&&!list.some(x=>x.id===id)" @click="toggle(id)">在本标签页跟踪</button>
<p v-for="item in list" :key="item.id">{{item.id}} · {{item.date}} {{item.result}} <button @click="toggle(item.id)">停止跟踪</button></p>
<p role="status">{{msg}}</p></details></template>
