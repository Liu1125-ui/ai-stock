<script setup lang="ts">
import {computed,ref,watch} from 'vue'
import {useRoute,useRouter} from 'vue-router'
import {useAuthStore} from '../../stores/auth'
import SimBook from '../../components/SimBook.vue'
import SimulationReview from './SimulationReview.vue'

const auth=useAuthStore()
const route=useRoute()
const router=useRouter()
const owner=computed(()=>auth.profile?.userId??'')
const tab=ref<'book'|'review'>(route.query.tab==='review'?'review':'book')
const focusInstrument=computed(()=>{
 const value=route.query.instrumentId
 return typeof value==='string'&&/^(SH|SZ)[0-9]{6}$/i.test(value)?value.toUpperCase():''
})
const focusPrediction=computed(()=>{
 const value=route.query.predictionId
 return typeof value==='string'&&/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value)?value:''
})
const strategyDraft=computed(()=>{
 const sid=typeof route.query.strategyId==='string'?route.query.strategyId:''
 const sig=typeof route.query.signalId==='string'?route.query.signalId:''
 if(!sid||!sig)return null
 const side=route.query.side==='SELL'?'卖出':'买入'
 const qty=typeof route.query.qty==='string'&&/^\d+$/.test(route.query.qty)?route.query.qty:''
 return {sid,sig,side,qty}
})
function clearSubmittedRoute(){
 if(route.path==='/simulation'&&route.query.instrumentId)void router.replace({path:'/simulation',query:{tab:'trade'}})
}
function select(next:'book'|'review'){
 if(tab.value===next)return
 tab.value=next
 const query:Record<string,string>={tab:next}
 if(next==='review'&&focusPrediction.value)query.predictionId=focusPrediction.value
 void router.replace({path:'/simulation',query})
}
watch(()=>route.query.tab,value=>{
 const next=value==='review'?'review':'book'
 if(next!==tab.value)tab.value=next
})
</script>

<template>
<main class="account-wrap">
 <section class="account-card wide simulation-page">
  <p class="eyebrow">模拟账户与预测复盘</p>
  <h1>模拟账户</h1>
  <p class="hint">与“我的持仓”页底部共用同一套本人模拟账本（初始资金、流水、归档一致）；切换账号后只显示新账号自己的数据。手工流水由你登记，盘中买入按沪深卖一报价撮合，昨仓卖出按买一报价撮合，其余委托按日线规则结算。不会向券商下单或调用 AI。</p>
  <div class="links">
   <router-link to="/portfolio">前往我的持仓（真实持仓记录）</router-link>
   <router-link to="/predictions">查看预测记录与历史回放</router-link>
   <router-link to="/watchlist?tab=sell-signals&source=SIM">查看模拟持仓卖出信号 →</router-link>
   <router-link to="/strategies">我的投资策略 →</router-link>
  </div>
  <p v-if="strategyDraft" class="strategy-draft-note" role="status" data-test="strategy-draft-banner">
   来自投资策略信号草稿（{{strategyDraft.side}}{{focusInstrument?' '+focusInstrument:''}}{{strategyDraft.qty?' · 建议 '+strategyDraft.qty+' 股':''}}）：不会自动下单，请在下表复核限价、费用与可用资金后手动确认。
  </p>
  <p v-else-if="route.query.from==='strategy-signal' && focusInstrument" class="strategy-draft-note" role="status">
   手动模拟{{route.query.side==='SELL'?'卖出':'买入'}} {{focusInstrument}}。这笔委托不关联原策略，请填写数量和限价后确认。
  </p>
  <div class="tabs" role="tablist" aria-label="模拟账户视图">
   <button type="button" role="tab" :aria-selected="tab==='book'" :class="{active:tab==='book'}" data-test="tab-simulation-book" @click="select('book')">模拟账本</button>
   <button type="button" role="tab" :aria-selected="tab==='review'" :class="{active:tab==='review'}" data-test="tab-simulation-review" @click="select('review')">预测复盘{{focusPrediction?'（本次记录）':''}}</button>
  </div>
  <p v-if="!owner" role="status">请登录后查看本人模拟账户。</p>
  <template v-else>
   <div v-if="tab==='book'" role="tabpanel" aria-label="模拟账本">
    <SimBook @order-submitted="clearSubmittedRoute" :key="'book-'+owner" :owner="owner" :initial-open="true" :initial-instrument="focusInstrument" :initial-prediction="focusPrediction"
      :initial-strategy-id="strategyDraft?.sid||''" :initial-signal-id="strategyDraft?.sig||''"
      :initial-side="route.query.side==='SELL'?-1:1" :initial-qty="strategyDraft?.qty||''"/>
   </div>
   <div v-else role="tabpanel" aria-label="预测复盘">
    <SimulationReview :key="'review-'+owner" :owner="owner" :focus-prediction="focusPrediction"/>
   </div>
  </template>
 </section>
</main>
</template>

<style scoped>
.simulation-page{max-width:1180px}
.links{display:flex;flex-wrap:wrap;gap:8px 18px;margin:4px 0 14px}
.links a{display:inline-flex;align-items:center;min-height:44px}
.strategy-draft-note{margin:6px 0 12px;padding:10px 14px;border-radius:10px;border:1px solid var(--accent);background:color-mix(in srgb,var(--accent) 8%,var(--surface));font-size:14px}
.tabs{display:flex;flex-wrap:wrap;gap:8px;border-bottom:1px solid var(--border);margin:8px 0 16px}
.tabs button{font:inherit;min-height:44px;padding:8px 16px;border:1px solid transparent;border-bottom:3px solid transparent;border-radius:8px 8px 0 0;background:transparent;color:var(--muted);cursor:pointer}
.tabs button.active{color:var(--ink);border-bottom-color:var(--accent);font-weight:700;background:light-dark(#eef3fb,#1c2a3d)}
.tabs button:focus-visible{outline:2px solid var(--accent);outline-offset:2px}
@media(max-width:700px){.simulation-page{padding:20px 16px}}
</style>
