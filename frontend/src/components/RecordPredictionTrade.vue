<script setup lang="ts">
import {computed,nextTick,onMounted,onUnmounted,ref} from 'vue'
import {useRouter} from 'vue-router'
import {ApiError} from '../api/auth'
import {addSimulationTrades,getSimulationTrades} from '../api/simulation'
import type {PredictionRecord} from '../api/predictions'
import {parseYuanToCents} from './simulationReview'
import {recordFormError} from './predictionReview'

const props=defineProps<{record:PredictionRecord}>()
const emit=defineEmits<{(e:'close'):void;(e:'recorded',predictionId:string):void}>()
const router=useRouter()
const today=new Date(Date.now()+8*3600*1000).toISOString().slice(0,10)
const side=ref<1|-1>(1)
const date=ref(today)
const qty=ref('')
const price=ref('')
const fee=ref('0')
const reason=ref('')
const note=ref('')
const expectedRows=ref<number|null>(null)
const loading=ref(true),loadError=ref(''),submitting=ref(false),error=ref('')
const requestId=ref(crypto.randomUUID())
const firstInput=ref<HTMLInputElement|null>(null)
const originDate=computed(()=>props.record.snapshot?.input.originDate??'未知')
const modelLabel=computed(()=>{
 const artifact=props.record.modelSnapshot?.artifactId
 const revision=props.record.modelSnapshot?.revision
 return [artifact,revision!=null?'r'+revision:null].filter(Boolean).join(' / ')||props.record.modelId
})
function money(fen:number){return (fen/100).toFixed(2)}
function shortId(value:string){return value.length>13?value.slice(0,8)+'…':value}

async function loadLedger(){
 loading.value=true;loadError.value=''
 try{
  const rows=await getSimulationTrades()
  expectedRows.value=rows.length
 }catch(e){
  expectedRows.value=null
  loadError.value=(e as Error).message+' 读取当前模拟账本失败，请重试。'
 }finally{loading.value=false}
}
function close(){if(!submitting.value)emit('close')}
function onKeydown(event:KeyboardEvent){if(event.key==='Escape')close()}
onMounted(async()=>{
 window.addEventListener('keydown',onKeydown)
 await loadLedger()
 await nextTick()
 firstInput.value?.focus()
})
onUnmounted(()=>window.removeEventListener('keydown',onKeydown))

async function submit(){
 if(submitting.value||loading.value||expectedRows.value==null)return
 const form={date:date.value,qty:qty.value,price:price.value,fee:fee.value,reason:reason.value,note:note.value}
 const invalid=recordFormError(form,side.value,today)
 if(invalid){error.value=invalid;return}
 const priceFen=parseYuanToCents(price.value)!
 const feeFen=parseYuanToCents(fee.value)!
 const cleanReason=reason.value.trim()
 const cleanNote=note.value.trim()
 submitting.value=true;error.value=''
 try{
  await addSimulationTrades({requestId:requestId.value,expected:expectedRows.value,rows:[{
   date:date.value,id:props.record.instrumentId,qty:side.value*Number(qty.value.trim()),price:priceFen,fee:feeFen,note:cleanNote,
   prediction:{predictionId:props.record.predictionId,reason:cleanReason},
  }]})
  emit('recorded',props.record.predictionId)
  await router?.push({path:'/simulation',query:{tab:'review',predictionId:props.record.predictionId}})
  emit('close')
 }catch(e){
  if(e instanceof ApiError&&e.status===409){
   error.value=e.message
   await loadLedger()
   if(expectedRows.value!=null)error.value+=' 已重新读取模拟账本，请核对后再次确认（使用原请求编号不会重复记录）。'
  }else if(e instanceof ApiError&&(e.status===400||e.status===404||e.status===422||e.status===503)){
   error.value=e.message
  }else{
   error.value=(e instanceof Error?e.message:'连接中断')+' 结果尚未确认，可再次点击确认；使用原请求编号不会重复记账。'
  }
 }finally{submitting.value=false}
}
</script>

