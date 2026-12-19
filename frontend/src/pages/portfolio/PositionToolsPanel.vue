<script setup lang="ts">
import {computed,ref,watch} from 'vue'
import {parseYuanToCents} from '../../components/simulationReview'
import {
  calcAverageDownByLots,calcAverageDownByTarget,calcBreakevenAndStops,calcIntradayT,
  evaluatePositionWarnings,formatBpsPercent,formatFenYuan,
} from '../../components/positionCalculator'
import type {IndustryRisk} from '../../api/portfolioLedger'

export interface PositionPrefill{instrumentId:string;quantity:string;averageCost:string;nonce:number}
const props=defineProps<{
  owner:string
  prefill?:PositionPrefill|null
  singleWeights?:Array<{instrumentId:string;label:string;weightPercent:number}>
  industryRisk?:IndustryRisk|null
}>()

const tab=ref<'avg'|'t'|'stop'|'limit'>('avg')
const heldQty=ref('1000'),currentCost=ref('20.00'),buyPrice=ref('16.00'),avgMode=ref<'lots'|'target'>('target')
const addLots=ref('5'),targetCost=ref('18.00')
const tQty=ref('500'),tSell=ref('18.50'),tBuy=ref('17.90')
const stopCost=ref('20.00'),stopCurrent=ref('16.00'),stopQty=ref('1000'),stopCustom=ref('5,8,10')

const singleYellow=ref(20),singleRed=ref(30),indYellow=ref(35),indRed=ref(50)
const thresholdKey=computed(()=>props.owner?'stock:portfolio-thresholds:'+props.owner:'')
watch(thresholdKey,key=>{
  if(!key)return
  try{
    const saved=JSON.parse(localStorage.getItem(key)||'null')
    if(saved&&typeof saved==='object'){
      if(Number(saved.singleYellow)>0)singleYellow.value=Number(saved.singleYellow)
      if(Number(saved.singleRed)>0)singleRed.value=Number(saved.singleRed)
      if(Number(saved.indYellow)>0)indYellow.value=Number(saved.indYellow)
      if(Number(saved.indRed)>0)indRed.value=Number(saved.indRed)
    }
  }catch{}
},{immediate:true})
watch([singleYellow,singleRed,indYellow,indRed],()=>{
  if(!thresholdKey.value)return
  try{
    localStorage.setItem(thresholdKey.value,JSON.stringify({
      singleYellow:singleYellow.value,singleRed:singleRed.value,indYellow:indYellow.value,indRed:indRed.value,
    }))
  }catch{}
})

watch(()=>props.prefill,val=>{
  if(!val)return
  heldQty.value=val.quantity
  stopQty.value=val.quantity
  const cents=parseYuanToCents(val.averageCost)
  const costText=cents&&cents>0?(Math.trunc(cents/100)+'.'+String(cents%100).padStart(2,'0')):val.averageCost
  currentCost.value=costText
  stopCost.value=costText
  tab.value='avg'
})

const parsePositiveInt=(v:string)=>/^[1-9]\d*$/.test(v.trim())?Number(v.trim()):0

const avgResult=computed(()=>{
  const qty=parsePositiveInt(heldQty.value)
  const costFen=parseYuanToCents(currentCost.value)??0
  const bpFen=parseYuanToCents(buyPrice.value)??0
  if(avgMode.value==='lots')return calcAverageDownByLots({heldQty:qty,costFen,buyPriceFen:bpFen,addLots:parsePositiveInt(addLots.value)})
  return calcAverageDownByTarget({heldQty:qty,costFen,buyPriceFen:bpFen,targetCostFen:parseYuanToCents(targetCost.value)??0})
})

const tResult=computed(()=>calcIntradayT({
  qty:parsePositiveInt(tQty.value),
  sellPriceFen:parseYuanToCents(tSell.value)??0,
  buyPriceFen:parseYuanToCents(tBuy.value)??0,
}))

