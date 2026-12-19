<script setup lang="ts">
import {computed,onMounted,onUnmounted,ref,watch} from 'vue'
import {ApiError} from '../api/auth'
import InfoTip from './InfoTip.vue'
import {calculateFee} from './simulationFee'
import {parseYuanToCents, type SimulationOverview} from './simulationReview'
import {searchInstruments, type Instrument} from '../api/market'
import {useUnsavedDraft} from '../router/useUnsavedDraft'
import {availableSellQuantity, buyRatioQuantity, buyStep, isStarBoard, maxBuyCapacity, minBuyQty, ORDER_FEE_RATES as FEE_RATES, sellRatioQuantity} from './simulationOrderDraft'
import {cancelSimulationOrder,getSimulationOrders,settleSimulationOrders,submitSimulationOrder,type SimulationAccount,type SimulationOrder,type SimulationOrderStatus} from '../api/simulation'
const props=defineProps<{owner:string;account:SimulationAccount|null;overview?:SimulationOverview|null}>()
const emit=defineEmits<{(e:'changed'):void;(e:'orders',orders:SimulationOrder[]):void}>()
const STATUS_LABEL:Record<SimulationOrderStatus,string>={PENDING:'待处理',FILLED:'已成交',CANCELLED:'已撤销',EXPIRED:'已失效',NEEDS_REVIEW:'待核对'}
const RATIOS=[{key:'quarter',label:'1/4',num:1,den:4},{key:'third',label:'1/3',num:1,den:3},{key:'half',label:'1/2',num:1,den:2},{key:'all',label:'全部',num:1,den:1}] as const
const orders=ref<SimulationOrder[]>([]),loaded=ref(false),loading=ref(false),ordersError=ref('')
const now=ref(Date.now());let clockTimer:ReturnType<typeof setInterval>|null=null
const stock=ref(''),side=ref(1),qty=ref(''),limit=ref(''),msg=ref('')
const submitting=ref(false),cancellingId=ref(''),settling=ref(false)
const attempt=ref<{id:string;fingerprint:string}|null>(null)
// —— 07：名称搜索、可用数量、费用/冻结预览与快捷比例（只填表不提交） ——
const stockName=ref(''),suggestions=ref<Instrument[]>([]),suggestOpen=ref(false),activeIndex=ref(-1)
const ratioNote=ref('')
let searchTimer:ReturnType<typeof setTimeout>|undefined,searchSeq=0
let mayOpenSuggestions=false
const normalized=computed(()=>stock.value.trim().toUpperCase())
const instrumentValid=computed(()=>/^(SH|SZ)[0-9]{6}$/.test(normalized.value))
const limitFen=computed(()=>parseYuanToCents(limit.value))
const availableCashFen=computed(()=>props.overview?.cashFen??null)
const frozenCashFen=computed(()=>props.overview?.frozenCashFen??props.account?.frozenCashFen??0)
const heldQty=computed(()=>instrumentValid.value?props.overview?.holdings.find(h=>h.id===normalized.value)?.qty??0:0)
const frozenSellQty=computed(()=>{
 if(!instrumentValid.value)return 0
 return orders.value.filter(o=>o.instrumentId===normalized.value&&o.side===-1&&(o.status==='PENDING'||o.status==='NEEDS_REVIEW')).reduce((sum,o)=>sum+o.qty,0)
})
const availableSellQty=computed(()=>availableSellQuantity(heldQty.value,frozenSellQty.value))
const starBoard=computed(()=>isStarBoard(normalized.value))
const buyMin=computed(()=>minBuyQty(normalized.value))
const buyLotStep=computed(()=>buyStep(normalized.value))
const buyCapacity=computed(()=>instrumentValid.value&&side.value===1&&limitFen.value!=null&&limitFen.value>0&&availableCashFen.value!=null?maxBuyCapacity(availableCashFen.value,limitFen.value,FEE_RATES,normalized.value):null)
const ratioMaxText=computed(()=>{
 if(side.value===1){
  if(availableCashFen.value==null)return '未设置初始资金，无法计算可买上限。'
  if(limitFen.value==null||limitFen.value<=0)return '填写限价后计算可买上限与快捷比例。'
  const cap=buyCapacity.value
  if(!cap||cap.qty<=0)return `可用资金 ${money(availableCashFen.value)} 元不足以买入 ${buyMin.value} 股（限价金额 + 费用上限须不超过可用资金）。`
  const ruleLabel=starBoard.value?`科创板 ${buyMin.value} 股起步、${buyLotStep.value} 股递增`:`整手 ${buyMin.value} 股`
  return `最多可买 ${cap.qty} 股（限价金额 ${money(cap.amountFen)} 元 + 买入费用上限 ${money(cap.feeFen)} 元 ≤ 可用资金 ${money(availableCashFen.value)} 元，${ruleLabel}）。`
 }
 if(availableSellQty.value<=0)return frozenSellQty.value>0?`可卖数量为 0：持仓 ${heldQty.value} 股已被未完成卖出委托冻结 ${frozenSellQty.value} 股。`:'当前没有可卖数量。'
 return `最多可卖 ${availableSellQty.value} 股（按可卖数量已扣未完成卖出委托冻结 ${frozenSellQty.value} 股；卖出允许零股）。`
})
function ratioDisabled(r:{num:number;den:number}){
 if(side.value===1){
  const cap=buyCapacity.value
  return !cap||cap.qty<buyMin.value||buyRatioQuantity(cap.qty,r.num,r.den,buyLotStep.value)<buyMin.value
 }
 return availableSellQty.value<=0||sellRatioQuantity(availableSellQty.value,r.num,r.den)<=0
}
function applyRatio(r:{key:string;label:string;num:number;den:number}){
 ratioNote.value=''
 if(side.value===1){
  const cap=buyCapacity.value
  if(!cap||cap.qty<=0){ratioNote.value=`当前没有可买入的 ${buyMin.value} 股起步数量，未填入。`;return}
  const value=buyRatioQuantity(cap.qty,r.num,r.den,buyLotStep.value)
  if(value<buyMin.value){ratioNote.value=`按 ${r.label} 计算的数量不足 ${buyMin.value} 股，未填入；可改选更大比例。`;return}
  qty.value=String(value)
  const ruleLabel=starBoard.value?`科创板 ${buyMin.value} 股起步、${buyLotStep.value} 股递增`:`整手 ${buyMin.value} 股`
  ratioNote.value='已按 '+r.label+' 填入 '+value+' 股（'+ruleLabel+'，按可用资金、冻结与费用上限计算）；只填数量，未提交委托。'
  return
 }
 const value=sellRatioQuantity(availableSellQty.value,r.num,r.den)
 if(value<=0){ratioNote.value='当前可卖数量为 0，未填入。';return}
 qty.value=String(value)
 ratioNote.value='已按 '+r.label+' 填入 '+value+' 股（按已扣冻结的可卖数量'+(r.num===r.den?'':'向下取整，卖出允许零股')+'）；只填数量，未提交委托。'
}
function invalidateSearch(){
 const seq=++searchSeq
 if(searchTimer!==undefined){clearTimeout(searchTimer);searchTimer=undefined}
 return seq
}
function clearSuggestions(){
 suggestions.value=[];suggestOpen.value=false;activeIndex.value=-1
}
function onStockInput(){
 stockName.value=''
 const seq=invalidateSearch()
 clearSuggestions()
 mayOpenSuggestions=true
 const value=stock.value.trim()
 if(value.length<2||/^(SH|SZ)\d{6}$/i.test(value))return
 searchTimer=setTimeout(()=>{
  searchTimer=undefined
  if(seq===searchSeq)void runSearch(value,seq)
 },220)
}
async function runSearch(value:string,seq:number){
 try{
  const page=await searchInstruments(value,1,8)
  if(seq!==searchSeq)return
  const items=(page.items||[]).filter(item=>/^(SH|SZ)[0-9]{6}$/.test(item.instrumentId)&&(!item.category||item.category==='STOCK')).slice(0,6)
  suggestions.value=items;suggestOpen.value=mayOpenSuggestions&&items.length>0;activeIndex.value=-1
 }catch{if(seq===searchSeq)clearSuggestions()}
}
function onStockFocus(){
 mayOpenSuggestions=true
 if(suggestions.value.length&&!/^(SH|SZ)\d{6}$/i.test(stock.value.trim()))suggestOpen.value=true
}
function closeSuggestions(){mayOpenSuggestions=false;suggestOpen.value=false;activeIndex.value=-1}
function pickStock(item:Instrument){
 invalidateSearch()
 stock.value=item.instrumentId;stockName.value=item.displayName
 clearSuggestions();ratioNote.value=''
}
function stockKey(event:KeyboardEvent){
 if(event.key==='Escape'){closeSuggestions();return}
 if(!suggestions.value.length)return
 if(event.key==='ArrowDown'){event.preventDefault();activeIndex.value=(activeIndex.value+1)%suggestions.value.length;suggestOpen.value=true}
 else if(event.key==='ArrowUp'){event.preventDefault();activeIndex.value=(activeIndex.value-1+suggestions.value.length)%suggestions.value.length;suggestOpen.value=true}
 else if(event.key==='Enter'&&suggestOpen.value&&activeIndex.value>=0){event.preventDefault();pickStock(suggestions.value[activeIndex.value]!)}
}
const dirty=computed(()=>!!(qty.value.trim()||limit.value.trim()))
const discardDraft=useUnsavedDraft(dirty,'模拟委托草稿')
function clearDraft(){
 stock.value='';stockName.value='';qty.value='';limit.value='';msg.value='';ratioNote.value=''
 invalidateSearch();clearSuggestions();attempt.value=null
}
watch([stock,side,limit],()=>{ratioNote.value=''})
function money(fen:number|null|undefined){return ((fen??0)/100).toFixed(2)}
function formatTimestamp(value:string|null){if(!value)return '—';const d=new Date(value);return Number.isNaN(d.getTime())?value:d.toLocaleString('zh-CN',{hour12:false})}
const estimate=computed(()=>{
 try{
  if(!/^[1-9]\d*$/.test(qty.value.trim()))return ''
  const price=parseYuanToCents(limit.value)
  if(price==null||price<=0)return ''
  const count=Number(qty.value.trim())
  if(!Number.isSafeInteger(count))return ''
  const fee=calculateFee(side.value as 1|-1,count,price,FEE_RATES)
  const amount=count*price
  if(!Number.isSafeInteger(amount))return ''
  return side.value===1
   ?`预计冻结 ${money(amount+fee.feeFen)} 元（限价金额 ${money(amount)} 元 + 费用上限 ${money(fee.feeFen)} 元：佣金 ${money(fee.commissionFen)} + 过户费 ${money(fee.transferFen)}）；按实际开盘价成交时按实际费用结算并释放差额`
   :`预计成交费用 ${money(fee.feeFen)} 元（佣金 ${money(fee.commissionFen)} + 印花税 ${money(fee.stampFen)} + 过户费 ${money(fee.transferFen)}），成交后从卖出所得中扣除`
 }catch{return ''}
})
async function loadOrders(){
 if(loading.value)return
 loading.value=true
 try{
  const list=await getSimulationOrders()
  orders.value=list;loaded.value=true;ordersError.value=''
  emit('orders',list)
 }catch(e){ordersError.value=(e as Error).message+' 委托列表读取失败，请重新读取。'}
 finally{loading.value=false}
}
onMounted(()=>{void loadOrders();clockTimer=setInterval(()=>{now.value=Date.now()},1000)})
onUnmounted(()=>{if(clockTimer)clearInterval(clockTimer);invalidateSearch()})
watch(()=>props.owner,()=>{orders.value=[];loaded.value=false;ordersError.value='';msg.value='';attempt.value=null;ratioNote.value='';stockName.value='';invalidateSearch();clearSuggestions();emit('orders',[]);void loadOrders()})
function validationError(){
 const instrument=stock.value.trim().toUpperCase()
 if(!/^(SH|SZ)[0-9]{6}$/.test(instrument))return '请输入沪深股票代码，例如 SH600030，或从名称联想中选择。'
 if(!/^[1-9]\d*$/.test(qty.value.trim()))return '股数须为正整数。'
 const count=Number(qty.value.trim())
 if(!Number.isSafeInteger(count))return '股数过大。'
 if(side.value===1){
  const min=minBuyQty(instrument),step=buyStep(instrument)
  if(count<min||(count-min)%step!==0){
   return isStarBoard(instrument)
    ?`科创板买入须 ${min} 股起步，超出部分按 ${step} 股递增。`
    :'买入数量须为 100 股整数倍；卖出可为任意正整数（含零股）。'
  }
 }
 const price=parseYuanToCents(limit.value)
 if(price==null||price<=0)return '限价须为正数，最多两位小数。'
 if(price>100000000)return '限价超出支持范围。'
 return null
}
async function submitOrder(){
 if(submitting.value)return
 msg.value=''
 const error=validationError()
 if(error){msg.value=error;return}
 const instrument=stock.value.trim().toUpperCase()
 const count=Number(qty.value.trim())
 const price=parseYuanToCents(limit.value)!
 const fingerprint=[instrument,side.value,count,price].join('|')
 if(!attempt.value||attempt.value.fingerprint!==fingerprint)attempt.value={id:crypto.randomUUID(),fingerprint}
 submitting.value=true
 try{
  const created=await submitSimulationOrder({orderId:attempt.value.id,instrumentId:instrument,side:side.value,qty:count,limitPriceFen:price})
  attempt.value=null
  qty.value='';limit.value='';ratioNote.value=''
  msg.value='模拟委托已提交（'+STATUS_LABEL[created.status]+'）：待交易日历确认下一交易日后按开盘价判定。'
  await loadOrders()
  emit('changed')
 }catch(e){
  if(e instanceof ApiError){
   if([400,409,422,503].includes(e.status)){
    attempt.value=null
    msg.value=e.message
    if(e.status===409)await loadOrders()
   }else msg.value=e.message+' 委托提交结果未知，可直接重试（将复用原委托号，避免重复委托）。'
  }else msg.value=(e as Error).message+' 委托提交结果未知，可重试（将复用原委托号）。'
 }finally{submitting.value=false}
}
function deadline(order:SimulationOrder){return order.cancelDeadline??null}
function canCancel(order:SimulationOrder){
 if(order.status!=='PENDING'&&order.status!=='NEEDS_REVIEW')return false
 const cutoff=deadline(order)
 return !cutoff||new Date(cutoff).getTime()>now.value
}
function cutoffLabel(order:SimulationOrder){
 if(order.cancelDeadline)return formatTimestamp(order.cancelDeadline)
 return order.targetDate?order.targetDate+' 09:30（上海时间）':'待交易日历确认'
}
function cancelState(order:SimulationOrder){
 if(order.status!=='PENDING'&&order.status!=='NEEDS_REVIEW')return ''
 const cutoff=deadline(order)
 if(cutoff&&new Date(cutoff).getTime()<=now.value)return '已过开盘截止，等待结算，不可撤销'
 return '开盘截止前可撤销；过截止后只能等待结算核对'
}
function freezeText(order:SimulationOrder){
 if(order.status==='PENDING'||order.status==='NEEDS_REVIEW'){
  return order.side===1
   ?`冻结 ${money(order.reserveCashFen)} 元（限价金额 + 费用上限 ${money(order.feeUpperFen)} 元）`
   :`冻结 ${order.qty} 股可卖股份`
 }
 return order.side===1?'买入冻结已释放':'卖出冻结已释放'
}
async function cancelOrder(order:SimulationOrder){
 if(cancellingId.value||!canCancel(order))return
 if(!window.confirm('撤销该未成交委托？撤销后将释放冻结资金或冻结股份。'))return
 cancellingId.value=order.orderId;msg.value=''
 try{
  const updated=await cancelSimulationOrder(order.orderId)
  await loadOrders()
  emit('changed')
  msg.value=updated.status==='CANCELLED'
   ?'委托已撤销，冻结已释放（'+STATUS_LABEL[updated.status]+'）。'
   :'无法确认撤单截止时间，已转待核对（'+STATUS_LABEL[updated.status]+'）；冻结保留，待交易日历恢复后核对。'
 }catch(e){
  if(e instanceof ApiError&&[400,404,409,503].includes(e.status)){
   msg.value=e.message
   if(e.status===409){await loadOrders();emit('changed')}
  }else msg.value=(e as Error).message+' 撤销结果未知，请重新读取委托列表核对。'
 }finally{cancellingId.value=''}
}
async function checkDue(){
 if(settling.value)return
 settling.value=true;msg.value=''
 try{
  orders.value=await settleSimulationOrders();loaded.value=true;ordersError.value=''
  msg.value='已检查到期委托并刷新委托列表。'
  emit('changed')
 }catch(e){
  msg.value=e instanceof ApiError?e.message:(e as Error).message+' 检查到期委托失败，请稍后重试。'
 }finally{settling.value=false}
}
defineExpose({reload:loadOrders})
</script>
<template>
<section class="order-center" data-test="simulation-order-center">
<div class="order-title"><h3>模拟委托与订单中心</h3>
<InfoTip label="模拟委托规则与风险说明">
<p>与下方手工“添加模拟流水”（补记成交）不同：模拟委托只填写方向、数量和限价，服务端在下一交易日（由交易日历确认）按已发布 RAW 开盘价模拟成交——买入开盘价不高于限价、卖出开盘价不低于限价才成交，否则当日失效；停牌失效，行情未发布等待、缺行情/缺价/服务不可用转“待核对”，不使用旧价格。撤销规则：目标交易日 09:30（上海时间）为截止，严格早于截止可撤；等于或晚于截止只能等待结算，迟到撤销由服务端拒绝，不改变已成交结果；目标日暂缺且日历无法确认时转“待核对”并保留冻结。不连接券商、不自动交易，也不会修改实际持仓。</p>
</InfoTip>
</div>
<p class="hint order-summary">模拟账户 · 绝不连接券商 · 下一交易日按 RAW 开盘价撮合 · 停牌/缺价不盲目成交</p>
<p v-if="account&&account.initialCashFen==null&&side===1" class="hint" data-test="order-cash-hint">当前账号未设置初始资金：买入模拟委托需先设置初始资金；卖出委托只需持有可卖股份。</p>
<form data-test="order-form" @submit.prevent="submitOrder">
<div class="stock-field">
<label for="order-stock-input">股票（名称或代码）</label>
<input id="order-stock-input" v-model.trim="stock" placeholder="例如 贵州茅台 或 SH600030" role="combobox" aria-autocomplete="list" autocomplete="off" :aria-expanded="suggestOpen" :aria-controls="suggestOpen?'order-stock-suggestions':undefined" :aria-activedescendant="suggestOpen&&activeIndex>=0?'order-stock-option-'+activeIndex:undefined" data-test="order-stock" @input="onStockInput" @focus="onStockFocus" @blur="closeSuggestions" @keydown="stockKey">
<ul v-if="suggestOpen" id="order-stock-suggestions" class="stock-suggestions" role="listbox" aria-label="股票联想" data-test="order-stock-suggestions">
<li v-for="(item,index) in suggestions" :key="item.instrumentId" role="presentation">
<button :id="'order-stock-option-'+index" type="button" role="option" tabindex="-1" :aria-selected="index===activeIndex" @mousedown.prevent @click="pickStock(item)"><strong>{{item.displayName}}</strong><span> · {{item.instrumentId}}</span></button>
</li>
</ul>
<span v-if="stockName" class="hint picked-stock" data-test="order-stock-name">已选 {{stockName}}（{{normalized}}）</span>
</div>
<label>方向<select v-model.number="side" data-test="order-side"><option :value="1">买入</option><option :value="-1">卖出</option></select></label>
<label>数量（股）<input inputmode="numeric" v-model.trim="qty" data-test="order-qty" :placeholder="side===1?(starBoard?'科创板 200 起，1 股递增':'买入 100 的整数倍'):'可卖任意正整数'"></label>
<label>限价（元）<input inputmode="decimal" v-model.trim="limit" data-test="order-limit" placeholder="例如 10.50"></label>
<button type="submit" :disabled="submitting" data-test="order-submit">{{submitting?'正在提交…':'提交模拟委托'}}</button>
</form>
<p v-if="instrumentValid&&side===1" class="hint" data-test="order-available">
<template v-if="availableCashFen==null">当前账号未设置初始资金：可看持仓与卖出，但无法计算可用资金与快捷比例。</template>
<template v-else>可用资金 {{money(availableCashFen)}} 元（已扣除未完成买入委托冻结 {{money(frozenCashFen)}} 元）；该股模拟持仓 {{heldQty}} 股。</template>
</p>
<p v-else-if="instrumentValid&&side===-1" class="hint" data-test="order-available">可用数量 {{availableSellQty}} 股（模拟持仓 {{heldQty}} 股<template v-if="frozenSellQty>0">，未完成卖出委托冻结 {{frozenSellQty}} 股</template>）。</p>
<div v-if="instrumentValid" class="ratio-row" role="group" aria-label="快捷比例（只填表不提交）" data-test="order-ratios">
<span class="ratio-label">快捷比例</span>
<button v-for="r in RATIOS" :key="r.key" type="button" :disabled="ratioDisabled(r)" :title="'按'+r.label+'填入数量，不提交委托'" :data-test="'order-ratio-'+r.key" @click="applyRatio(r)">{{r.label}}</button>
<span class="hint" data-test="order-ratio-max">{{ratioMaxText}}</span>
</div>
<p v-if="ratioNote" role="status" class="hint ratio-note" data-test="order-ratio-note">{{ratioNote}}</p>
<p v-if="dirty" role="status" class="hint draft-hint" data-test="order-draft-hint">委托草稿尚未提交（不会自动提交）；离开或刷新前会提醒。<button type="button" class="link-button" :disabled="submitting" data-test="order-clear-draft" @click="clearDraft">清空草稿</button></p>
<p v-if="estimate" class="hint" data-test="order-estimate">{{estimate}}</p>
<p class="hint fee-summary">佣金 0.025%（最低5元）· 印花 0.05% · 过户 0.001%（<InfoTip label="模拟费用与冻结规则">
<template #default>
<p>委托费用按固定模拟费率在服务端计算：佣金万分之 2.5（最低 5 元）、卖出印花税万分之 5、过户费万分之 0.1；买入提交时冻结限价金额与费用上限，卖出冻结可卖股数。冻结资金仍属于账户资产，已计入上方总资产且不重复计入。</p>
</template>
</InfoTip>详情）</p>
<p v-if="msg" role="alert" class="order-msg" data-test="order-message">{{msg}}</p>
<div class="order-actions">
<button type="button" :disabled="settling||loading" @click="checkDue" data-test="order-settle">{{settling?'正在检查到期委托…':'检查到期委托'}}</button>
<button type="button" :disabled="loading" @click="loadOrders" data-test="order-reload">刷新委托列表</button>
</div>
<p v-if="ordersError" role="alert" class="warning" data-test="order-error">{{ordersError}} <button type="button" :disabled="loading" @click="loadOrders" data-test="order-retry">重试读取委托</button></p>
<p v-else-if="loaded&&!orders.length" class="hint" data-test="order-empty">还没有模拟委托。买入委托需先设置初始资金；提交后可在本列表查看待处理、已成交、已撤销、已失效与待核对状态及原因。</p>
<ol v-if="orders.length" class="order-list" data-test="order-list">
<li v-for="o in orders" :key="o.orderId" :class="['order-item',o.status]" data-test="order-item">
<div class="order-head"><span class="badge" data-test="order-status">{{STATUS_LABEL[o.status]}}</span> <strong>{{o.side===1?'买入':'卖出'}} {{o.instrumentId}}</strong> · {{o.qty}} 股 · 限价 {{money(o.limitPriceFen)}} 元</div>
<div class="order-meta" data-test="order-meta">提交日 {{o.submittedDate}} · 目标交易日 {{o.targetDate??'待交易日历确认'}} · {{freezeText(o)}}</div>
<div class="order-deadline" data-test="order-deadline">撤单截止 {{cutoffLabel(o)}} · {{cancelState(o)}} · 下次核对：{{o.targetDate?'目标日 09:30 后检查到期委托':'交易日历确认后刷新/检查'}}</div>
<p class="order-reason" data-test="order-reason">{{o.reason}}</p>
<p v-if="o.status==='FILLED'" class="order-filled" data-test="order-filled">成交流水 #{{o.filledTradeSeq}} · 成交价 {{money(o.filledPriceFen)}} 元 · 费用 {{money(o.filledFeeFen)}} 元 · 成交时间 {{formatTimestamp(o.filledAt)}}</p>
<div class="order-foot"><span class="order-id">委托号 {{o.orderId}}</span><button v-if="canCancel(o)" type="button" :disabled="cancellingId===o.orderId" @click="cancelOrder(o)" data-test="order-cancel">{{cancellingId===o.orderId?'正在撤销…':'撤销'}}</button><span v-else-if="o.status==='PENDING'||o.status==='NEEDS_REVIEW'" class="cutoff-note" data-test="order-cutoff-note">已过截止，等待结算</span></div>
</li>
</ol>
</section>
</template>
<style scoped>
.order-center{margin:14px 0;padding-top:12px;border-top:1px solid var(--border,#e2e8f0)}
.order-center h3{font-size:1em;margin:0 0 8px}
.order-title{display:flex;align-items:center;gap:2px;flex-wrap:wrap}
.order-summary,.fee-summary{display:flex;align-items:center;gap:2px;flex-wrap:wrap;margin:2px 0}
.order-center form{display:flex;flex-wrap:wrap;gap:10px;align-items:end;margin:10px 0}
.order-center label{font-size:.9em}
.order-center input,.order-center select{display:block;padding:8px;border-radius:5px;border:1px solid #94a3b8}
.order-center input{width:145px}
.order-center select{min-width:78px;white-space:nowrap;flex-shrink:0}
.order-center button{padding:8px;border-radius:5px;border:1px solid #94a3b8}
.order-center .hint{color:light-dark(#64748b,#94a3b8);font-size:.92em;line-height:1.6}
.order-center .warning{color:light-dark(#b45309,#fbbf24)}
.order-center .order-msg{margin:8px 0;line-height:1.6;color:light-dark(#1e3a5f,#bfdbfe)}
.order-actions,.order-foot{display:flex;flex-wrap:wrap;gap:10px;align-items:center;justify-content:space-between;margin:8px 0}
.order-list{list-style:none;padding:0;margin:10px 0;display:grid;gap:8px}
.order-item{padding:10px 12px;border:1px solid var(--border,#e2e8f0);border-radius:8px;line-height:1.7}
.order-head{font-variant-numeric:tabular-nums}
.order-meta{font-size:.9em;color:light-dark(#64748b,#94a3b8)}
.order-deadline{font-size:.88em;color:light-dark(#64748b,#94a3b8);margin-top:2px}
.cutoff-note{font-size:.88em;color:light-dark(#b45309,#fbbf24)}
.order-reason{margin:4px 0;font-size:.92em}
.order-filled{margin:4px 0;font-size:.92em;color:light-dark(#166534,#86efac)}
.order-id{font-size:.82em;color:light-dark(#64748b,#94a3b8);word-break:break-all}
.badge{display:inline-block;padding:1px 8px;border-radius:999px;font-size:.85em;background:light-dark(#eef2f7,#223041);color:light-dark(#1e293b,#e2e8f0)}
.order-item.FILLED .badge{background:light-dark(#e6f6ec,#1c3a2a);color:light-dark(#166534,#86efac)}
.order-item.CANCELLED .badge{background:light-dark(#f1f5f9,#2a3340);color:light-dark(#475569,#cbd5e1)}
.order-item.EXPIRED .badge{background:light-dark(#fff4e5,#3a2c18);color:light-dark(#92400e,#fcd34d)}
.order-item.NEEDS_REVIEW .badge{background:light-dark(#fdecec,#3d1f22);color:light-dark(#991b1b,#fca5a5)}
.stock-field{position:relative;display:flex;flex-direction:column;gap:4px}
.stock-field label{font-size:.9em}
.stock-suggestions{position:absolute;inset-inline:0;top:calc(100% + 2px);z-index:6;margin:0;padding:4px;list-style:none;border:1px solid var(--border,#cbd5e1);border-radius:8px;background:light-dark(#fff,#172231);box-shadow:0 6px 16px rgba(35,60,110,.14);max-height:min(16rem,45vh);overflow:auto;min-width:220px}
.stock-suggestions button{display:block;width:100%;min-height:44px;border:0;border-radius:5px;background:transparent;color:inherit;font:inherit;text-align:left;padding:8px;overflow-wrap:anywhere;cursor:pointer}
.stock-suggestions button:hover,.stock-suggestions button[aria-selected="true"]{background:light-dark(#edf3fe,#22334b)}
.stock-suggestions span{font-size:.86em;color:light-dark(#64748b,#94a3b8)}
.picked-stock{margin:0}
.ratio-row{display:flex;flex-wrap:wrap;gap:8px;align-items:center;margin:8px 0 4px;font-size:.9em}
.ratio-row .ratio-label{font-weight:600}
.ratio-row button{min-height:40px;padding:6px 12px}
.ratio-row .hint,.ratio-note,.draft-hint{margin:2px 0}
.draft-hint{color:light-dark(#b45309,#fbbf24)}
.link-button{min-height:32px;padding:2px 8px;border:1px solid var(--border,#cbd5e1);border-radius:6px;background:transparent;color:inherit;font:inherit;cursor:pointer;text-decoration:underline;margin-left:6px}
@media(max-width:480px){.stock-field{flex:1 1 100%}.stock-field input{width:100%}.ratio-row button{flex:1 1 auto}}
</style>
