<script setup lang="ts">
import {computed,ref,watch} from 'vue'
import PageState from '../../components/PageState.vue'
import {ApiError} from '../../api/auth'
import {
  appendPortfolioTransaction,openPortfolioLedger,portfolioLedger,portfolioTransactions,
  type LedgerTransaction,type LedgerTransactionInput,type PortfolioLedgerState,type TransactionType
} from '../../api/portfolioLedger'
import {TYPE_LABELS,formatFen,reconcileLedger,signedCorrection,todayShanghai} from './portfolioLedgerView'

const props=defineProps<{owner:string}>()
const emit=defineEmits<{(e:'change',state:PortfolioLedgerState):void}>()
const TYPES:TransactionType[]=['BUY','SELL','DIVIDEND','FEE','DEPOSIT','WITHDRAW','CORRECTION']
const ledger=ref<PortfolioLedgerState|null>(null),rows=ref<LedgerTransaction[]>([])
const loading=ref(false),busy=ref(false),error=ref(''),notice=ref('')
const startDate=ref(todayShanghai())
const type=ref<TransactionType>('BUY'),instrumentId=ref(''),tradeDate=ref(todayShanghai())
const quantity=ref(''),price=ref(''),fee=ref(''),amount=ref(''),note=ref('')
const pending=ref<{txId:string;input:LedgerTransactionInput}|null>(null)
let epoch=0,loadSequence=0

const active=computed(()=>!!ledger.value?.active)
const reconciliation=computed(()=>ledger.value?reconcileLedger(ledger.value,rows.value):[])
const showInstrument=computed(()=>['BUY','SELL','DIVIDEND','FEE','CORRECTION'].includes(type.value))
const showQuantity=computed(()=>['BUY','SELL','CORRECTION'].includes(type.value))
const showPrice=computed(()=>['BUY','SELL'].includes(type.value))
const showFee=computed(()=>['BUY','SELL'].includes(type.value))
const showAmount=computed(()=>['DIVIDEND','FEE','DEPOSIT','WITHDRAW','CORRECTION'].includes(type.value))
const instrumentLabel=computed(()=>type.value==='BUY'||type.value==='SELL'?'股票代码（必填）':type.value==='CORRECTION'?'股票代码（填写数量时必填）':'股票代码（可选）')
const quantityLabel=computed(()=>type.value==='CORRECTION'?'数量变动（可正可负，可选）':'数量（正整数，必填）')
const amountLabel=computed(()=>type.value==='CORRECTION'?'现金变动（元，可带负号，可选）':'金额（元，必填）')
const noteLabel=computed(()=>type.value==='CORRECTION'?'备注（必填）':'备注（可选）')

function clearForm(keepDate=true){
  instrumentId.value='';quantity.value='';price.value='';fee.value='';amount.value='';note.value=''
  if(!keepDate)tradeDate.value=todayShanghai()
}
function applyForm(payload:LedgerTransactionInput){
  type.value=payload.type
  instrumentId.value=payload.instrumentId||''
  tradeDate.value=payload.tradeDate
  quantity.value=payload.quantity===undefined?'':String(payload.quantity)
  price.value=payload.price||''
  fee.value=payload.fee||''
  amount.value=payload.amount||''
  note.value=payload.note||''
}

async function load(){
  const owner=props.owner,account=epoch,turn=++loadSequence
  if(!owner)return
  loading.value=true;error.value=''
  try{
    const [state,list]=await Promise.all([portfolioLedger(),portfolioTransactions()])
    if(account!==epoch||turn!==loadSequence)return
    ledger.value=state;rows.value=list.items
    emit('change',state)
  }catch(e){
    if(account===epoch&&turn===loadSequence)error.value=(e as Error).message||'组合账本读取失败'
  }finally{
    if(account===epoch&&turn===loadSequence)loading.value=false
  }
}

function invalid(message:string){error.value=message;notice.value='';return null}