const stopPercents=computed(()=>stopCustom.value.split(/[,，\s]+/).map(s=>Number(s)).filter(n=>Number.isFinite(n)&&n>0&&n<100).slice(0,5))
const stopResult=computed(()=>calcBreakevenAndStops({
  costFen:parseYuanToCents(stopCost.value)??0,
  currentPriceFen:parseYuanToCents(stopCurrent.value)??0,
  heldQty:parsePositiveInt(stopQty.value),
  stopPercents:stopPercents.value.length?stopPercents.value:[5,8,10],
}))

const warnings=computed(()=>evaluatePositionWarnings({
  positions:props.singleWeights??[],
  industries:(props.industryRisk?.groups??[]).map(g=>({industry:g.industry,weightPercent:g.weightPercent})),
  singleYellowPct:singleYellow.value,
  singleRedPct:singleRed.value,
  industryYellowPct:indYellow.value,
  industryRedPct:indRed.value,
}))
const levelLabel={ok:'正常',warn:'偏高',danger:'超限'} as const
function formatDeltaCost(scaled10000:bigint){
  const neg=scaled10000<0n,abs=neg?-scaled10000:scaled10000
  const whole=abs/10000n,frac=(abs%10000n).toString().padStart(4,'0')
  return (neg?'-':'+')+whole.toString()+'.'+frac
}
</script>
<template>
  <section id="position-tools" class="panel tools-panel" aria-labelledby="position-tools-heading" data-test="position-tools">
    <div class="tools-head">
      <div>
        <h2 id="position-tools-heading">持仓实用测算工具</h2>
        <p class="hint small">参考测算，按 100 股整手与默认模拟费率（佣金万 2.5 最低 5 元、卖出印花税万 5、过户费万 0.1）零浮点计算；不修改账本。</p>
      </div>
    </div>
    <div class="tools-tabs" role="tablist" aria-label="测算工具切换">
      <button type="button" role="tab" :aria-selected="tab==='avg'" :class="{active:tab==='avg'}" @click="tab='avg'">加仓摊薄</button>
      <button type="button" role="tab" :aria-selected="tab==='t'" :class="{active:tab==='t'}" @click="tab='t'">日内做 T</button>
      <button type="button" role="tab" :aria-selected="tab==='stop'" :class="{active:tab==='stop'}" @click="tab='stop'">回本与止损</button>
      <button type="button" role="tab" :aria-selected="tab==='limit'" :class="{active:tab==='limit'}" @click="tab='limit'">仓位红黄灯</button>
    </div>

    <div v-if="tab==='avg'" class="tool-body" role="tabpanel">
      <div class="tool-grid">
        <label>当前持仓（股）<input v-model="heldQty" inputmode="numeric"/></label>
        <label>当前成本（元）<input v-model="currentCost" inputmode="decimal"/></label>
        <label>计划加仓价（元）<input v-model="buyPrice" inputmode="decimal"/></label>
        <label>测算方式
          <select v-model="avgMode">
            <option value="target">按目标均价反算手数</option>
            <option value="lots">按加仓手数算新成本</option>
          </select>
        </label>
        <label v-if="avgMode==='target'">目标均价（元）<input v-model="targetCost" inputmode="decimal"/></label>
        <label v-else>计划加仓手数（100股/手）<input v-model="addLots" inputmode="numeric"/></label>
      </div>
      <div v-if="avgResult.ok" class="result-grid" role="status">
        <div><span>所需/计划加仓</span><strong>{{avgResult.addLots}} 手（{{avgResult.addQty}} 股）</strong></div>
        <div><span>需追加本金</span><strong>{{formatFenYuan(avgResult.addAmountFen)}} 元</strong></div>
        <div><span>预计买入手续费</span><strong>{{formatFenYuan(avgResult.addFeeFen)}} 元</strong></div>
        <div><span>加仓后总持仓</span><strong>{{avgResult.newTotalQty}} 股</strong></div>
        <div><span>含费新均价</span><strong>{{formatFenYuan(avgResult.newAvgCostFen)}} 元</strong></div>
        <div><span>相对加仓价回本涨幅</span><strong>{{formatBpsPercent(avgResult.breakevenRiseBps)}}</strong></div>
      </div>
      <p v-else class="warn-line" role="status">{{avgResult.reason}}</p>
    </div>

    <div v-else-if="tab==='t'" class="tool-body" role="tabpanel">
      <div class="tool-grid">
        <label>做 T 股数<input v-model="tQty" inputmode="numeric"/></label>
        <label>高抛卖出价（元）<input v-model="tSell" inputmode="decimal"/></label>
        <label>低吸买入价（元）<input v-model="tBuy" inputmode="decimal"/></label>
      </div>
      <div v-if="tResult.ok" class="result-grid" role="status">
        <div><span>毛价差收益</span><strong>{{formatFenYuan(tResult.grossDiffFen)}} 元</strong></div>
        <div><span>双边总手续费</span><strong>{{formatFenYuan(tResult.totalFeeFen)}} 元</strong><small>买 {{formatFenYuan(tResult.buyFeeFen)}} / 卖 {{formatFenYuan(tResult.sellFeeFen)}}</small></div>
        <div><span>净做 T 收益</span><strong :class="tResult.netProfitFen>0?'up':tResult.netProfitFen<0?'down':''">{{formatFenYuan(tResult.netProfitFen)}} 元</strong></div>
        <div><span>每股摊薄成本</span><strong>{{formatDeltaCost(tResult.perShareCostDeltaFen)}} 元</strong></div>
        <div><span>盈亏平衡最小价差</span><strong>{{formatFenYuan(tResult.breakEvenSpreadFen)}} 元/股</strong></div>
      </div>
      <p v-else class="warn-line" role="status">{{tResult.reason}}</p>
    </div>

    <div v-else-if="tab==='stop'" class="tool-body" role="tabpanel">
      <div class="tool-grid">
        <label>成本价（元）<input v-model="stopCost" inputmode="decimal"/></label>
        <label>当前价（元）<input v-model="stopCurrent" inputmode="decimal"/></label>
        <label>持仓股数<input v-model="stopQty" inputmode="numeric"/></label>
        <label>止损比例（%，逗号分隔）<input v-model="stopCustom" placeholder="5,8,10"/></label>
      </div>
      <div v-if="stopResult.ok" class="result-grid" role="status">
        <div><span>当前浮盈亏</span><strong :class="stopResult.unrealizedPnlFen>0?'up':stopResult.unrealizedPnlFen<0?'down':''">{{formatFenYuan(stopResult.unrealizedPnlFen)}} 元（{{formatBpsPercent(stopResult.unrealizedBps)}}）</strong></div>
        <div><span>回本所需涨幅</span><strong>{{formatBpsPercent(stopResult.breakevenRiseBps)}}</strong></div>
        <div v-for="s in stopResult.stops" :key="s.percent">
          <span>止损 -{{s.percent}}%</span>
          <strong>{{formatFenYuan(s.priceFen)}} 元</strong>
          <small>最大亏损 {{formatFenYuan(s.maxLossFen)}} 元</small>
        </div>
      </div>
      <p v-else class="warn-line" role="status">{{stopResult.reason}}</p>
    </div>

    <div v-else class="tool-body" role="tabpanel">
      <p class="hint small">纯前端软提示（按账号保存在本机浏览器），不修改后端账本，不阻止记账。</p>
      <div class="tool-grid">
        <label>单票黄灯阈值（%）<input v-model.number="singleYellow" type="number" min="1" max="99"/></label>
        <label>单票红灯阈值（%）<input v-model.number="singleRed" type="number" min="1" max="100"/></label>
        <label>单行业黄灯阈值（%）<input v-model.number="indYellow" type="number" min="1" max="99"/></label>
        <label>单行业红灯阈值（%）<input v-model.number="indRed" type="number" min="1" max="100"/></label>
      </div>
      <div class="warning-list">
        <h3>行业仓位灯</h3>
        <ul v-if="warnings.industries.length">
          <li v-for="item in warnings.industries" :key="item.key">
            <span>{{item.label}}</span>
            <span>{{item.weightPercent.toFixed(2)}}%</span>
            <em class="lamp" :data-level="item.level">{{levelLabel[item.level]}}</em>
          </li>
        </ul>
        <p v-else class="hint small">暂无完整组合估值或行业分类权重，先在上方“资产估值与风险”计算最新完整估值后自动亮灯。</p>
      </div>
      <div v-if="warnings.positions.length" class="warning-list">
        <h3>单票仓位灯</h3>
        <ul>
          <li v-for="item in warnings.positions" :key="item.key">
            <span>{{item.label}}</span>
            <span>{{item.weightPercent.toFixed(2)}}%</span>
            <em class="lamp" :data-level="item.level">{{levelLabel[item.level]}}</em>
          </li>
        </ul>
      </div>
    </div>
  </section>
