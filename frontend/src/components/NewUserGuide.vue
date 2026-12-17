<script setup lang="ts">
import {ref,watch} from 'vue'

const props=defineProps<{userId:string}>()
const visible=ref(false)
const key=()=>`aistock:new-user-guide:v1:${props.userId}`

function refresh(){
 if(!props.userId){visible.value=false;return}
 try{visible.value=localStorage.getItem(key())!=='1'}catch{visible.value=true}
}

function dismiss(){
 visible.value=false
 try{localStorage.setItem(key(),'1')}catch{/* 当前页面仍关闭；下次访问会再次提示 */}
}

watch(()=>props.userId,refresh,{immediate:true})
</script>

<template>
 <section v-if="visible" class="first-guide" aria-labelledby="new-user-guide-title" data-testid="new-user-guide">
  <p class="eyebrow">第一次使用</p>
  <h2 id="new-user-guide-title">从这三步开始一次有依据的分析</h2>
  <ol class="guide-steps">
   <li><strong>搜索证券</strong><span>输入代码或名称，查看是否已有行情和五日模型。</span></li>
   <li><strong>查看或加入自选</strong><span>加入自选后，系统会在后台检查并准备所需行情。</span></li>
   <li><strong>发起预测并核验</strong><span>预测完成后，在预测记录按目标交易日查看实际结果。</span></li>
  </ol>
  <p class="boundary">本系统按交易日提供日线辅助分析。历史评价中模型并非在每个样本都优于价格不变基线；系统不承诺准确率或收益，结果不构成投资建议。</p>
  <div class="guide-actions">
   <a href="#stock-query">去搜索股票</a>
   <button type="button" data-testid="new-user-guide-dismiss" @click="dismiss">不再显示</button>
   <span>之后可在页面顶部“使用指南与最近浏览”重新查看步骤。</span>
  </div>
 </section>
</template>

<style scoped>
.first-guide{width:calc(100% - 40px);max-width:1180px;margin:14px auto 0;padding:18px 20px;border:1px solid var(--border);border-radius:12px;background:var(--surface);color:var(--ink);box-sizing:border-box}
.eyebrow{font-size:13px;font-weight:600;color:var(--accent);margin:0}
h2{font-size:20px;line-height:1.4;margin:4px 0 12px}
.guide-steps{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:12px;list-style:none;padding:0;margin:0}
.guide-steps li{border-left:3px solid var(--accent);padding:2px 0 2px 12px;min-width:0}
.guide-steps strong{display:block;margin-bottom:4px}
.guide-steps span,.boundary,.guide-actions span{font-size:14px;color:var(--muted);overflow-wrap:anywhere}
.boundary{margin:14px 0 0;line-height:1.6}
.guide-actions{display:flex;flex-wrap:wrap;align-items:center;gap:10px 16px;margin-top:12px}
.guide-actions a,.guide-actions button{min-height:44px;padding:6px 12px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:var(--accent);font:inherit;cursor:pointer;text-decoration:none}
.guide-actions button{color:var(--muted)}
.guide-actions :focus-visible{outline:3px solid var(--accent);outline-offset:3px}
@media(max-width:760px){.first-guide{padding:16px}.guide-steps{grid-template-columns:1fr}}
</style>