function buildInput(txId:string):LedgerTransactionInput|null{
  const date=tradeDate.value.trim()
  if(!/^\d{4}-\d{2}-\d{2}$/.test(date)){invalid('请填写流水日期（YYYY-MM-DD）');return null}
  const instrument=instrumentId.value.trim().toUpperCase()
  const noteText=note.value.trim()
  if([...noteText].length>200){invalid('备注不能超过 200 个字符');return null}
  const unsignedMoney=/^\d+(\.\d{1,2})?$/
  const positiveMoney=/^(?!0+(\.0+)?$)\d+(\.\d{1,2})?$/
  const signedMoney=/^-?\d+(\.\d{1,2})?$/
  if(type.value==='BUY'||type.value==='SELL'){
    if(!/^(SH|SZ)\d{6}$/.test(instrument)){invalid('请填写正确的沪深股票代码，如 SH600030');return null}
    const qtyText=quantity.value.trim()
    if(!/^\d+$/.test(qtyText)){invalid('数量须为正整数');return null}
    const qty=Number(qtyText)
    if(!Number.isSafeInteger(qty)||qty<=0||qty>1_000_000_000){invalid('数量须在 1 至 1,000,000,000 股之间');return null}
    const priceText=price.value.trim()
    if(!positiveMoney.test(priceText)){invalid('成交价须为正数，最多两位小数（元）');return null}
    const feeText=fee.value.trim()
    if(feeText&&!unsignedMoney.test(feeText)){invalid('费用须为非负数，最多两位小数（元）');return null}
    const input:LedgerTransactionInput={txId,type:type.value,instrumentId:instrument,tradeDate:date,quantity:qty,price:priceText}
    if(feeText)input.fee=feeText
    if(noteText)input.note=noteText
    return input
  }
  if(type.value==='DIVIDEND'||type.value==='FEE'){
    if(instrument&&!/^(SH|SZ)\d{6}$/.test(instrument)){invalid('股票代码须为 SH/SZ 加 6 位数字');return null}
    const amountText=amount.value.trim()
    if(!positiveMoney.test(amountText)){invalid('金额须为正数，最多两位小数（元）');return null}
    const input:LedgerTransactionInput={txId,type:type.value,tradeDate:date,amount:amountText}
    if(instrument)input.instrumentId=instrument
    if(noteText)input.note=noteText
    return input
  }
  if(type.value==='DEPOSIT'||type.value==='WITHDRAW'){
    const amountText=amount.value.trim()
    if(!positiveMoney.test(amountText)){invalid('金额须为正数，最多两位小数（元）');return null}
    const input:LedgerTransactionInput={txId,type:type.value,tradeDate:date,amount:amountText}
    if(noteText)input.note=noteText
    return input
  }
  // CORRECTION
  const qtyText=quantity.value.trim(),amountText=amount.value.trim()
  if(!qtyText&&!amountText){invalid('更正流水须填写数量或金额');return null}
  const input:LedgerTransactionInput={txId,type:'CORRECTION',tradeDate:date,note:noteText}
  if(!noteText){invalid('更正流水必须填写备注');return null}
  if(qtyText){
    if(!/^-?\d+$/.test(qtyText)){invalid('更正数量须为非零整数');return null}
    const qty=Number(qtyText)
    if(!Number.isSafeInteger(qty)||qty===0||Math.abs(qty)>1_000_000_000){invalid('更正数量须为非零整数，且不超过 10 亿股');return null}
    if(!/^(SH|SZ)\d{6}$/.test(instrument)){invalid('更正数量时必须填写正确的沪深股票代码');return null}
    input.quantity=qty;input.instrumentId=instrument
  }
  if(amountText){
    if(!signedMoney.test(amountText)||/^-?0+(\.0+)?$/.test(amountText)){invalid('更正金额须为非零数字，最多两位小数（元）');return null}
    input.amount=amountText
  }
  return input
}

async function refreshTransactions(account:number){
  try{
    const list=await portfolioTransactions()
    if(account!==epoch)return
    rows.value=list.items
  }catch{
    if(account===epoch)error.value='流水已保存，但读取流水列表失败，请重新读取账本核对。'
  }
}

async function send(txId:string,input:LedgerTransactionInput){
  const account=epoch
  if(busy.value||account!==epoch)return
  busy.value=true;error.value='';notice.value=''
  try{
    const result=await appendPortfolioTransaction(input)
    if(account!==epoch)return
    pending.value=null
    ledger.value=result.ledger
    emit('change',result.ledger)
    notice.value=`已记录第 ${result.transaction.seq} 笔流水（${TYPE_LABELS[result.transaction.type]}）。仅作个人记录与复盘，不构成投资建议。`
    clearForm(true)
    await refreshTransactions(account)
  }catch(e){
    if(account!==epoch)return
    const failure=e as Error
    if(e instanceof ApiError&&e.status===0){
      pending.value={txId,input}
      error.value=(failure.message||'网络连接失败')+'；结果尚未确认，请使用原编号重试。'
    }else{
      pending.value=null
      error.value=failure.message||'流水保存失败，请核对后重试'
    }
  }finally{
    if(account===epoch)busy.value=false
  }
}

