<script setup lang="ts">
import {ref,watch,onBeforeUnmount} from 'vue'
import {request} from '../../api/auth'
const props=defineProps<{id:string}>()
type Kind='notices'|'fund-flow'
type Item={date:string;articleId?:string;title?:string;amount?:string}
type Snapshot={instrumentId:string;fetchedAt:string;items:Item[]}
const kinds:Kind[]=['notices','fund-flow']
const labels={notices:'公司公告','fund-flow':'资金流向'}
const results=ref<Partial<Record<Kind,Snapshot>>>({})
const state=ref<Partial<Record<Kind,string>>>({})
let generation=0
watch(()=>props.id,()=>{generation++;results.value={};state.value={}},{flush:'sync'})
onBeforeUnmount(()=>{generation++})
async function read(kind:Kind){
 if(state.value[kind]==='loading')return
 const seq=generation
 state.value[kind]='loading'
 try{
  const response=await request<Snapshot>('/instruments/'+props.id+'/'+kind)
  if(seq!==generation)return
  if(response.instrumentId!==props.id||!Array.isArray(response.items))throw Error()
  results.value[kind]=response
  state.value[kind]='done'
 }catch{if(seq===generation)state.value[kind]='error'}
}
</script>
<template>
 <section class="context" aria-label="公告与资金流向">
  <article v-for="kind in kinds" :key="kind">
   <header>
    <h3>{{labels[kind]}}</h3>
    <button type="button" :disabled="state[kind]==='loading'" @click="read(kind)">{{state[kind]==='loading'?'读取中…':state[kind]==='error'?'重试':results[kind]?'刷新':'查看'+labels[kind]}}</button>
   </header>
   <small>{{kind==='notices'?'最近 10 条 · 按公告日期展示，点击标题查看披露详情':'最近 5 个交易日 · 主力净流入（万元），负数为净流出'}}</small>
   <p v-if="state[kind]==='error'" role="alert">{{labels[kind]}}暂时无法读取。{{results[kind]?'已保留上次结果。':'可稍后重试。'}}</p>
   <template v-if="results[kind]">
    <p v-if="!results[kind]?.items.length">来源暂未返回记录。</p>
    <div v-for="row in results[kind]?.items" :key="row.articleId||row.date" class="entry">
     <time>{{row.date}}</time>
     <a v-if="kind==='notices'" :href="'https://data.eastmoney.com/notices/detail/'+id.slice(2)+'/'+row.articleId+'.html'" target="_blank" rel="noopener noreferrer">{{row.title}}</a>
     <strong v-else>{{row.amount}}</strong>
    </div>
    <p v-if="kind==='fund-flow'">按来源的大单与超大单净额合计核对，缺失或不一致的日期跳过。盘中数值可能变化。<a :href="'https://data.eastmoney.com/zjlx/'+id.slice(2)+'.html'" target="_blank" rel="noopener noreferrer">查看来源</a></p>
    <small>东方财富 · 读取于 {{new Date(results[kind]!.fetchedAt).toLocaleString('zh-CN')}} · 缓存 10 分钟</small>
   </template>
   <p v-if="kind==='notices'"><a :href="'https://vip.stock.finance.sina.com.cn/corp/go.php/vCB_AllNewsStock/symbol/'+id.toLowerCase()+'.phtml'" target="_blank" rel="noopener noreferrer">查看个股新闻（新浪财经）</a></p>
  </article>
 </section>
</template>
<style scoped>
.context{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,320px),1fr));gap:16px;margin-block:20px}
article{min-width:0;background:var(--surface);padding:16px;border-radius:14px;border:1px solid var(--border);overflow-wrap:anywhere}
header,.entry{display:flex;flex-wrap:wrap;align-items:baseline;justify-content:space-between;gap:10px}
h3{margin:0 0 12px}
button{min-height:42px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:inherit;cursor:pointer;padding:6px 12px}
.entry{padding-block:12px;border-bottom:1px solid var(--border);font-variant-numeric:tabular-nums}
.entry a{flex:1 1 170px}
small,time{color:var(--muted);line-height:1.7}
</style>
