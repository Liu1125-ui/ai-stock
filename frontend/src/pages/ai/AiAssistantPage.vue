<script setup lang="ts">
import {computed,onUnmounted,ref,watch} from 'vue'
import {useAuthStore} from '../../stores/auth'
import {clearAiContext,currentAiContext} from '../../stores/aiContext'
import {savedTime} from '../../components/savedTime'
import {shortVersionId} from '../../components/versionLabel'
import {fetchStockNames} from '../../components/stockNames'
const auth=useAuthStore()
const context=computed(()=>currentAiContext(auth.profile?.userId))
const stockName=ref('')
let alive=true,seq=0
const contextCode=computed(()=>context.value?.label.match(/\b((?:SH|SZ)\d{6}|HK\d{5})\b/)?.[1]??'')
watch(contextCode,async code=>{
 stockName.value=''
 if(!code)return
 const turn=++seq
 const map=await fetchStockNames([code])
 if(alive&&turn===seq)stockName.value=map.get(code)??''
},{immediate:true})
onUnmounted(()=>{alive=false;seq++})
function clear(){clearAiContext(auth.profile?.userId)}
const entries=[
 {title:'单股行情与分析',desc:'看指标与股票分析后直接追问',to:'/',action:'去行情首页'},
 {title:'预测记录',desc:'查看五日预测结果并生成解释',to:'/predictions',action:'查看预测记录'},
 {title:'股票对比',desc:'解读多股历史对比与差异',to:'/comparisons',action:'打开股票对比'},
 {title:'持仓估值',desc:'解读单份持仓快照的盈亏与风险',to:'/portfolio',action:'打开我的持仓'},
] as const
</script>
<template>
 <main class="account-wrap">
  <section class="account-card wide ai-hub">
   <header class="hub-head">
    <p class="eyebrow">有依据的辅助问答</p>
    <h1>AI 问答</h1>
    <p class="hub-sub">基于已保存数据回答 · 不能修改持仓、预测 · 不会自动发起调用</p>
   </header>

   <section class="ai-current" :class="{active:!!context}" data-test="ai-current-context" aria-labelledby="ai-current-title">
    <div class="current-head">
     <h2 id="ai-current-title">当前记录上下文</h2>
     <button v-if="context" type="button" class="ghost-btn" data-test="ai-clear-context" @click="clear">清除</button>
    </div>
    <template v-if="context">
     <div class="current-body">
      <div class="current-meta">
       <div class="current-title">
        <strong>{{context.label}}</strong>
        <span v-if="stockName" class="name-pill">{{stockName}}</span>
       </div>
       <p class="meta-line">
        <span :title="context.recordId">编号 {{shortVersionId(context.recordId)}}</span>
        <span>· {{savedTime(context.updatedAt)}}</span>
       </p>
      </div>
      <router-link :to="context.route" class="primary-link" data-test="ai-return-record">回到原记录 →</router-link>
     </div>
    </template>
    <p v-else class="empty-line">还没有当前记录，从下方任一入口打开即可。</p>
   </section>

   <div class="ai-contexts" aria-label="问答入口">
    <router-link v-for="item in entries" :key="item.to" :to="item.to" class="entry-card">
     <div>
      <h2>{{item.title}}</h2>
      <p>{{item.desc}}</p>
     </div>
     <span class="entry-cta">{{item.action}} →</span>
    </router-link>
   </div>

   <footer class="hub-foot">
    <span>结果仅供辅助参考，不构成投资建议。</span>
    <router-link to="/help">数据与模型边界</router-link>
   </footer>
  </section>
 </main>
</template>

<style scoped>
.ai-hub{max-width:960px}
.hub-head h1{font-size:30px;margin:4px 0 8px}
.hub-sub{margin:0;color:var(--muted);font-size:14px}
.ai-current{border:1px solid var(--border);border-radius:14px;padding:18px 20px;margin:22px 0;background:var(--surface)}
.ai-current.active{border-color:color-mix(in srgb,var(--accent) 40%,var(--border));background:light-dark(#f6f9ff,#1a2639)}
.current-head{display:flex;align-items:center;justify-content:space-between;gap:12px;margin-bottom:10px}
.current-head h2{font-size:14px;font-weight:600;color:var(--muted);margin:0}
.current-body{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:14px 20px}
.current-meta{min-width:0}
.current-title{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
.current-title strong{font-size:18px;color:var(--ink)}
.name-pill{display:inline-flex;align-items:center;padding:2px 8px;border-radius:6px;font-size:13px;font-weight:600;background:var(--surface);border:1px solid var(--border);color:var(--ink)}
.meta-line{margin:4px 0 0;font-size:13px;color:var(--muted)}
.empty-line{margin:0;color:var(--muted);font-size:14px}
.ghost-btn{min-height:34px;padding:4px 12px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:var(--muted);font:inherit;font-size:13px;cursor:pointer}
.ghost-btn:hover{color:var(--ink)}
.primary-link{display:inline-flex;align-items:center;justify-content:center;min-height:42px;padding:0 18px;border-radius:9px;background:var(--accent,#315ed0);color:#fff;font-size:14px;font-weight:600;white-space:nowrap}
.ai-contexts{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:14px;margin:20px 0}
.entry-card{display:flex;flex-direction:column;justify-content:space-between;gap:14px;border:1px solid var(--border);border-radius:12px;padding:18px 20px;background:var(--surface);color:inherit;transition:border-color .15s,box-shadow .15s}
.entry-card:hover{border-color:var(--accent,#315ed0);box-shadow:0 4px 14px rgba(23,37,61,.06)}
.entry-card h2{font-size:17px;margin:0 0 4px;color:var(--ink)}
.entry-card p{margin:0;font-size:14px;color:var(--muted);line-height:1.5}
.entry-cta{font-size:14px;font-weight:600;color:var(--accent,#315ed0)}
.hub-foot{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:8px 16px;margin-top:20px;padding-top:14px;border-top:1px solid var(--border);font-size:13px;color:var(--muted)}
.hub-foot a{color:var(--accent,#315ed0)}
@media(max-width:680px){.hub-head h1{font-size:26px}.ai-contexts{grid-template-columns:1fr}.primary-link{width:100%}}
</style>