function submitTransaction(){
  if(busy.value||!active.value)return
  if(pending.value){error.value='存在尚未确认的流水，请先使用原编号重试或核对流水表。';return}
  const txId=crypto.randomUUID()
  const input=buildInput(txId)
  if(input)void send(txId,input)
}
function retryTransaction(){
  const current=pending.value
  if(!current||busy.value)return
  void send(current.txId,current.input)
}
async function openLedger(){
  const owner=props.owner,account=epoch
  if(!owner||busy.value)return
  const date=startDate.value.trim()
  if(!/^\d{4}-\d{2}-\d{2}$/.test(date)){error.value='请选择合法的启用日期（YYYY-MM-DD）';return}
  busy.value=true;error.value='';notice.value=''
  try{
    const state=await openPortfolioLedger(date)
    if(account!==epoch)return
    ledger.value=state;rows.value=[];pending.value=null
    emit('change',state)
    notice.value='组合账本已启用：期初持仓已快照，手工持仓的新增、编辑、移除与 CSV 导入已锁定。'
    clearForm(true)
  }catch(e){
    if(account!==epoch)return
    error.value=(e as Error).message||'启用组合账本失败'
  }finally{
    if(account===epoch)busy.value=false
  }
}

watch(()=>props.owner,(owner,_,onCleanup)=>{
  epoch++;loadSequence++
  ledger.value=null;rows.value=[];error.value='';notice.value='';pending.value=null
  loading.value=false;busy.value=false
  startDate.value=todayShanghai();tradeDate.value=todayShanghai();type.value='BUY'
  clearForm(true)
  onCleanup(()=>{epoch++;loadSequence++})
  if(owner)void load()
},{immediate:true})
</script>