</template>
<style scoped>
.tools-panel{background:light-dark(#fff,#172231);border:1px solid var(--border);border-radius:14px;padding:24px;margin:24px 0}
.tools-head h2{font-size:20px;margin:0 0 4px}
.hint.small{margin:0;color:var(--muted);font-size:13px}
.tools-tabs{display:flex;flex-wrap:wrap;gap:6px;margin:14px 0;border-bottom:1px solid var(--border);padding-bottom:10px}
.tools-tabs button{min-height:40px;padding:4px 14px;border:1px solid var(--border);border-radius:8px;background:var(--canvas);color:var(--ink);font:inherit;font-size:14px;cursor:pointer}
.tools-tabs button.active{border-color:var(--accent);background:color-mix(in srgb,var(--accent) 12%,var(--surface));color:var(--accent);font-weight:700}
.tool-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(170px,1fr));gap:12px;margin-bottom:14px}
.tool-grid label{display:grid;gap:4px;font-size:13px;color:var(--muted)}
.tool-grid input,.tool-grid select{min-height:42px;padding:4px 10px;border:1px solid var(--border);border-radius:8px;background:var(--canvas);color:var(--ink);font:inherit;font-variant-numeric:tabular-nums}
.result-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(180px,1fr));gap:10px}
.result-grid>div{padding:10px 12px;border:1px solid var(--border);border-radius:10px;background:var(--canvas);display:grid;gap:2px}
.result-grid span{font-size:12px;color:var(--muted)}
.result-grid strong{font-size:16px;font-variant-numeric:tabular-nums}
.result-grid small{font-size:12px;color:var(--muted)}
.up{color:var(--rise-color)}.down{color:var(--fall-color)}
.warn-line{margin:8px 0 0;color:light-dark(#8a5300,#ffcf89);font-size:14px}
.warning-list{margin-top:14px}
.warning-list h3{font-size:15px;margin:0 0 8px}
.warning-list ul{margin:0;padding:0;list-style:none;display:grid;gap:6px}
.warning-list li{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:8px 12px;border:1px solid var(--border);border-radius:8px;font-variant-numeric:tabular-nums}
.lamp{font-style:normal;font-size:12px;font-weight:700;padding:2px 8px;border-radius:999px}
.lamp[data-level="ok"]{background:color-mix(in srgb,var(--fall-color) 14%,transparent);color:var(--fall-color)}
.lamp[data-level="warn"]{background:light-dark(#fff2dd,#42331d);color:light-dark(#8a5300,#ffcf89)}
.lamp[data-level="danger"]{background:var(--rise-bg);color:var(--rise-color)}
</style>