<template>
<div class="trade-modal-backdrop" @click.self="close">
 <section class="trade-modal" role="dialog" aria-modal="true" aria-labelledby="record-trade-title">
  <header>
   <div>
    <p class="eyebrow">模拟交易复盘</p>
    <h2 id="record-trade-title">记录模拟交易</h2>
   </div>
   <button type="button" class="close" :disabled="submitting" aria-label="关闭记录模拟交易" @click="close">关闭</button>
  </header>
  <p class="hint">这笔成交会关联到下方本人预测，并保存预测原点、模型版本、个人理由和登记时间。只记录模拟账本，不会下单、不会自动发起新预测或调用 AI。</p>
  <dl class="prediction-meta" data-test="record-prediction-meta">
   <div><dt>股票</dt><dd>{{record.instrumentId}}</dd></div>
   <div><dt>预测编号</dt><dd :title="record.predictionId">{{shortId(record.predictionId)}}</dd></div>
   <div><dt>预测原点</dt><dd>{{originDate}}</dd></div>
   <div><dt>模型版本</dt><dd>{{modelLabel}}</dd></div>
  </dl>
  <p v-if="loading" role="status">正在读取当前模拟账本…</p>
  <p v-else-if="loadError" role="alert" class="warning">{{loadError}} <button type="button" data-test="record-retry-ledger" @click="loadLedger">重试</button></p>
  <form @submit.prevent="submit" novalidate>
   <div class="grid">
    <label>方向
     <select v-model="side" data-test="record-side" :disabled="submitting">
      <option :value="1">买入</option>
      <option :value="-1">卖出</option>
     </select>
    </label>
    <label>成交日期
     <input ref="firstInput" type="date" v-model="date" :max="today" required data-test="record-date" :disabled="submitting">
    </label>
    <label>股数
     <input inputmode="numeric" v-model.trim="qty" required placeholder="买入须为 100 股整数倍" data-test="record-qty" :disabled="submitting">
    </label>
    <label>成交价（元）
     <input inputmode="decimal" v-model.trim="price" required placeholder="例如 10.20" data-test="record-price" :disabled="submitting">
    </label>
    <label>费用（元）
     <input inputmode="decimal" v-model.trim="fee" required data-test="record-fee" :disabled="submitting">
    </label>
    <label>备注（可选）
     <input v-model.trim="note" maxlength="200" placeholder="最多 200 字" data-test="record-note" :disabled="submitting">
    </label>
   </div>
   <label class="reason">个人理由（必填，最多 200 字）
    <textarea v-model="reason" rows="3" maxlength="200" required placeholder="例如：预测认为五个交易日内偏强，先小仓位验证判断" data-test="record-reason" :disabled="submitting"></textarea>
   </label>
   <p v-if="error" role="alert" class="error" data-test="record-error">{{error}}</p>
   <p v-if="expectedRows!=null" class="hint" data-test="record-ledger-hint">当前本人模拟账本共 {{expectedRows}} 条流水；提交后会追加一笔并提示成交规则校验结果。{{side===1?'买入金额约 '+money(Number(qty||0)*(parseYuanToCents(price)||0)+(parseYuanToCents(fee)||0))+' 元（含费用）。':''}}</p>
   <div class="actions">
    <button type="submit" class="primary" :disabled="submitting||loading||expectedRows==null" data-test="record-confirm">{{submitting?'正在保存…':'确认记录模拟交易'}}</button>
    <button type="button" :disabled="submitting" @click="close">取消</button>
   </div>
  </form>
 </section>
</div>
</template>

<style scoped>
.trade-modal-backdrop{position:fixed;inset:0;z-index:1000;display:flex;align-items:center;justify-content:center;padding:16px;background:light-dark(rgba(23,37,61,.45),rgba(0,0,0,.6));overflow-y:auto}
.trade-modal{width:min(640px,100%);max-height:calc(100vh - 32px);overflow-y:auto;background:var(--surface,#fff);color:var(--ink,#17253d);border:1px solid var(--border,#dbe3ed);border-radius:14px;padding:20px 22px;box-shadow:0 12px 32px rgba(0,0,0,.2)}
header{display:flex;justify-content:space-between;align-items:flex-start;gap:12px}
h2{font-size:20px;margin:2px 0 6px}
.eyebrow{font-size:12px;color:var(--accent,#315ed0);margin:0;font-weight:600}
button,input,select,textarea{font:inherit;color:inherit;background:var(--surface,#fff);border:1px solid var(--border,#dbe3ed);border-radius:8px;min-height:42px;padding:8px 10px;max-width:100%}
button{cursor:pointer}
button:disabled{opacity:.55;cursor:not-allowed}
button:focus-visible,input:focus-visible,select:focus-visible,textarea:focus-visible{outline:2px solid var(--accent,#315ed0);outline-offset:2px}
.close{min-height:38px}
.hint{color:var(--muted,#526179);font-size:.9em;line-height:1.6;margin:6px 0}
.prediction-meta{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:8px 16px;margin:10px 0 14px;padding:10px 12px;border:1px solid var(--border,#dbe3ed);border-radius:10px;background:var(--canvas,#f4f7fb)}
.prediction-meta div{min-width:0}
.prediction-meta dt{font-size:.78em;color:var(--muted,#526179)}
.prediction-meta dd{margin:2px 0 0;overflow-wrap:anywhere;font-variant-numeric:tabular-nums}
.grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:10px 14px}
label{display:flex;flex-direction:column;gap:4px;font-size:.9em;color:var(--muted,#526179)}
label input,label select,label textarea{width:100%;color:var(--ink,#17253d)}
.reason{margin-top:12px}
.error{color:light-dark(#aa2836,#ffabab);line-height:1.6;margin:10px 0 0}
.warning{color:light-dark(#9a5b00,#ffd28a);line-height:1.6}
.actions{display:flex;flex-wrap:wrap;gap:10px;margin-top:14px}
.primary{background:var(--action-bg,var(--accent,#315ed0));color:#fff;border-color:transparent;font-weight:600}
@media(max-width:560px){.trade-modal{padding:16px}.grid,.prediction-meta{grid-template-columns:1fr}}
</style>
