<script setup lang="ts">
import {ref} from 'vue'
import VerificationChart from './VerificationChart.vue'
import type {VerificationPoint} from '../../api/verifications'
import {compareErrors} from './verificationSummary'
import {formatDecimal} from '../../components/market/format'
// Public fields only, from docs/evidence/five-day-verification-20261020-final.json
const props=withDefaults(defineProps<{buttonLabel?:string;compact?:boolean}>(),{buttonLabel:'查看示例',compact:false})
const open=ref(false)
const points:VerificationPoint[]=[
  {
    "step": 1,
    "targetDate": "2026-10-08",
    "state": "VERIFIED",
    "referencePrice": "25.805502",
    "actualPrice": "25.400000"
  },
  {
    "step": 2,
    "targetDate": "2026-10-09",
    "state": "VERIFIED",
    "referencePrice": "25.811887",
    "actualPrice": "25.910000"
  },
  {
    "step": 3,
    "targetDate": "2026-10-12",
    "state": "VERIFIED",
    "referencePrice": "25.834660",
    "actualPrice": "26.060000"
  },
  {
    "step": 4,
    "targetDate": "2026-10-13",
    "state": "VERIFIED",
    "referencePrice": "25.858701",
    "actualPrice": "25.990000"
  },
  {
    "step": 5,
    "targetDate": "2026-10-14",
    "state": "VERIFIED",
    "referencePrice": "25.874868",
    "actualPrice": "25.880000"
  }
]
const comparison=compareErrors({points,verifiedCount:5,metrics:{"ratioMae": "0.0066928538283062645011600928074245939675174013921113689095127610208816705336426914", "baselineRatioMae": "0.0066511987625676720804331013147718484145398298530549110595514307811291569992266048"}})
</script>
<template>
 <div class="example" :class="{compact:props.compact,open}">
  <button type="button" :aria-expanded="open" @click="open=!open">{{open?'收起示例':props.buttonLabel}}</button>
  <section v-if="open" aria-label="历史预测示例">
   <h3>中信证券 · 已核验 5/5 个交易日</h3>
   <p>只读示例 · 2026-09-30 收盘价 25.86 元。假设此后每天收盘价不变，就得到对照基线。</p>
   <p v-if="comparison"><strong>{{comparison.verdict}}。</strong>模型平均误差 {{comparison.model}}，不变价基线平均误差 {{comparison.base}}（{{comparison.relation}}）。两者均为平均绝对误差除以原点收盘价。</p>
   <VerificationChart :points="points"/>
   <details><summary>逐日明细（元，保留原始精度）</summary>
    <div tabindex="0" role="region" aria-label="示例价格对照">
     <table><thead><tr><th>交易日</th><th>原预测</th><th>实际价格</th><th>不变价基线</th></tr></thead>
      <tbody><tr v-for="p in points" :key="p.step"><td>{{p.targetDate}}</td><td :title="`精确值 ${p.referencePrice}`">{{formatDecimal(p.referencePrice,2)}}<small class="raw-val">（{{p.referencePrice}}）</small></td><td :title="`精确值 ${p.actualPrice}`">{{formatDecimal(p.actualPrice,2)}}<small class="raw-val">（{{p.actualPrice}}）</small></td><td>25.86</td></tr></tbody>
     </table>
    </div>
   </details>
   <small>仅展示这一次历史预测，不代表模型整体表现。查看示例不会创建预测或调用 AI。</small>
  </section>
 </div>
</template>
<style scoped>
.example{margin:8px 0;min-width:0}
.example.compact{display:inline-block;margin:0;flex:0 0 auto}
.example.compact.open{flex:1 1 100%;width:100%}
.example.compact>button{padding:6px 10px;border:1px solid var(--border);border-radius:8px;background:var(--surface);min-height:44px;white-space:nowrap}
.example.compact>section{margin-top:10px}
.raw-val{color:var(--muted);font-size:11px;margin-left:2px}
button,summary{cursor:pointer;color:var(--accent);background:transparent;border:0;padding:10px 0;font:inherit;font-weight:600}
section{padding:16px;border:1px solid var(--border);border-radius:12px;line-height:1.6}
h3{margin:0}details div{overflow-x:auto}table{width:100%;text-align:left;white-space:nowrap;font-variant-numeric:tabular-nums}
td,th{padding:8px;border-bottom:1px solid var(--border)}
small{color:var(--muted)}
</style>
