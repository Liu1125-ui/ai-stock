<script setup lang="ts">
import {computed,onMounted,onUnmounted,ref} from 'vue'
import {marketSentiment,marketRanking,type MarketSentiment,type MarketRanking,type RankingType} from '../../api/market'

const typeLabels:Record<RankingType,string>={
 GAIN:'涨幅榜',LOSS:'跌幅榜',TURNOVER:'成交额榜',RETURN5:'5 日涨幅榜',RETURN20:'20 日涨幅榜'
}
const types=Object.keys(typeLabels) as RankingType[]
const type=ref<RankingType>('GAIN'),page=ref(1),size=20
const sentiment=ref<MarketSentiment|null>(null),ranking=ref<MarketRanking|null>(null)
const loading=ref(false),error=ref('')
let timer:ReturnType<typeof setTimeout>|undefined,turn=0
function clear(){clearTimeout(timer);timer=undefined}
onUnmounted(()=>{turn++;clear()})
async function load(){
 clear()
 const id=++turn
 loading.value=true
 error.value=''
 try{
  const [s,r]=await Promise.all([marketSentiment(),marketRanking(type.value,page.value,size)])
  if(id!==turn)return
  sentiment.value=s
  ranking.value=r
  if(s.state==='RUNNING'||r.state==='RUNNING')timer=setTimeout(()=>void load(),2500)
 }catch(e){
  if(id===turn)error.value=(e as Error).message||'市场情绪暂不可用'
 }finally{
  if(id===turn)loading.value=false
 }
}
function changeType(){page.value=1;ranking.value=null;void load()}
function changePage(next:number){if(next<1)return;page.value=next;ranking.value=null;void load()}
onMounted(()=>void load())

const state=computed(()=>{
 if(sentiment.value?.state==='DONE')return 'DONE'
 if(sentiment.value?.state==='FAILED'||ranking.value?.state==='FAILED')return 'FAILED'
 if(sentiment.value?.state==='RUNNING'||ranking.value?.state==='RUNNING')return 'RUNNING'
 return loading.value?'RUNNING':''
})
const excludedText=computed(()=>{
 const reasons=sentiment.value?.excludedReasons
 if(!reasons)return ''
 const labels:[keyof typeof reasons,string][]=[['noData','无行情'],['staleDate','日期落后'],['suspended','停牌'],['invalid','数据异常'],['noPrevious','无前收盘']]
 return labels.map(([key,label])=>label+' '+reasons[key]).join('，')
})
const rankingState=computed(()=>ranking.value?.state||(loading.value?'RUNNING':''))
function fmtPercent(value:string|null|undefined){
 if(value==null)return '—'
 const number=Number(value)
 if(!Number.isFinite(number))return '—'
 return (number>0?'+':'')+number.toFixed(2)+'%'
}
function fmtAmount(value:string|null|undefined){
 if(value==null)return '—'
 const number=Number(value)
 if(!Number.isFinite(number))return '—'
 if(number>=100000000)return (number/100000000).toFixed(2)+' 亿'
 if(number>=10000)return (number/10000).toFixed(2)+' 万'
 return number.toFixed(0)+' 元'
}
function fmtPrice(value:string){
 const number=Number(value)
 return Number.isFinite(number)?number.toFixed(2):'—'
}
function directionClass(value:string|null|undefined){
 const number=Number(value)
 return number>0?'up':number<0?'down':''
}
</script>
<template>
 <section class="market-panel breadth" aria-labelledby="market-breadth-heading">
  <div class="breadth-head">
   <h2 id="market-breadth-heading">市场情绪与排行</h2>
   <button type="button" :disabled="loading" @click="load">{{loading?'刷新中…':'刷新'}}</button>
  </div>
  <p class="hint">按同一交易日、同一证券目录口径计算；仅展示当日有完整行情的股票，缺数参与排除统计但不参与排序，也不归为平盘。</p>
  <p v-if="error" role="alert" class="error">市场情绪与排行暂不可用：{{error}} <button type="button" @click="load">重试</button></p>
  <template v-if="state==='RUNNING'">
   <p role="status" class="hint">正在计算全市场快照… 页面将自动刷新。</p>
  </template>
  <p v-else-if="state==='FAILED'" role="alert" class="error">市场快照计算失败，请稍后重试（30 秒内不会重复计算）。 <button type="button" @click="load">重试</button></p>
  <template v-else-if="sentiment?.state==='DONE'">
   <div class="summary">
    <span>行情日期 <strong>{{sentiment.tradeDate||'—'}}</strong></span>
    <span>目录 <strong>{{sentiment.directoryTotal}}</strong> 只</span>
    <span>参与 <strong>{{sentiment.participated}}</strong> 只</span>
    <span>排除 <strong>{{sentiment.excluded}}</strong> 只</span>
   </div>
   <div class="counts">
    <div class="count up"><span>上涨</span><strong>{{sentiment.up}}</strong></div>
    <div class="count down"><span>下跌</span><strong>{{sentiment.down}}</strong></div>
    <div class="count"><span>平盘</span><strong>{{sentiment.flat}}</strong></div>
   </div>
   <p v-if="excludedText" class="hint">排除原因：{{excludedText}}。平盘仅指涨跌幅精确为 0；无前收盘、无数据、停牌、日期落后和异常不计为平盘。</p>
  </template>

  <div class="ranking-head">
   <label>排行类型
    <select v-model="type" aria-label="排行类型" @change="changeType">
     <option v-for="item in types" :key="item" :value="item">{{typeLabels[item]}}</option>
    </select>
   </label>
   <span v-if="ranking?.state==='DONE'&&ranking.total!=null">共 {{ranking.total}} 条</span>
  </div>
  <p v-if="rankingState==='RUNNING'" role="status" class="hint">排行计算中…</p>
  <template v-else-if="ranking?.state==='DONE'">
   <p v-if="!ranking.items.length" class="hint">该排行暂无符合完整行情条件的股票。</p>
   <div v-else class="table-wrap">
    <table>
     <caption class="sr-only">市场排行</caption>
     <thead><tr><th scope="col">排名</th><th scope="col">股票</th><th scope="col">收盘</th><th scope="col">涨跌幅</th><th scope="col">成交额</th><th scope="col">5 日</th><th scope="col">20 日</th></tr></thead>
     <tbody>
      <tr v-for="item in ranking.items" :key="item.instrumentId">
       <td>{{item.rank}}</td>
       <td><router-link :to="'/market/'+item.instrumentId">{{item.name}} · {{item.instrumentId}}</router-link></td>
       <td>{{fmtPrice(item.close)}}</td>
       <td :class="directionClass(item.changePercent)">{{fmtPercent(item.changePercent)}}</td>
       <td>{{fmtAmount(item.amountYuan)}}</td>
       <td :class="directionClass(item.return5)">{{fmtPercent(item.return5)}}</td>
       <td :class="directionClass(item.return20)">{{fmtPercent(item.return20)}}</td>
      </tr>
     </tbody>
    </table>
   </div>
   <p class="hint">
    排行仅展示当日有完整行情的股票，缺数不参与排序；成交额缺失或阶段涨幅历史不足的股票不计入对应排行<span v-if="ranking.metricMissing">（本排行指标缺失 {{ranking.metricMissing}} 只）</span>。并列时按股票代码升序排列。
   </p>
   <div class="pager" v-if="(ranking.totalPages||0)>1">
    <button type="button" :disabled="page<=1||loading" @click="changePage(page-1)">上一页</button>
    <span>第 {{ranking.page}} / {{ranking.totalPages}} 页</span>
    <button type="button" :disabled="page>=(ranking.totalPages||1)||loading" @click="changePage(page+1)">下一页</button>
   </div>
  </template>
 </section>