<template>
  <section class="panel ledger-panel" aria-label="组合账本">
    <div class="heading">
      <div>
        <h2>组合账本（真实持仓流水）</h2>
        <p class="hint small">记录本人真实持仓的期初、买卖、分红、费用、出入金与更正，按流水推导当前持仓与现金。仅作个人记录与复盘，不构成投资建议，不保证收益；不连接券商、不自动交易。</p>
      </div>
      <button type="button" data-test="ledger-reload" :disabled="loading||busy||!owner" @click="load">重新读取账本</button>
    </div>

    <PageState v-if="loading&&!ledger" kind="loading" message="正在读取组合账本…"/>
    <PageState v-else-if="error&&!ledger" kind="error" :message="error"/>
    <p v-if="error" role="alert" class="error" data-test="ledger-error">{{error}}</p>
    <p v-if="notice" role="status" class="notice" data-test="ledger-notice">{{notice}}</p>

    <template v-if="ledger&&!active">
      <div class="intro">
        <p>尚未启用组合账本。启用时会复制当前手工持仓作为<strong>期初快照</strong>，期初现金固定为 0 元（通过入金等流水增加现金），启用后手工持仓的新增、编辑、移除和 CSV 导入将被锁定，当前持仓改由账本流水推导，避免与手工记录重复计入。</p>
        <label for="ledger-start-date">启用日期（不晚于上海今日）</label>
        <div class="row-actions">
          <input id="ledger-start-date" v-model="startDate" data-test="ledger-start-date" type="date" :disabled="busy"/>
          <button type="button" data-test="ledger-open" :disabled="busy||!startDate" @click="openLedger">{{busy?'正在启用…':'确认启用组合账本'}}</button>
        </div>
        <p class="hint small">启用后不可重复启用或修改启用日期；每账号最多 1000 条流水。</p>
      </div>
    </template>

    <template v-else-if="ledger&&active">
      <dl class="summary">
        <div><dt>启用日期</dt><dd data-test="ledger-start">{{ledger.startDate}}</dd></div>
        <div><dt>账本版本</dt><dd data-test="ledger-revision">{{ledger.revision}}</dd></div>
        <div><dt>现金（元）</dt><dd data-test="ledger-cash">{{formatFen(ledger.cashFen)}}</dd></div>
        <div><dt>流水条数</dt><dd data-test="ledger-count">{{ledger.transactionCount}} / 1000</dd></div>
      </dl>

      <div class="grid-2">
        <div>
          <h3>期初持仓快照</h3>
          <p v-if="!ledger.openingPositions.length" class="hint small">启用时无手工持仓，期初持仓为空。</p>
          <ul v-else class="plain-list" data-test="ledger-opening">
            <li v-for="item in ledger.openingPositions" :key="item.instrumentId">{{item.instrumentId}} · {{item.quantity}} 股 · 期初成本 {{item.averageCost?Number(item.averageCost).toFixed(2):'—'}}</li>
          </ul>
        </div>
        <div>
          <h3>推导持仓</h3>
          <p v-if="!ledger.positions.length" class="hint small">当前推导持仓为空。</p>
          <table v-else class="data-table" data-test="ledger-positions">
            <thead><tr><th>股票</th><th>数量（股）</th><th>平均成本（元）</th></tr></thead>
            <tbody><tr v-for="item in ledger.positions" :key="item.instrumentId"><td>{{item.instrumentId}}</td><td>{{item.quantity}}</td><td>{{item.averageCost?Number(item.averageCost).toFixed(2):'—'}}</td></tr></tbody>
          </table>
        </div>
      </div>

      <h3>逐股票数量核对</h3>
      <p v-if="!reconciliation.length" class="hint small">暂无持仓或数量流水。</p>
      <div v-else class="table-wrap">
        <table class="data-table" data-test="ledger-reconcile">
          <thead><tr><th>股票</th><th>期初</th><th>买入</th><th>卖出</th><th>更正</th><th>期末</th><th>平均成本</th></tr></thead>
          <tbody>
            <tr v-for="item in reconciliation" :key="item.instrumentId">
              <td>{{item.instrumentId}}</td><td>{{item.opening}}</td><td>{{item.buy}}</td><td>{{item.sell}}</td>
              <td>{{signedCorrection(item.correction)}}</td><td>{{item.ending}}</td><td>{{item.averageCost?Number(item.averageCost).toFixed(2):'—'}}</td>
            </tr>
          </tbody>
        </table>
      </div>

      <h3>添加流水</h3>
      <form class="tx-form" @submit.prevent="submitTransaction">
        <div class="field">
          <label for="tx-type">类型</label>
          <select id="tx-type" v-model="type" data-test="tx-type" :disabled="busy">
            <option v-for="item in TYPES" :key="item" :value="item">{{TYPE_LABELS[item]}}（{{item}}）</option>
          </select>
        </div>
        <div v-if="showInstrument" class="field">
          <label for="tx-instrument">{{instrumentLabel}}</label>
          <input id="tx-instrument" v-model="instrumentId" data-test="tx-instrument" type="text" placeholder="如 SH600030" :disabled="busy"/>
        </div>
        <div class="field">
          <label for="tx-date">流水日期</label>
          <input id="tx-date" v-model="tradeDate" data-test="tx-date" type="date" :disabled="busy"/>
        </div>
        <div v-if="showQuantity" class="field">
          <label for="tx-quantity">{{quantityLabel}}</label>
          <input id="tx-quantity" v-model="quantity" data-test="tx-quantity" type="text" inputmode="numeric" :placeholder="type==='CORRECTION'?'如 10 或 -5':'如 100'" :disabled="busy"/>
        </div>
        <div v-if="showPrice" class="field">
          <label for="tx-price">成交价（元，必填）</label>
          <input id="tx-price" v-model="price" data-test="tx-price" type="text" inputmode="decimal" placeholder="如 10.50" :disabled="busy"/>
        </div>
        <div v-if="showFee" class="field">
          <label for="tx-fee">费用（元，可选）</label>
          <input id="tx-fee" v-model="fee" data-test="tx-fee" type="text" inputmode="decimal" placeholder="如 5.00" :disabled="busy"/>
        </div>
        <div v-if="showAmount" class="field">
          <label for="tx-amount">{{amountLabel}}</label>
          <input id="tx-amount" v-model="amount" data-test="tx-amount" type="text" inputmode="decimal" placeholder="如 1000.00" :disabled="busy"/>
        </div>
        <div class="field wide">
          <label for="tx-note">{{noteLabel}}</label>
          <input id="tx-note" v-model="note" data-test="tx-note" type="text" maxlength="200" placeholder="最多 200 个字符" :disabled="busy"/>
        </div>
        <div class="form-actions">
          <button type="submit" data-test="tx-submit" :disabled="busy||!!pending">{{busy?'正在保存…':'记录流水'}}</button>
          <button v-if="pending" type="button" data-test="tx-retry" :disabled="busy" @click="retryTransaction">使用原编号重试</button>
        </div>
      </form>
      <p class="hint small">买卖流水须填写股票代码、正整数数量与成交价；更正流水须填写备注，可只调整数量或现金，也可同时调整。<template v-if="pending">原请求编号：{{pending.txId}}（重试复用，不会重复入账）。</template></p>

      <h3>流水记录</h3>
      <p v-if="!rows.length" class="hint small">尚无流水。可先添加入金，再记录买入、卖出、分红、费用或更正。</p>
      <div v-else class="table-wrap">
        <table class="data-table" data-test="ledger-transactions">
          <thead><tr><th>序号</th><th>日期</th><th>类型</th><th>股票</th><th>数量</th><th>价格（元）</th><th>费用（元）</th><th>现金影响（元）</th><th>备注</th></tr></thead>
          <tbody>
            <tr v-for="item in rows" :key="item.seq">
              <td>{{item.seq}}</td><td>{{item.tradeDate}}</td><td>{{TYPE_LABELS[item.type]}}</td>
              <td>{{item.instrumentId||'—'}}</td><td>{{item.quantity===null?'—':item.quantity}}</td>
              <td>{{formatFen(item.priceFen)}}</td><td>{{formatFen(item.feeFen)}}</td><td>{{formatFen(item.amountFen)}}</td>
              <td>{{item.note||'—'}}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>
  </section>
