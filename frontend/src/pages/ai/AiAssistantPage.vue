<script setup lang="ts">
import {computed} from 'vue'
import {useAuthStore} from '../../stores/auth'
import {clearAiContext,currentAiContext} from '../../stores/aiContext'
const auth=useAuthStore()
const context=computed(()=>currentAiContext(auth.profile?.userId))
function clear(){clearAiContext(auth.profile?.userId)}
function when(value:string){const date=new Date(value);return Number.isNaN(date.getTime())?'时间未知':date.toLocaleString('zh-CN',{timeZone:'Asia/Shanghai',hour12:false})}
</script>
<template>
 <main class="account-wrap">
  <section class="account-card wide ai-help">
   <p class="eyebrow">有依据的辅助问答</p>
   <h1>AI 问答</h1>
   <p class="hint">本系统不提供无边界的通用聊天。AI 只基于当前账号有权查看的已保存数据回答，不能修改持仓、预测，也不能执行交易。</p>
   <p class="hint">页面不会自动发起 AI 请求。只有你明确点击生成或发送问题时才会调用模型，并可能产生费用；指标、预测值和数字由程序核对，自然语言仍可能有误差。</p>

   <section class="ai-current" data-test="ai-current-context" aria-labelledby="ai-current-title">
    <div class="current-head">
     <h2 id="ai-current-title">当前记录上下文</h2>
     <button v-if="context" type="button" data-test="ai-clear-context" @click="clear">清除上下文</button>
    </div>
    <template v-if="context">
     <p><strong>{{context.label}}</strong> · 记录 {{context.recordId}} · 更新于 {{when(context.updatedAt)}}</p>
     <router-link :to="context.route" data-test="ai-return-record">回到原记录</router-link>
     <p class="hint">这里只保存记录类型、定位编号和来源路由，不保存问题、回答、金额或密钥；不会自动发送数据。</p>
    </template>
    <p v-else class="hint">还没有当前记录。打开一份行情分析、预测记录、股票对比或持仓估值后，这里会显示可回跳的来源；不会自动发送任何数据。</p>
   </section>

   <div class="ai-contexts">
    <article>
     <h2>单股行情与分析</h2>
     <p>在行情首页搜索并打开股票，生成或选择一份“AI 股票分析”，再在下方继续提问。</p>
     <router-link to="/">去行情首页</router-link>
    </article>
    <article>
     <h2>预测记录</h2>
     <p>打开一条成功的五日预测，在结果下方生成或查看“AI 预测解释”。</p>
     <router-link to="/predictions">查看预测记录</router-link>
    </article>
    <article>
     <h2>股票对比</h2>
     <p>打开一份已保存的多股对比，使用“AI 比较解释”和绑定该对比的问答。</p>
     <router-link to="/comparisons">打开股票对比</router-link>
    </article>
    <article>
     <h2>持仓估值</h2>
     <p>生成或选择一份本人持仓估值，再使用“持仓问答”；发送前需要确认数据使用说明。</p>
     <router-link to="/portfolio">打开我的持仓</router-link>
    </article>
   </div>

   <p class="boundary">AI 不会读取他人数据，不会自动发起调用；回答中引用的日期、金额和预测版本以页面显示及“查看依据”为准。涉及投资判断时，请把它当作辅助说明，而不是收益保证或操作指令。</p>
   <p class="ai-links"><router-link to="/help">查看数据与模型边界</router-link><router-link to="/">返回行情首页</router-link></p>
  </section>
 </main>
</template>

<style scoped>
.ai-help h1{font-size:30px;margin:6px 0 12px}
.ai-current{border:1px solid var(--border);border-radius:12px;padding:16px;margin:18px 0;background:var(--surface)}
.current-head{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:10px}
.current-head h2{font-size:19px;margin:0}
.ai-current p{line-height:1.7;color:var(--muted);overflow-wrap:anywhere}
.ai-current strong{color:var(--ink)}
.ai-current button{min-height:40px;padding:6px 12px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:var(--ink);font:inherit;cursor:pointer}
.ai-current a{display:inline-flex;align-items:center;min-height:44px;font-weight:600}
.ai-contexts{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:16px;margin:24px 0}
.ai-contexts article{border:1px solid var(--border);border-radius:12px;padding:18px;min-width:0;background:var(--surface)}
.ai-contexts h2{font-size:19px;margin:0 0 8px}
.ai-contexts p{line-height:1.7;color:var(--muted);overflow-wrap:anywhere}
.ai-contexts a,.ai-links a{display:inline-flex;align-items:center;min-height:44px;font-weight:600}
.boundary{line-height:1.8;border-inline-start:3px solid var(--accent);padding-inline-start:12px;color:var(--muted);overflow-wrap:anywhere}
.ai-links{display:flex;flex-wrap:wrap;gap:12px 22px;margin-top:22px}
@media(max-width:680px){.ai-help h1{font-size:26px}.ai-contexts{grid-template-columns:1fr}}
</style>