</template>
<style scoped>
.breadth{margin-top:16px;line-height:1.6}
.breadth-head{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap}
.breadth-head h2{font-size:20px;margin:0}
.hint{color:var(--muted);font-size:.9rem}
.error{color:light-dark(#b42318,#ffb4ab)}
button{min-height:42px;padding:6px 12px;border:1px solid var(--border);border-radius:8px;color:inherit;background:var(--surface);cursor:pointer}
button:disabled{opacity:.6;cursor:not-allowed}
select{min-height:40px;padding:4px 8px;border:1px solid var(--border);border-radius:8px;color:inherit;background:var(--surface)}
.summary{display:flex;flex-wrap:wrap;gap:8px 18px;font-size:.95rem}
.counts{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:10px;margin:10px 0}
.count{border:1px solid var(--border);border-radius:10px;padding:10px;display:flex;flex-direction:column;gap:2px}
.count span{color:var(--muted);font-size:.85rem}
.count strong{font-size:1.4rem}
.up{color:light-dark(#b42318,#ffb4ab)}
.down{color:light-dark(#027a48,#75e0a7)}
.ranking-head{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap;margin-top:14px}
.table-wrap{overflow-x:auto;max-width:100%;margin:8px 0}
table{border-collapse:collapse;width:100%;min-width:640px;font-size:.9rem}
th,td{padding:6px 8px;border-bottom:1px solid var(--border);text-align:left;white-space:nowrap}
td a{color:inherit}
.pager{display:flex;align-items:center;gap:10px;flex-wrap:wrap;margin-top:8px}
.sr-only{position:absolute;width:1px;height:1px;padding:0;margin:-1px;overflow:hidden;clip:rect(0,0,0,0);white-space:nowrap;border:0}
@media(max-width:480px){.counts{gap:6px}.count{padding:8px}.table-wrap{margin-inline:-8px}}
</style>
