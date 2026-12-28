<script setup lang="ts">
import {computed,onMounted,ref,watch} from 'vue'
import {useAuthStore} from '../../stores/auth'
import {
  marketOverview,marketRanking,marketSentiment,summaries,
  type MarketOverviewData,type MarketRanking,type MarketSentiment,type Summary,
} from '../../api/market'
import {listPositions} from '../../api/positions'
import {getSimulationOrders,type SimulationOrder} from '../../api/simulation'
import {listAlerts} from '../../api/alerts'
import {predictionHistory} from '../../api/predictions'
import {verificationHistory} from '../../api/verifications'
import {useWatchlistStore} from '../../stores/watchlist'
import {formatChangePercent,formatCompactAmount,formatQuotePrice,quoteDirection} from '../../components/market/format'
import {openQuickAlert,openQuickOrder} from '../../components/quickActions'

const auth=useAuthStore(),watchlist=useWatchlistStore()
const owner=computed(()=>auth.profile?.userId||'')

const overview=ref<MarketOverviewData|null>(null),overviewError=ref('')
const sentiment=ref<MarketSentiment|null>(null),turnoverTop=ref<MarketRanking|null>(null),breadthError=ref('')

interface WatchMover{id:string;name:string;sources:string[];close:string|null;changePct:string|null;date:string|null;bigMove:boolean}
const movers=ref<WatchMover[]>([]),moversError=ref(''),moversLoading=ref(false)

interface VerifyItem{predictionId:string;instrumentId:string;originDate:string;status:string;maeModel:string|null;maeBaseline:string|null}
const verified=ref<VerifyItem[]>([]),verifyError=ref('')

const pendingOrders=ref<SimulationOrder[]>([]),enabledAlerts=ref<number|null>(null),todoError=ref('')

