<script setup lang="ts">
import {computed,ref,onBeforeUnmount} from 'vue'
import {request} from '../../api/auth'
interface Week {
 weekStart:string;weekEnd:string;days:number
 alerts:number|null
 verifiedPoints:number|null;verifiedFull:number|null;verifiedPartial:number|null
 lastDay:string|null;lastDayCovered:number|null;lastDayTotal:number|null
 startEquityFen:number|null;endEquityFen:number|null;netFlowFen:number|null
 weekReturnPercent:number|null;state:string;reason:string
}
interface Digest {
 settings:{enabled:boolean;mail:boolean;simulation:boolean;verification:boolean;state:string}
 ready:boolean
 items:{day:string;body:string;delivery:string}[]
 weekly:Week[]
}
const labels:Record<string,string>={OFF:'未订阅',WAITING:'等待收盘数据',READY:'已生成',PARTIAL:'等待补齐行情',RETRY:'读取失败，稍后自动重试',EMPTY:'尚无沪深自选',DISABLED:'账号已停用',NO_MAIL:'邮箱或邮件服务不可用',NONE:'未发送',ACCEPTED:'邮件服务器已接受',UNKNOWN:'投递待确认，不自动重发',REJECTED:'邮件未被接受'}
const weekLabels:Record<string,string>={AVAILABLE:'可计算',INSUFFICIENT_DATA:'净值日不足，未计算',UNAVAILABLE:'未计算'}
const data=ref<Digest>(),open=ref(false),busy=ref(false),enabled=ref(false),mail=ref(false),simulation=ref(false),verification=ref(true),note=ref('')
const weekly=computed<Week[]>(()=>data.value?.weekly??[])
let active=true
onBeforeUnmount(()=>{active=false})
async function sync(write=false){
 if(busy.value)return
 busy.value=true
 note.value=''
 try{
  // enabled=false 时按契约不要求 simulation/verification，旧请求形态保持可用；开启时显式提交四项开关。
  const payload=enabled.value?{enabled:true,mail:enabled.value&&mail.value,simulation:simulation.value,verification:verification.value}:{enabled:false,mail:false}
  const result=write?await request<Digest>('/messages/closing','POST',payload):await request<Digest>('/messages/closing')
  if(!active)return
  data.value=result
  enabled.value=result.settings.enabled
  mail.value=result.settings.mail
  simulation.value=result.settings.simulation??false
  verification.value=result.settings.verification??true
  if(write)note.value='订阅设置已保存。'
 }catch{note.value=write?'保存结果待确认，请刷新设置后再操作。':'复盘读取失败，请重试。'}
 finally{busy.value=false}
}
function toggle(){open.value=!open.value;if(open.value)void sync()}
function money(fen:number|null){return fen==null?'—':(fen/100).toFixed(2)+' 元'}
function verifiedText(week:Week){
 if(week.verifiedPoints==null)return '未统计'
 return `已核验 ${week.verifiedPoints} 点（5/5 完整 ${week.verifiedFull??0} 条、部分 ${week.verifiedPartial??0} 条）`
}
function coverageText(week:Week){
 return week.lastDay&&week.lastDayCovered!=null&&week.lastDayTotal!=null?`${week.lastDay} 覆盖 ${week.lastDayCovered}/${week.lastDayTotal} 只`:'—'
}
function equityText(week:Week){
 if(week.startEquityFen==null||week.endEquityFen==null)return '无模拟净值'
 const flow=week.netFlowFen==null?'':`（净现金流 ${money(week.netFlowFen)}）`
 return `${money(week.startEquityFen)} → ${money(week.endEquityFen)}${flow}`
}
function weekReturnText(week:Week){
 if(week.weekReturnPercent!=null)return `${week.weekReturnPercent.toFixed(2)}%`
 const label=weekLabels[week.state]??week.state
 return week.reason?`${label}：${week.reason}`:label
}
</script>
<template>
 <section class="digest">
  <button type="button" :aria-expanded="open" @click="toggle">后台收盘复盘与邮件订阅</button>
  <div v-if="open">
   <p>北京时间工作日 20:00 至次日 08:00 每 15 分钟检查一次。关闭网页后仍可生成，需服务器持续运行。无当日行情时等待更新。</p>
   <form v-if="data" @submit.prevent="sync(true)">
    <label><input type="checkbox" v-model="enabled" data-testid="enabled-toggle" :disabled="busy" @change="!enabled && (mail=false)"> 为我的沪深自选生成站内复盘</label>
    <label><input type="checkbox" v-model="mail" data-testid="mail-toggle" :disabled="busy||!enabled||!data.ready"> 行情齐全后发送至已验证邮箱，每个交易日最多一封<small v-if="!data.ready" class="digest-warn">（邮件服务未就绪，暂不可开启）</small></label>
    <label><input type="checkbox" v-model="simulation" data-testid="simulation-toggle" :disabled="busy||!enabled"> 在复盘中加入模拟表现（模拟总资产、总收益率、已实现盈亏；不可用时写明原因，不以 0 冒充）</label>
    <label><input type="checkbox" v-model="verification" data-testid="verification-toggle" :disabled="busy||!enabled"> 在复盘中加入预测核验摘要（当日目标核验点数与 5/5 完整、部分、未核验条数）</label>
    <p>邮件包含自选涨跌统计、价格与涨跌幅预警条数；开启核验摘要或模拟表现后一并包含。关闭对应开关时，相应内容不进入正文与结构化指标。关闭订阅保留历史，已提交的邮件无法撤回。</p>
    <p v-if="!data.ready">当前邮件服务未就绪。</p>
    <button :disabled="busy">保存订阅</button>
    <span> 当前状态 · {{labels[data.settings.state]}}</span>
   </form>
   <button type="button" :disabled="busy" @click="sync()">{{busy?'处理中…':'刷新设置与复盘'}}</button>
   <p v-if="note" aria-live="polite" :class="note.includes('已保存')?'digest-ok':'digest-warn'">{{note}}</p>
   <p v-if="data&&!data.items.length">尚无后台复盘记录。</p>
   <article v-for="item in data?.items" :key="item.day"><p>{{item.body}}</p><small>邮件 · {{labels[item.delivery]}}</small></article>
   <section v-if="data" class="weekly" aria-labelledby="weekly-title">
    <h3 id="weekly-title">最近交易周汇总（周一至周五）</h3>
    <p class="hint">按实际已生成的复盘日聚合，节假日与未生成日期不补造。周收益按周内最早与最晚模拟净值及净现金流计算，不累加日收益；不足两个净值日或起始净值为 0 时不计算并说明原因。每周汇总只在站内展示，不发送邮件。</p>
    <p v-if="!weekly.length" data-testid="weekly-empty">尚无交易周汇总。</p>
    <article v-for="week in weekly" :key="week.weekStart" class="week" data-testid="weekly-item">
     <h4>{{week.weekStart}} 至 {{week.weekEnd}} · 已生成 {{week.days}} 天</h4>
     <ul>
      <li>预警触发：{{week.alerts==null?'—':week.alerts+' 条'}}</li>
      <li>预测核验：{{verifiedText(week)}}</li>
      <li>末日自选覆盖：{{coverageText(week)}}</li>
      <li>模拟净值：{{equityText(week)}}</li>
      <li>周收益：{{weekReturnText(week)}}</li>
     </ul>
    </article>
   </section>
  </div>
 </section>
</template>
<style scoped>
.digest-ok{color:light-dark(#156d42,#6ed8a6);font-weight:600}.digest-warn{color:light-dark(#a15c00,#ffd480);font-size:13px}
.digest{padding:14px 0;line-height:1.6;overflow-wrap:anywhere}
label,article{display:block;padding:8px 0}
article{border-top:1px solid var(--border)}
.weekly{margin-top:16px}
.weekly h3{margin:8px 0;font-size:16px}
.weekly .week{border-top:1px solid var(--border);padding:8px 0}
.weekly h4{margin:4px 0;font-size:14px}
.weekly ul{margin:4px 0;padding-left:20px}
.weekly li{margin:2px 0}
.hint{color:var(--muted);font-size:13px}
button{max-width:100%;min-height:42px;color:var(--ink);background:var(--surface);border:1px solid var(--border);border-radius:8px;padding:6px 12px;cursor:pointer;margin:4px 0}
small{color:var(--muted)}
</style>
