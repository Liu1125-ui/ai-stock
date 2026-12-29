<script setup lang="ts">
import {computed,ref,watch,onBeforeUnmount} from 'vue'
import {summaries,type Summary} from '../../api/market'
import {listMessages} from '../../api/messages'
import {predictionHistory} from '../../api/predictions'
import {verificationHistory} from '../../api/verifications'
import {useAuthStore} from '../../stores/auth'

const props=defineProps<{quotes:Summary[]}>()
const auth=useAuthStore()
const automatic=ref(false),status=ref(''),updated=ref<Summary[]>()
const ownerKey=computed(()=>auth.profile?.userId?'close-review.auto.'+auth.profile.userId:'')
const stocks=computed(()=>(updated.value??props.quotes).filter(q=>/^(SH|SZ)\d{6}$/.test(q.instrumentId)))
const date=computed(()=>stocks.value.map(q=>q.state==='AVAILABLE'?q.lastTradeDate||'':'').sort().at(-1))
const rows=computed(()=>stocks.value.filter(q=>q.state==='AVAILABLE'&&q.lastTradeDate===date.value&&
 q.dailyChangePercent?.trim()&&Number.isFinite(Number(q.dailyChangePercent)))
 .map(q=>({id:q.instrumentId,name:q.displayNameVerified&&q.displayName||q.instrumentId,value:Number(q.dailyChangePercent)}))
 .sort((a,b)=>Math.abs(b.value)-Math.abs(a.value)))
