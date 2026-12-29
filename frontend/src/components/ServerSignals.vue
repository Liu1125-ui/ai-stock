<script setup lang="ts">
import {ref,onMounted} from 'vue'
import {request} from '../api/auth'
import {summaries} from '../api/market'
import {describeSignal} from './userTools'
defineProps<{stock?:string;inbox?:boolean}>()
const states:Record<string,string>={NOT_REQUESTED:'未安排邮件',PENDING:'等待投递',SENDING:'投递中',ACCEPTED:'邮件服务器已接收',UNKNOWN:'投递结果未知，不重复发送',CANCELLED:'投递已取消',EXPIRED:'投递已过期',FAILED:'投递失败'}
type Entry={mail_since?:string|null;mail_state?:string;stock:string;result_code:string;trade_day:string|null;checked_at?:string|null}
type Result={mailReady:boolean;mailOpted:boolean;subscriptions:Entry[];signals:Entry[]}
const data=ref<Result>(),error=ref(''),busy=ref(false),names=ref<Record<string,string>>({})
const descriptions:Record<string,string>={WAITING:'等待生效后的新日线',INCOMPLETE:'日线或指标不足',FAILED:'检查失败，等待后续重试',NONE:'未命中技术条件'}
function describe(code:string){return descriptions[code]||describeSignal(code)}
function stockLabel(id:string){const n=names.value[id];return n?`${n}（${id}）`:id}
async function hydrateNames(res:Result){
 const ids=[...new Set([...res.subscriptions.map(s=>s.stock),...res.signals.map(s=>s.stock)])].filter(id=>!names.value[id])
 if(!ids.length)return
 try{const items=await summaries(ids);const next={...names.value};for(const it of items){const n=it.displayName?.trim();if(it.displayNameVerified&&n&&n!==it.instrumentId)next[it.instrumentId]=n};names.value=next}catch{/* optional */}
}
async function load(id?:string,enabled?:boolean,email?:boolean){
 if(busy.value)return
 busy.value=true
 error.value=''
 try{
  const res=await request<Result>('/alerts/technical',id?'POST':'GET',id?{id,enabled,email}:undefined)
  data.value=res
  void hydrateNames(res)
 }catch{
  error.value=id?'操作结果未确认，请先刷新并核对订阅状态。':'技术提示暂不可用，请稍后刷新。'
 }finally{busy.value=false}
}
onMounted(()=>void load())
</script>
<template><section class="signals">
<header><h2>{{inbox?'技术信号':'后台技术跟踪'}}</h2>
<button type="button" :disabled="busy" @click="load()">刷新技术提示</button></header>
<p v-if="error" role="alert">{{error}}</p>
<template v-if="!inbox">
<p>在上方输入框选择沪深股票后开启。账号最多跟踪 6 只，关闭网页后仍由服务器检查最新已发布日线。仅判断订阅日之后的数据，检查最近 21 个正常交易日：MA5 与 MA20 交叉、成交量是否达到前五日均量的两倍（不含当日）、连续 3 个交易日收盘上涨或下跌、收盘是否突破前 20 日最高价/最低价（历史窗口均不含当日）。同股同日合并为一条站内提示，每只股票每日最多一条提醒；仅用于观察，不自动下单。每股邮件需单独开启，仅发送开启日之后的新信号。</p>
<button v-if="stock&&/^(SH|SZ)[0-9]{6}$/.test(stock)&&data&&!data.subscriptions.some(s=>s.stock===stock)" :disabled="busy||!!error||data.subscriptions.length>=6" @click="load(stock,true)">开启 {{stockLabel(stock)}} 后台跟踪</button>
<p v-if="data&&!data.mailReady">邮件服务未启用，站内提示照常记录。</p>
<p v-else-if="data&&!data.mailOpted">请先在<router-link to="/profile">个人中心</router-link>开启预警邮件并验证邮箱。</p>
<p v-if="data&&!data.subscriptions.length">暂无后台跟踪。</p>
<div v-for="s in data?.subscriptions" :key="s.stock">
<router-link :to="'/market/'+s.stock">{{stockLabel(s.stock)}}</router-link>
<span>{{describe(s.result_code)}} · 行情日 {{s.trade_day||'—'}} · 最近检查 {{s.checked_at?new Date(s.checked_at).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai'}):'等待检查'}}</span>
<button :disabled="busy||!!error||(!s.mail_since&&(!data?.mailReady||!data?.mailOpted))" @click="load(s.stock,true,!s.mail_since)">{{s.mail_since?'关闭':'开启'}}该股邮件</button>
<button :disabled="busy||!!error" @click="load(s.stock,false)">停止跟踪，保留记录</button>
</div></template>
<template v-else>
<p v-if="data&&!data.signals.length">暂无技术信号。<router-link to="/alerts">设置后台跟踪</router-link></p>
<div v-for="s in data?.signals" :key="s.stock+':'+s.trade_day"><router-link :to="'/market/'+s.stock">{{stockLabel(s.stock)}}</router-link> {{s.trade_day}} · {{describe(s.result_code)}} · {{states[s.mail_state||'']||'邮件状态未知'}}</div>
</template></section></template>
<style scoped>.signals{margin:18px 0;border:1px solid var(--border);border-radius:12px;padding:16px;line-height:1.7}.signals header,.signals div{display:flex;gap:12px;flex-wrap:wrap;align-items:center}.signals h2{margin:0;font-size:18px}.signals button{background:transparent;border:1px solid currentColor;color:var(--accent);padding:7px;cursor:pointer;border-radius:6px}.signals button:disabled{opacity:.5}</style>
