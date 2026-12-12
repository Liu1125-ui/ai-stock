<script setup lang="ts">
import {request} from '../api/auth'
import {ref,computed,onMounted} from 'vue'
import {book,type Trade} from './userTools'
import {summaries,type Summary} from '../api/market'
const props=defineProps<{owner:string}>()
const key='simulation:'+props.owner
const rows=ref<Trade[]>([]),id=ref(''),date=ref(''),qty=ref(''),price=ref(''),fee=ref('0'),side=ref(1),msg=ref('')
const quotes=ref<Record<string,Summary>>({})
const legacy=ref<Trade[]>([]),loaded=ref(false),saving=ref(false)
try{const data=JSON.parse(sessionStorage.getItem(key)||'[]');if(Array.isArray(data)){book(data);legacy.value=data}}catch{msg.value='无法读取本次会话的流水'}
const positions=computed(()=>book(rows.value))
const curve=computed(()=>rows.value.map((r,i)=>({date:r.date,y:Object.values(book(rows.value.slice(0,i+1))).reduce((n,p)=>n+p.profit,0)})))
const line=computed(()=>{
 const values=curve.value.map(p=>p.y),low=Math.min(0,...values),span=Math.max(0,...values)-low||1
 return values.map((v,i)=>[8+384*i/Math.max(1,values.length-1),92-84*(v-low)/span].join(',')).join(' ')
})
function cents(v:string){return /^\d+(\.\d{1,2})?$/.test(v)?Math.round(Number(v)*100):NaN}
function money(n:number){return (n/100).toFixed(2)}
const path='/users/me/simulation-trades'
async function loadBook(){
 if(saving.value)return
 saving.value=true
 try{
  const data=await request<Trade[]>(path)
  book(data);rows.value=data;loaded.value=true;msg.value=''
 }catch{loaded.value=false;msg.value='未能读取账号流水，请重新读取后再记账。'}
 finally{saving.value=false}
}
onMounted(loadBook)
async function append(add:Trade[]){
 if(!loaded.value||saving.value)return
 const expected=rows.value.length
 saving.value=true
 try{
  const data=await request<Trade[]>(path,'POST',{expected,requestId:crypto.randomUUID(),rows:add})
  book(data);rows.value=data;qty.value='';msg.value='模拟流水已保存至本人账号'
 }catch(e){
  loaded.value=false;msg.value=(e as Error).message+' 请重新读取流水，核对后再操作。'
 }finally{saving.value=false}
}
function save(){
 try{
  if(!/^[1-9]\d*$/.test(qty.value)||rows.value.length>=300)throw Error('股数须为正整数，每个账号最多 300 条。')
  const next=[...rows.value,{date:date.value,id:id.value.toUpperCase(),qty:side.value*Number(qty.value),price:cents(price.value),fee:cents(fee.value)}]
  book(next)
  void append(next.slice(-1))

 }catch(e){msg.value=(e as Error).message}
}
async function refresh(){
 const ids=Object.keys(positions.value)
 quotes.value={}
 try{
  for(let i=0;i<ids.length;i+=20)for(const q of await summaries(ids.slice(i,i+20)))quotes.value[q.instrumentId]=q
  msg.value='已查询日线，缺少收盘价时不计算浮盈亏'
 }catch{msg.value='部分行情无法读取'}
}
function download(){
 const csv=['日期,股票,股数(负数为卖出),成交价(元),费用(元)',...rows.value.map(r=>[r.date,r.id,r.qty,money(r.price),money(r.fee)].join(','))].join('\r\n')
 const a=document.createElement('a');a.href=URL.createObjectURL(new Blob(['\ufeff'+csv],{type:'text/csv'}));a.download='模拟流水.csv';a.click();setTimeout(()=>URL.revokeObjectURL(a.href),1000)
}
</script>
<template><details class="simulation"><summary>模拟买卖与盈亏复盘</summary>
<p>按账号保存，跨设备可查。流水按日期追加，提交后不能直接修改。不会下单或修改实际持仓。买入费用计入成本，卖出按移动平均成本扣费结算，金额单位为元。</p>
<button :disabled="saving" @click="loadBook">重新读取模拟流水</button>
<button v-if="loaded&&!rows.length&&legacy.length" :disabled="saving" @click="append(legacy)">导入本标签页旧流水（{{legacy.length}} 条）</button>
<form @submit.prevent="save">
<label>日期<input type="date" required v-model="date"></label><label>股票<input required placeholder="SH600030" v-model.trim="id"></label>
<select aria-label="方向" v-model="side"><option :value="1">买入</option><option :value="-1">卖出</option></select>
<label>股数<input required v-model.trim="qty"></label><label>成交价<input required v-model.trim="price"></label><label>费用<input required v-model.trim="fee"></label>
<button :disabled="saving||!loaded">添加模拟流水</button></form><p role="status">{{msg}}</p>
<template v-if="rows.length"><button @click="refresh">查询收盘价</button> <button @click="download">导出私人流水 CSV</button>
<p v-for="(p,k) in positions" :key="k">{{k}} · {{p.qty}} 股 · 剩余成本 {{money(p.cost)}} · 已实现 {{money(p.profit)}} · 浮盈亏
<span v-if="p.qty&&quotes[k]?.close">{{money(Math.round(Number(quotes[k]?.close)*100*p.qty)-p.cost)}}（{{quotes[k]?.lastTradeDate}}）</span><span v-else>{{p.qty?'待获取报价':'0.00'}}</span></p>
<figure v-if="rows.length>1"><figcaption>累计已实现盈亏（按流水顺序）</figcaption><svg viewBox="0 0 400 100" width="100%" style="max-width:600px"><polyline fill="none" stroke="#3179d9" stroke-width="2" :points="line"/></svg></figure>
<ol><li v-for="(r,i) in rows" :key="i">{{r.date}} · {{r.id}} · {{r.qty}} 股 × {{money(r.price)}} · 费用 {{money(r.fee)}} · 累计已实现 {{money(curve[i]!.y)}}</li></ol></template></details></template>
<style scoped>.simulation{margin:20px 0}.simulation summary{font-weight:bold;cursor:pointer}.simulation form{display:flex;flex-wrap:wrap;gap:10px;align-items:end}.simulation input{display:block;width:145px}.simulation :is(input,select,button){padding:8px;border-radius:5px;border:1px solid #94a3b8}</style>