const noteText=ref(''),noteSaved=ref('')
const todayKey=computed(()=>{
  const now=new Intl.DateTimeFormat('en-CA',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit'}).format(new Date())
  return overview.value?.expectedTradeDate||sentiment.value?.tradeDate||now
})
const noteStorageKey=computed(()=>owner.value?`stock:review-note:${owner.value}:${todayKey.value}`:'')
watch(noteStorageKey,key=>{
  noteSaved.value=''
  if(!key){noteText.value='';return}
  try{noteText.value=localStorage.getItem(key)||''}catch{noteText.value=''}
},{immediate:true})
function saveNote(){
  if(!noteStorageKey.value)return
  try{localStorage.setItem(noteStorageKey.value,noteText.value.slice(0,1000));noteSaved.value='已保存至当前浏览器'}
  catch{noteSaved.value='浏览器存储不可用，未能保存'}
}

const indexNames:Record<string,string>={SSE_COMPOSITE:'上证指数',CSI_300:'沪深300',SZSE_COMPONENT:'深证成指',CHINEXT:'创业板指',STAR_50:'科创50'}
const verifyStateLabels:Record<string,string>={COMPLETE:'已完成',FULL:'已完成',PARTIAL:'部分核验',PENDING:'待核验',WAITING:'待核验',FAILED:'核验失败',UNVERIFIED:'待核验'}
const verifyStockNames=ref<Record<string,string>>({})
function formatMaePct(raw:string|null|undefined){
 if(raw==null||raw==='')return '—'
 const n=Number(raw)
 return Number.isFinite(n)?(n*100).toFixed(2)+'%':raw
}
function verifyStockLabel(id:string){
 const n=verifyStockNames.value[id]
 return n?`${n}（${id}）`:id
}
const tempWidths=computed(()=>{
  const s=sentiment.value
  if(!s||s.state!=='DONE')return null
  const up=s.up??0,down=s.down??0,flat=s.flat??0,total=up+down+flat
  if(total<=0)return null
  return {up:up/total*100,flat:flat/total*100,down:down/total*100}
})
const dirClass=(v:string|null|undefined)=>{
  const d=quoteDirection(v??null)
  return d==='up'?'up':d==='down'?'down':'flat'
}

async function loadMarket(){
  overviewError.value='';breadthError.value=''
  try{overview.value=await marketOverview()}catch{overviewError.value='指数概览暂不可用'}
  try{
    const [s,r]=await Promise.all([marketSentiment(),marketRanking('TURNOVER',1,5)])
    sentiment.value=s;turnoverTop.value=r
  }catch{breadthError.value='全市场情绪与成交额榜暂不可用'}
}

async function loadMovers(){
  moversLoading.value=true;moversError.value=''
  try{
    await watchlist.load(1).catch(()=>{})
    const posBook=await listPositions().catch(()=>({bookRevision:'0',items:[]}))
    const sourceMap=new Map<string,Set<string>>()
    for(const item of watchlist.items){
      const s=sourceMap.get(item.instrumentId)??new Set<string>()
      s.add('自选');sourceMap.set(item.instrumentId,s)
    }
    for(const item of posBook.items){
      const s=sourceMap.get(item.instrumentId)??new Set<string>()
      s.add('持仓');sourceMap.set(item.instrumentId,s)
    }
    const ids=[...sourceMap.keys()].filter(id=>/^(SH|SZ)[0-9]{6}$/.test(id)).slice(0,50)
    if(!ids.length){movers.value=[];return}
    const rows=await summaries(ids)
    const map=new Map<string,Summary>(rows.map(r=>[r.instrumentId,r]))
    movers.value=ids.map(id=>{
      const q=map.get(id)
      const pct=q?.dailyChangePercent??null
      const abs=pct!==null&&Number.isFinite(Number(pct))?Math.abs(Number(pct)):0
      return {
        id,name:q?.displayNameVerified&&q.displayName?q.displayName:id,
        sources:[...(sourceMap.get(id)??[])],
        close:q?.close??null,changePct:pct,date:q?.lastTradeDate??null,bigMove:abs>=3,
      }
    }).sort((a,b)=>{
      const av=a.changePct!==null&&Number.isFinite(Number(a.changePct))?Math.abs(Number(a.changePct)):-1
      const bv=b.changePct!==null&&Number.isFinite(Number(b.changePct))?Math.abs(Number(b.changePct)):-1
      return bv-av
    })
  }catch{
    moversError.value='持仓与自选异动暂不可用'
  }finally{moversLoading.value=false}
}

async function loadVerifications(){
  verifyError.value=''
  try{
    const page=await predictionHistory(1)
    const candidates=page.items.filter(item=>item.state==='SUCCEEDED').slice(0,5)
    const items:VerifyItem[]=[]
    for(const c of candidates){
      try{
        const v=await verificationHistory(c.predictionId)
        const latest=v.items[0]
        if(latest||v.current){
          const metrics=v.current?.result.metrics
          items.push({
            predictionId:c.predictionId,
            instrumentId:c.instrumentId,
            originDate:c.snapshot?.input.originDate||c.createdAt.slice(0,10),
            status:v.current?.result.state||latest?.state||'已核验',
            maeModel:metrics?.ratioMae??null,
            maeBaseline:metrics?.baselineRatioMae??null,
          })
        }
      }catch{}
    }
    verified.value=items
    const ids=[...new Set(items.map(i=>i.instrumentId))].filter(id=>/^(SH|SZ)[0-9]{6}$/.test(id))
    if(ids.length){
      try{
        const qs=await summaries(ids)
        const next={...verifyStockNames.value}
        for(const q of qs){const n=q.displayName?.trim();if(q.displayNameVerified&&n&&n!==q.instrumentId)next[q.instrumentId]=n}
        verifyStockNames.value=next
      }catch{/* optional labels */}
    }
  }catch{verifyError.value='预测核验摘要暂不可用'}
}

async function loadTodos(){
  todoError.value=''
  try{
    const [ords,alerts]=await Promise.all([getSimulationOrders(),listAlerts(1)])
    pendingOrders.value=ords.filter(o=>o.status==='PENDING'||o.status==='NEEDS_REVIEW')
    enabledAlerts.value=alerts.items.filter(r=>r.enabled).length
  }catch{todoError.value='模拟委托或预警待办暂不可用'}
}

async function refreshAll(){
  await Promise.allSettled([loadMarket(),loadMovers(),loadVerifications(),loadTodos()])
}

onMounted(()=>{if(owner.value)void refreshAll()})
watch(owner,id=>{if(id)void refreshAll();else{movers.value=[];verified.value=[];pendingOrders.value=[];enabledAlerts.value=null}})
</script>
<template>
  <main class="review-page" data-test="post-close-review">
    <header class="review-head">
      <div>
        <p class="eyebrow">盘后工作台 · {{todayKey}}</p>
        <h1>一页式 3 分钟复盘</h1>
        <p class="hint">按“大盘温度 → 持仓与自选异动 → 预测核验 → 明日待办”顺序快速扫盘；任一模块暂缺均不影响其余模块。</p>
      </div>
      <button type="button" @click="refreshAll">刷新全部</button>
    </header>

    <section class="card" aria-labelledby="rev-market">
      <div class="sec-head"><h2 id="rev-market">① 30 秒看大盘</h2><router-link to="/">返回行情首页</router-link></div>
      <p v-if="overviewError" class="muted">{{overviewError}}</p>
      <div v-else-if="overview?.snapshot" class="idx-row">
        <div v-for="idx in overview.snapshot.indices" :key="idx.indexId" class="idx-item">
          <span>{{indexNames[idx.indexId]||idx.indexId}}</span>
          <strong>{{formatQuotePrice(idx.close,'INDEX')}}</strong>
          <em class="quote-change" :class="dirClass(idx.changePercent)" :data-direction="quoteDirection(idx.changePercent)">{{formatChangePercent(idx.changePercent)}}</em>
          <small>{{idx.date}}</small>
        </div>
      </div>
      <p v-else class="muted">暂无指数快照</p>

      <template v-if="breadthError"><p class="muted">{{breadthError}}</p></template>
      <template v-else-if="sentiment?.state==='DONE'">
        <div class="temp-counts">
          <span class="up">上涨 {{sentiment.up}}</span>
          <span class="flat">平盘 {{sentiment.flat}}</span>
          <span class="down">下跌 {{sentiment.down}}</span>
          <span v-if="sentiment.totalAmountYuan!=null">成交额 <strong>{{formatCompactAmount(sentiment.totalAmountYuan)}}</strong></span>
          <span v-if="sentiment.limitUpApprox!=null" class="up">近似涨停 {{sentiment.limitUpApprox}}</span>
          <span v-if="sentiment.limitDownApprox!=null" class="down">近似跌停 {{sentiment.limitDownApprox}}</span>
          <small>（参与 {{sentiment.participated}} / 排除 {{sentiment.excluded}}）</small>
        </div>
        <div v-if="tempWidths" class="temp-bar" aria-hidden="true">
          <span class="seg-up" :style="{width:tempWidths.up+'%'}"/>
          <span class="seg-flat" :style="{width:tempWidths.flat+'%'}"/>
          <span class="seg-down" :style="{width:tempWidths.down+'%'}"/>
        </div>
        <div v-if="turnoverTop?.items?.length" class="turnover-list">
          <h3>成交额前 5</h3>
          <div class="mini-row" v-for="row in turnoverTop.items" :key="row.instrumentId">
            <router-link :to="'/market/'+row.instrumentId">{{row.name}} <small>{{row.instrumentId}}</small></router-link>
            <span class="quote-change" :class="dirClass(row.changePercent)" :data-direction="quoteDirection(row.changePercent)">{{formatChangePercent(row.changePercent)}}</span>
            <span>{{formatCompactAmount(row.amountYuan)}}</span>
          </div>
        </div>
      </template>
    </section>

    <section class="card" aria-labelledby="rev-movers">
      <div class="sec-head"><h2 id="rev-movers">② 60 秒看持仓与自选异动</h2><router-link to="/watchlist">管理自选</router-link></div>
      <p v-if="moversLoading" class="muted">正在汇总持仓与自选行情…</p>
      <p v-else-if="moversError" class="muted">{{moversError}}</p>
      <p v-else-if="!movers.length" class="muted">暂无沪深持仓或自选股票。</p>
      <div v-else class="mover-list">
        <div v-for="m in movers" :key="m.id" class="mover-row" :class="{big:m.bigMove}">
          <div class="mover-name">
            <router-link :to="'/market/'+m.id">{{m.name}}</router-link>
            <small>{{m.id}} · {{m.sources.join(' / ')}}<template v-if="m.date"> · {{m.date.slice(5)}}</template></small>
            <span v-if="m.bigMove" class="move-tag">异动 ≥3%</span>
          </div>
          <span class="num">{{formatQuotePrice(m.close,'STOCK')}}</span>
          <span class="quote-change num" :class="dirClass(m.changePct)" :data-direction="quoteDirection(m.changePct)">{{formatChangePercent(m.changePct)}}</span>
          <div class="mover-actions">
            <button type="button" @click="openQuickAlert({instrumentId:m.id,name:m.name,close:m.close})">预警</button>
            <button type="button" @click="openQuickOrder({instrumentId:m.id,name:m.name,close:m.close})">下单</button>
          </div>
        </div>
      </div>
    </section>

    <section class="card" aria-labelledby="rev-verify">
      <div class="sec-head"><h2 id="rev-verify">③ 60 秒看预测核验与 AI 解读</h2><router-link to="/predictions">全部预测记录</router-link></div>
      <p v-if="verifyError" class="muted">{{verifyError}}</p>
      <p v-else-if="!verified.length" class="muted">近期暂无已核验的五日预测记录。</p>
      <ul v-else class="verify-list">
        <li v-for="item in verified" :key="item.predictionId">
          <router-link :to="{path:'/predictions',query:{predictionId:item.predictionId}}">{{verifyStockLabel(item.instrumentId)}} · 原点 {{item.originDate}}</router-link>
          <span>状态 {{verifyStateLabels[item.status]??item.status}}</span>
          <span v-if="item.maeModel||item.maeBaseline">模型 MAE {{formatMaePct(item.maeModel)}} / 基线 {{formatMaePct(item.maeBaseline)}}</span>
        </li>
      </ul>
      <div class="ai-optin">
        <span>本页绝不自动调用付费大模型。如需生成解读，请主动前往：</span>
        <router-link to="/ai" class="btn-link">AI 问答复盘</router-link>
      </div>
    </section>

    <section class="card" aria-labelledby="rev-todo">
      <div class="sec-head"><h2 id="rev-todo">④ 30 秒看明日待办与复盘笔记</h2><router-link to="/simulation">模拟账户</router-link></div>
      <p v-if="todoError" class="muted">{{todoError}}</p>
      <div v-else class="todo-grid">
        <div class="todo-box">
          <span>待结算 / 待核对模拟委托</span>
          <strong>{{pendingOrders.length}} 笔</strong>
          <small v-if="pendingOrders.length">目标交易日 09:30 前可撤单，请核对委托价格与数量。</small>
        </div>
        <div class="todo-box">
          <span>已启用预警规则（首页/第 1 页统计）</span>
          <strong>{{enabledAlerts??'—'}} 条</strong>
          <small><router-link to="/alerts">查看或调整预警</router-link></small>
        </div>
      </div>
      <div class="note-box">
        <label for="review-note">今日复盘笔记（{{todayKey}}，仅保存在当前浏览器）</label>
        <textarea id="review-note" v-model="noteText" rows="3" maxlength="1000" placeholder="记录今天做对/做错的操作、明天重点关注的价位与计划…"/>
        <div class="note-foot">
          <small>{{noteText.length}} / 1000 字<template v-if="noteSaved"> · {{noteSaved}}</template></small>
          <button type="button" @click="saveNote">保存笔记</button>
        </div>
      </div>
    </section>
  </main>
</template>
<style scoped>
.review-page{max-width:1080px;margin:auto;padding:24px 20px 80px;display:grid;gap:16px}
.review-head{display:flex;align-items:flex-end;justify-content:space-between;gap:12px;flex-wrap:wrap}
.review-head h1{margin:2px 0 4px;font-size:28px}
.hint,.muted,small{color:var(--muted)}
.card{background:var(--surface);border:1px solid var(--border);border-radius:14px;padding:18px 20px;display:grid;gap:12px}
.sec-head{display:flex;align-items:center;justify-content:space-between;gap:10px;flex-wrap:wrap}
.sec-head h2{margin:0;font-size:18px}
.idx-row{display:grid;grid-template-columns:repeat(auto-fit,minmax(190px,1fr));gap:10px}
.idx-item{padding:10px 12px;border:1px solid var(--border);border-radius:10px;background:var(--canvas);display:grid;gap:2px;font-variant-numeric:tabular-nums}
.idx-item strong{font-size:20px}
.idx-item em{font-style:normal;font-weight:700}
.temp-counts{display:flex;flex-wrap:wrap;gap:6px 14px;align-items:baseline;font-weight:600;font-variant-numeric:tabular-nums}
.temp-bar{display:flex;height:8px;border-radius:999px;overflow:hidden;background:var(--border)}
.seg-up{background:var(--rise-color)}.seg-flat{background:var(--flat-color)}.seg-down{background:var(--fall-color)}
.turnover-list h3{font-size:14px;margin:6px 0}
.mini-row{display:grid;grid-template-columns:minmax(0,1.4fr) auto auto;gap:8px;padding:6px 0;border-top:1px solid var(--border);align-items:center;font-variant-numeric:tabular-nums;font-size:14px}
.mover-list{display:grid}
.mover-row{display:grid;grid-template-columns:minmax(0,1.6fr) auto auto auto;gap:8px 12px;align-items:center;padding:8px 0;border-top:1px solid var(--border)}
.mover-row.big{background:color-mix(in srgb,var(--accent) 5%,transparent);padding-inline:8px;border-radius:8px}
.mover-name{min-width:0;display:flex;flex-direction:column}
.mover-name a{font-weight:600}
.move-tag{align-self:flex-start;margin-top:2px;font-size:11px;padding:0 6px;border-radius:999px;background:var(--rise-bg);color:var(--rise-color);font-weight:700}
.num{font-variant-numeric:tabular-nums;white-space:nowrap}
.mover-actions{display:flex;gap:6px}
.mover-actions button,.review-head button,.note-foot button,.btn-link{min-height:38px;padding:4px 12px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:var(--ink);font:inherit;font-size:13px;cursor:pointer;display:inline-flex;align-items:center}
.verify-list{margin:0;padding:0;list-style:none;display:grid;gap:6px}
.verify-list li{display:flex;flex-wrap:wrap;gap:6px 14px;padding:8px 10px;border:1px solid var(--border);border-radius:8px;font-size:14px}
.ai-optin{display:flex;align-items:center;flex-wrap:wrap;gap:8px 12px;padding:10px 12px;border-radius:8px;background:var(--canvas);font-size:13px;color:var(--muted)}
.btn-link{color:var(--accent);font-weight:600}
.todo-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(220px,1fr));gap:10px}
.todo-box{padding:12px;border:1px solid var(--border);border-radius:10px;background:var(--canvas);display:grid;gap:2px}
.todo-box strong{font-size:20px}
.note-box{display:grid;gap:6px}
.note-box label{font-size:14px;font-weight:600}
.note-box textarea{width:100%;padding:8px 10px;border:1px solid var(--border);border-radius:8px;background:var(--canvas);color:var(--ink);font:inherit;resize:vertical}
.note-foot{display:flex;align-items:center;justify-content:space-between;gap:10px}
.up{color:var(--rise-color)}.down{color:var(--fall-color)}.flat{color:var(--flat-color)}
@media(max-width:600px){.review-page{padding:16px 12px 80px}.mover-row{grid-template-columns:minmax(0,1fr) auto auto}.mover-actions{grid-column:1/-1}}
</style>