</template>

<style scoped>
.ledger-panel{background:light-dark(white,#172231);border:1px solid var(--border);border-radius:14px;padding:24px;margin:24px 0}
.heading{display:flex;justify-content:space-between;align-items:flex-start;gap:16px;flex-wrap:wrap}
h2{font-size:20px;margin:0}
h3{font-size:16px;margin:22px 0 8px}
.intro{max-width:760px;overflow-wrap:anywhere}
.intro label,.field label{display:block;font-size:13px;color:light-dark(#4b5563,#c8d0da);margin-bottom:4px}
.row-actions{display:flex;align-items:center;gap:12px;flex-wrap:wrap}
.field{display:flex;flex-direction:column;min-width:180px}
.field.wide{grid-column:1/-1}
.tx-form{display:grid;grid-template-columns:repeat(auto-fit,minmax(220px,1fr));gap:12px 16px;align-items:end}
.form-actions{grid-column:1/-1;display:flex;gap:12px;flex-wrap:wrap}
input,select,button{font:inherit;min-height:44px;padding:8px 12px;border:1px solid var(--border);border-radius:8px;background:light-dark(white,#172231);color:var(--ink)}
button{cursor:pointer}
button:disabled{opacity:.5;cursor:not-allowed}
.summary{display:grid;grid-template-columns:repeat(auto-fit,minmax(160px,1fr));gap:12px;margin:16px 0}
.summary div{border:1px solid var(--border);border-radius:10px;padding:12px}
.summary dt{font-size:12px;color:light-dark(#4b5563,#c8d0da)}
.summary dd{margin:6px 0 0;font-size:18px;font-weight:600}
.grid-2{display:grid;grid-template-columns:1fr 1fr;gap:18px}
.plain-list{margin:0;padding-left:18px;line-height:1.8}
.table-wrap{overflow-x:auto}
.data-table{width:100%;border-collapse:collapse;font-size:14px}
.data-table th,.data-table td{border-bottom:1px solid var(--border);padding:8px 10px;text-align:left;white-space:nowrap}
.error{color:light-dark(#aa2836,#ffabab);margin:12px 0}
.notice{color:light-dark(#166534,#86efac);margin:12px 0}
.hint{color:light-dark(#4b5563,#c8d0da)}
.small{font-size:13px}
@media(max-width:760px){.ledger-panel{padding:18px}.grid-2{grid-template-columns:1fr}}
</style>
