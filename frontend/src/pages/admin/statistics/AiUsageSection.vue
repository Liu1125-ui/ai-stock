<script setup lang="ts">
import {computed} from 'vue'
import type {AiUsageSummary} from '../../../api/aiUsage'
import {number,aiKindLabels,aiErrorLabels} from './statisticsPresentation'
const props=defineProps<{usage:AiUsageSummary}>()
const empty=computed(()=>props.usage.events==='0')
function errorLabel(code:string){return aiErrorLabels[code]??'其他错误'}
</script>
<template>
<div class="ai-usage" data-test="ai-usage">
  <p v-if="empty" role="status" class="stats-empty" data-test="ai-usage-empty">暂无 AI 用量：所选期间没有 AI 调用记录，以下计数均为 0。</p>
  <p class="small stats-window" data-test="ai-usage-window">统计窗口：{{usage.meta.window.from}} 至 {{usage.meta.window.to}}（上海日期，含首尾两天）。</p>
  <dl class="stats-kpis" data-test="ai-usage-kpis">
    <div><dt>事件总数</dt><dd>{{number(usage.events)}}</dd></div>
    <div><dt>成功</dt><dd>{{number(usage.success)}}</dd></div>
    <div><dt>失败</dt><dd>{{number(usage.failed)}}</dd></div>
    <div><dt>缓存命中</dt><dd>{{number(usage.cacheHits)}}</dd></div>
    <div><dt>外部请求</dt><dd>{{number(usage.externalRequests)}}</dd></div>
    <div><dt>缓存命中率</dt><dd>{{usage.cacheHitRate===null?'暂无样本':usage.cacheHitRate+'%'}}</dd></div>
    <div><dt>未知用量事件</dt><dd>{{number(usage.unknownTokenUsageEvents)}}</dd></div>
    <div><dt>并发上限 / 忙拒</dt><dd>{{number(usage.concurrency.limit)}} / {{number(usage.concurrency.busyRejects)}}</dd></div>
  </dl>
  <div class="ai-usage-grid">
    <section aria-label="AI 调用分类">
      <h3>调用分类</h3>
      <div class="stats-scroll" tabindex="0" role="region" aria-label="AI 调用分类表，可横向滚动">
        <table><thead><tr><th scope="col">分类</th><th scope="col">事件数</th></tr></thead>
          <tbody><tr v-for="k in usage.kinds" :key="k.key" :data-test="'ai-usage-kind-'+k.key"><th scope="row">{{aiKindLabels[k.key]??k.key}}</th><td>{{number(k.count)}}</td></tr></tbody>
        </table>
      </div>
    </section>
    <section aria-label="AI 错误码">
      <h3>错误码</h3>
      <p v-if="!usage.errorCodes.length" class="small" data-test="ai-usage-errors-empty">暂无错误码。</p>
      <div v-else class="stats-scroll" tabindex="0" role="region" aria-label="AI 错误码表，可横向滚动" data-test="ai-usage-errors">
        <table><thead><tr><th scope="col">错误码</th><th scope="col">次数</th></tr></thead>
          <tbody><tr v-for="e in usage.errorCodes" :key="e.key" :data-test="'ai-usage-error-'+e.key"><th scope="row">{{errorLabel(e.key)}}（{{e.key}}）</th><td>{{number(e.count)}}</td></tr></tbody>
        </table>
      </div>
    </section>
  </div>
  <section aria-label="Token 用量" data-test="ai-usage-tokens">
    <h3>Token 用量</h3>
    <dl class="stats-kpis">
      <div><dt>已知用量事件</dt><dd>{{number(usage.tokenUsage.knownEvents)}}</dd></div>
      <div><dt>未知用量事件</dt><dd>{{number(usage.tokenUsage.unknownEvents)}}</dd></div>
      <div><dt>Prompt tokens · 已知合计</dt><dd>{{usage.tokenUsage.promptTokens===null?'未知':number(usage.tokenUsage.promptTokens)}}</dd></div>
      <div><dt>Completion tokens · 已知合计</dt><dd>{{usage.tokenUsage.completionTokens===null?'未知':number(usage.tokenUsage.completionTokens)}}</dd></div>
      <div><dt>Total tokens · 已知合计</dt><dd>{{usage.tokenUsage.totalTokens===null?'未知':number(usage.tokenUsage.totalTokens)}}</dd></div>
    </dl>
    <p class="small" data-test="ai-usage-token-note">{{usage.tokenUsage.partial?'部分事件未返回 token 用量：合计仅累加已知值，缺失项记为未知，不按 0 计。':'已记录的 token 用量均来自模型返回的已知值；未返回时记为未知，不按 0 计。'}}缓存命中与未调用模型的事件不产生 token 用量。</p>
  </section>
  <section aria-label="并发与统计口径" data-test="ai-usage-concurrency">
    <h3>并发与统计口径</h3>
    <p class="small">并发上限 {{number(usage.concurrency.limit)}}：{{usage.concurrency.basis}}；窗口内忙拒 {{number(usage.concurrency.busyRejects)}} 次（{{usage.concurrency.busyErrorCode}}）；范围 {{usage.concurrency.scope}}。</p>
    <details><summary>查看统计口径与隐私说明</summary>
      <ul class="small">
        <li>Token：{{usage.unknown.tokenUsage}}</li>
        <li>未知用量事件：{{usage.unknown.unknownTokenUsageEvents}}</li>
        <li>缓存命中率：{{usage.unknown.cacheHitRate}}</li>
        <li>外部请求：{{usage.unknown.externalRequests}}</li>
        <li>并发与忙拒：{{usage.unknown.concurrency}}</li>
        <li>隐私：{{usage.unknown.privacy}}</li>
        <li>空数据：{{usage.unknown.empty}}</li>
      </ul>
    </details>
  </section>
</div>
</template>
<style>
.ai-usage-grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:24px;margin:18px 0}
.ai-usage h3{margin:18px 0 8px;font-size:17px}
.ai-usage .stats-empty{padding:12px 16px;background:var(--canvas);border-radius:8px;font-weight:600}
.ai-usage .stats-window{margin:10px 0 0}
@media (max-width:720px){.ai-usage-grid{grid-template-columns:minmax(0,1fr)}}
</style>
