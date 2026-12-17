<script setup lang="ts">
import {computed, ref} from 'vue'
import {useRoute} from 'vue-router'
import LearningCatalogPanel from './LearningCatalogPanel.vue'
import RiskQuizPanel from './RiskQuizPanel.vue'
import KnowledgeQuizPanel from './KnowledgeQuizPanel.vue'

const route = useRoute()
const catalogRefresh = ref(0)
const article = computed(() => typeof route.query.article === 'string' ? route.query.article : undefined)
const from = computed(() => typeof route.query.from === 'string' ? route.query.from : undefined)
</script>

<template>
  <main class="learning-page">
    <header class="learning-head">
      <p class="eyebrow">学习中心</p>
      <h1>指标、行情与模拟规则</h1>
      <p class="lead">按关键词搜索知识条目、收藏常用内容，并用知识测验与风险自测检查理解程度。页面内容只用于学习与规则说明，不构成投资建议；风险自测与测验结果不改变账号权限、历史持仓或预测记录。</p>
      <nav class="quick-nav" aria-label="学习中心分区">
        <a href="#learning-catalog">学习条目</a>
        <a href="#knowledge-quiz">知识测验</a>
        <a href="#risk-quiz-section">风险自测</a>
        <router-link to="/help">使用说明与名词解释</router-link>
      </nav>
    </header>
    <div class="learning-stack">
      <LearningCatalogPanel :article="article" :from="from" :refresh-key="catalogRefresh" />
      <KnowledgeQuizPanel />
      <RiskQuizPanel @updated="catalogRefresh += 1" />
    </div>
  </main>
</template>

<style scoped>
.learning-page{max-width:1100px;margin:auto;padding:28px 24px 72px}
.learning-head{margin-bottom:18px}
.eyebrow{font-size:13px;font-weight:600;color:var(--accent);margin:0}
h1{font-size:clamp(24px,4vw,30px);line-height:1.3;margin:4px 0 10px}
.lead{font-size:14px;color:var(--muted);line-height:1.7;margin:0 0 10px;overflow-wrap:anywhere}
.quick-nav{display:flex;flex-wrap:wrap;gap:6px 14px}
.quick-nav a{display:inline-flex;align-items:center;min-height:44px;font-size:14px;font-weight:600}
.learning-stack{display:grid;gap:18px;min-width:0}
@media(max-width:620px){.learning-page{padding:20px 14px 56px}}
</style>