const opened=ref(false),alerts=ref(''),checks=ref(''),busy=ref(false)
let revision=0
function reset(){
 revision++
 opened.value=busy.value=false
 alerts.value=checks.value=''
}
watch([()=>auth.profile?.userId,date],reset,{flush:'sync'})
let epoch=0,lastCheck=0,checking=false
let timer:ReturnType<typeof setInterval>|undefined
function stop(){
 epoch++
 clearInterval(timer)
 document.removeEventListener('visibilitychange',tick)
 lastCheck=0
 checking=false
 status.value=''
}
function start(){
 stop()
 if(!automatic.value||!ownerKey.value)return
 timer=setInterval(tick,60000)
 document.addEventListener('visibilitychange',tick)
 void tick()
}
function expand(){
 if(opened.value){opened.value=false;return}
 if(alerts.value||busy.value){opened.value=true;return}
 void load()
}
function toggleAuto(){
 start()
 try{localStorage.setItem(ownerKey.value,automatic.value?'1':'0')}
 catch{status.value='本次设置无法保存到浏览器。'}
}
watch(ownerKey,key=>{
 updated.value=undefined
 try{automatic.value=!!key&&localStorage.getItem(key)==='1'}catch{automatic.value=false}
 start()
},{immediate:true,flush:'sync'})
watch(()=>props.quotes.map(q=>q.instrumentId).join(','),()=>{
 updated.value=undefined
 start()
},{flush:'sync'})
onBeforeUnmount(()=>{stop();reset()})
async function tick(){
 if(!automatic.value||!ownerKey.value||checking||busy.value||document.hidden)return
 const now=Date.now(),china=new Date(now+28800000)
 if(china.getUTCHours()<20||[0,6].includes(china.getUTCDay())||now-lastCheck<900000)return
 const ids=stocks.value.map(s=>s.instrumentId)
 if(!ids.length)return
 const day=china.toISOString().slice(0,10),token=epoch
 checking=true
 lastCheck=now
 try{
  const result=await summaries(ids)
  if(token!==epoch)return
  const byId=new Map(result.map(q=>[q.instrumentId,q]))
  if(ids.some(id=>!byId.has(id)))throw Error()
  const fresh=result.filter(q=>ids.includes(q.instrumentId)&&q.state==='AVAILABLE'&&q.lastTradeDate===day)
  if(!fresh.length){status.value='尚无当日收盘数据，保留上次复盘。';return}
  updated.value=ids.map(id=>byId.get(id)!)
  status.value='已检查 '+china.toISOString().slice(11,16)+' · 当日行情 '+fresh.length+'/'+ids.length
  await load(true)
 }catch{if(token===epoch)status.value='自动更新失败，保留上次结果，稍后再查。'}
 finally{if(token===epoch)checking=false}
}
async function load(background=false){
 const day=date.value
 if(!day||!auth.profile||busy.value)return
 const id=++revision
 if(!background)opened.value=true
 busy.value=true
 const previousAlert=alerts.value.split('（更新失败')[0]
 const previousCheck=checks.value.split('（更新失败')[0]
 if(!previousAlert)alerts.value='正在读取…'
 if(!previousCheck)checks.value='正在读取…'
 const messages=listMessages(1,20).then(page=>{
   if(id===revision)alerts.value='触发 '+page.items.filter(m=>m.tradeDate===day).length+' 条'
 }).catch(()=>{if(id===revision)alerts.value=previousAlert?.startsWith('触发')?previousAlert+'（更新失败，保留上次结果）':'提醒读取失败'})
 const predictions=predictionHistory().then(async page=>{
   if(id!==revision)return
   const recent=page.items.filter(p=>!p.hidden&&p.horizon===5&&p.state==='SUCCEEDED').slice(0,5)
   const results=await Promise.allSettled(recent.map(p=>verificationHistory(p.predictionId)))
   if(id!==revision)return
   let count=0,failed=0
   results.forEach((r,i)=>{
     if(r.status==='rejected'||r.value.predictionId!==recent[i]?.predictionId){failed++;return}
     count+=r.value.current?.result.points.filter(p=>p.state==='VERIFIED'&&p.targetDate===day).length??0
   })
   if(failed&&previousCheck?.startsWith('已核验')&&!previousCheck.includes('读取失败')){
     checks.value=previousCheck+'（更新失败，保留上次结果）'
     return
   }
   checks.value=(failed===recent.length&&failed?'':'已核验 '+count+' 个预测点')+(failed?'（'+failed+' 条读取失败）':'')
 }).catch(()=>{if(id===revision)checks.value=previousCheck?.startsWith('已核验')?previousCheck+'（更新失败，保留上次结果）':'核验读取失败'})
 await Promise.all([messages,predictions])
 if(id===revision)busy.value=false
}
</script>
<template>
 <section v-if="stocks.length" class="close-review">
  <label><input type="checkbox" v-model="automatic" @change="toggleAuto"> 自动更新收盘复盘</label>
  <small v-if="automatic">北京时间周一至周五 20:00 至午夜，首页可见时每 15 分钟检查一次。仅更新本页，不发送邮件。</small>
  <p v-if="status" role="status">{{status}}</p>
  <button v-if="date" type="button" :aria-expanded="opened" @click="expand">{{opened?'收起':'查看'}}收盘复盘 · {{date}}</button>
  <router-link class="review-page-link" to="/review">一页式 3 分钟复盘 →</router-link>
  <div v-if="opened">
   <p>本页沪深自选 · 上涨 {{rows.filter(r=>r.value>0).length}} · 下跌 {{rows.filter(r=>r.value<0).length}} · 平盘 {{rows.filter(r=>!r.value).length}} · 未计入 {{stocks.length-rows.length}}</p>
   <small>按本页最近收盘日统计，其他日期和缺少涨跌幅的股票不计入。</small>
   <ul v-if="rows.length" aria-label="涨跌幅绝对值最大的三只股票">
    <li v-for="r in rows.slice(0,3)" :key="r.id"><router-link :to="'/market/'+r.id">{{r.name}}</router-link><strong>{{r.value>0?'+':''}}{{r.value}}%</strong></li>
   </ul>
   <div aria-live="polite">
    <p><router-link to="/messages">近期 20 条提醒</router-link> · 当日{{alerts}}</p>
    <p><router-link to="/predictions">历史首页最近 5 条成功预测</router-link> · 目标日为当日的记录{{checks}}</p>
   </div>
   <button type="button" :disabled="busy" @click="load()">刷新提醒和核验</button>
  </div>
 </section>
</template>
<style scoped>
.close-review label,.close-review small{display:block;margin-bottom:8px}
.close-review{margin-block:12px;line-height:1.6;overflow-wrap:anywhere}
button{min-height:42px;max-width:100%;padding:6px 12px;background:var(--surface);color:var(--ink);border:1px solid var(--border);border-radius:10px;cursor:pointer}
.review-page-link{display:inline-flex;align-items:center;min-height:42px;margin-left:8px;font-size:13px;font-weight:600;color:var(--accent)}
ul{padding:0}
li{display:flex;justify-content:space-between;gap:8px;padding:6px 0;border-bottom:1px solid var(--border)}
small{color:var(--muted)}
</style>
