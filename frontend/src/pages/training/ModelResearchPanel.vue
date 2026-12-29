<script setup lang="ts">
import {onUnmounted,ref,watch} from 'vue'
import {ApiError} from '../../api/auth'
import {modelApplicability,modelComparison,type ApplicabilityView,type ModelComparisonView} from '../../api/modelEvaluation'
import {useAuthStore} from '../../stores/auth'
import {applicabilityNote,formatRatioPercent,maeDifference,periodLabel} from './modelEvaluationView'

const auth=useAuthStore()
const comparison=ref<ModelComparisonView|null>(null)
const applicability=ref<ApplicabilityView|null>(null)
const comparisonBusy=ref(false)
const applicabilityBusy=ref(false)
const comparisonError=ref('')
const applicabilityError=ref('')
let generation=0

function message(value:unknown){
  if(value instanceof ApiError){
    if(value.status===401)return '请先登录后查看模型研究。'
    if(value.status===404)return '模型研究入口暂不可用。'
  }
  return value instanceof Error?value.message:'加载暂未完成。'
}

async function loadComparison(){
  if(comparisonBusy.value)return
  const current=generation
  comparisonBusy.value=true
  comparisonError.value=''
  try {
    const data=await modelComparison()
    if(current===generation)comparison.value=data
  } catch(reason){if(current===generation)comparisonError.value=message(reason)}
  finally {if(current===generation)comparisonBusy.value=false}
}

async function loadApplicability(){
  if(applicabilityBusy.value)return
  const current=generation
  applicabilityBusy.value=true
  applicabilityError.value=''
  try {
    const data=await modelApplicability()
    if(current===generation)applicability.value=data
  } catch(reason){if(current===generation)applicabilityError.value=message(reason)}
  finally {if(current===generation)applicabilityBusy.value=false}
}

function reload(){
  void loadComparison()
  void loadApplicability()
}

watch(()=>auth.profile?.userId,user=>{
  generation++
  comparison.value=null
  applicability.value=null
  comparisonBusy.value=false
  applicabilityBusy.value=false
  comparisonError.value=''
  applicabilityError.value=''
  if(user)reload()
},{immediate:true})

onUnmounted(()=>{generation++})

const ruleLabels:Record<string,string>={
  'model-comparison-v1':'模型留出对照规则（第 1 版）',
  'model-applicability-v1':'市场状态适用规则（第 1 版）',
}
const ruleLabel=(code:string)=>ruleLabels[code]??code
const date=(value:string)=>new Date(value).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai',hour12:false})
</script>

<template>
  <section class="research-card" aria-labelledby="model-comparison-heading" :aria-busy="comparisonBusy">
    <h2 id="model-comparison-heading">模型对照</h2>
    <p class="research-hint">对照各已发布模型与价格不变基线在独立留出样本上的平均误差，只描述历史统计，不排名、不判断优劣。</p>
    <button type="button" :disabled="comparisonBusy" @click="loadComparison">刷新对照</button>
    <p v-if="comparisonBusy&&!comparison" role="status">正在加载模型对照…</p>
    <p v-if="comparisonError" role="alert">{{comparisonError}}</p>
    <template v-if="comparison">
      <p class="research-hint">{{comparison.notice}}</p>
      <div v-if="comparison.items.length" class="research-table" role="region" aria-label="模型对照表" tabindex="0">
        <table>
          <caption>模型与价格不变基线的平均误差</caption>
          <thead>
            <tr>
              <th scope="col">模型</th><th scope="col">验证范围</th><th scope="col">标的</th><th scope="col">样本数</th>
              <th scope="col">模型 MAE</th><th scope="col">基线 MAE</th><th scope="col">与基线差距</th>
              <th scope="col">区间</th><th scope="col">登记时间</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in comparison.items" :key="item.modelId+'-'+item.scope+'-'+(item.instrumentId??'')">
              <th scope="row">{{item.artifactId}}</th>
              <td>{{item.scopeLabel}}</td>
              <td>{{item.instrumentId??'—'}}</td>
              <td>{{item.sampleCount}}</td>
              <td>{{formatRatioPercent(item.modelMae)}}</td>
              <td>{{formatRatioPercent(item.baselineMae)}}</td>
              <td>{{maeDifference(item.modelMae,item.baselineMae)}}</td>
              <td>{{periodLabel(item.periodFrom,item.periodThrough)}}</td>
              <td>{{date(item.registeredAt)}}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else>暂无满足对照条件的已发布模型。</p>
      <div v-if="comparison.excluded.length" class="research-table" role="region" aria-label="未列入对照的模型" tabindex="0">
        <table>
          <caption>未列入对照的模型与原因</caption>
          <thead><tr><th scope="col">模型</th><th scope="col">原因</th></tr></thead>
          <tbody>
            <tr v-for="item in comparison.excluded" :key="item.modelId+'-'+item.artifactId">
              <th scope="row">{{item.artifactId}}</th>
              <td>{{item.reason}}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p class="research-hint" :title="comparison.ruleVersion">对比口径：{{ruleLabel(comparison.ruleVersion)}}。</p>
    </template>
  </section>

  <section class="research-card" aria-labelledby="model-applicability-heading" :aria-busy="applicabilityBusy">
    <h2 id="model-applicability-heading">模型适用范围</h2>
    <button type="button" :disabled="applicabilityBusy" @click="loadApplicability">刷新适用范围</button>
    <p v-if="applicabilityBusy&&!applicability" role="status">正在加载适用范围…</p>
    <p v-if="applicabilityError" role="alert">{{applicabilityError}}</p>
    <template v-if="applicability">
      <p class="research-hint">{{applicability.notice}}</p>
      <p class="research-hint">市场状态划分：{{applicability.marketStateRule}}</p>
      <p class="research-hint">
        已验证记录 {{applicability.verifiedRecords}} 条，可分类 {{applicability.classifiedRecords}} 条，未分类 {{applicability.unclassifiedRecords}} 条。
      </p>
      <div v-if="applicability.groups.length" class="research-table" role="region" aria-label="模型适用范围表" tabindex="0">
        <table>
          <caption>按模型与市场状态分组的历史统计</caption>
          <thead>
            <tr>
              <th scope="col">模型</th><th scope="col">市场状态</th><th scope="col">样本数</th><th scope="col">验证点数</th>
              <th scope="col">平均归一化 MAE</th><th scope="col">基线平均归一化 MAE</th><th scope="col">说明</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="group in applicability.groups" :key="group.modelId+'-'+group.artifactId+'-'+group.marketState">
              <th scope="row">{{group.artifactId}}</th>
              <td>{{group.marketStateLabel}}</td>
              <td>{{group.sampleCount}}</td>
              <td>{{group.verifiedPointCount}}</td>
              <td>{{formatRatioPercent(group.avgNormalizedMae)}}</td>
              <td>{{formatRatioPercent(group.avgBaselineNormalizedMae)}}</td>
              <td>{{applicabilityNote(group.insufficient)}}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else>暂无满足分类条件的验证记录。</p>
      <div v-if="Object.keys(applicability.unclassifiedReasons).length" class="research-table" role="region" aria-label="未分类原因" tabindex="0">
        <table>
          <caption>未分类原因</caption>
          <thead><tr><th scope="col">原因</th><th scope="col">记录数</th></tr></thead>
          <tbody>
            <tr v-for="(count,reason) in applicability.unclassifiedReasons" :key="reason">
              <th scope="row">{{reason}}</th>
              <td>{{count}}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p class="research-hint" :title="applicability.ruleVersion">适用口径：{{ruleLabel(applicability.ruleVersion)}}；至少 {{applicability.minSamples}} 条样本才具备统计参考。</p>
    </template>
  </section>
</template>

<style scoped>
.research-card{min-width:0;margin-block:14px;padding:20px;border:1px solid var(--border);border-radius:14px;background:var(--surface);box-shadow:0 4px 16px rgb(24 45 80 / 4%);overflow-wrap:anywhere;font-variant-numeric:tabular-nums}
.research-card h2{margin:0 0 8px;font-size:18px;line-height:1.4}
.research-card h2::before{content:"";display:inline-block;width:4px;height:15px;margin-right:8px;border-radius:4px;background:var(--accent);vertical-align:-2px}
.research-hint{color:var(--muted);line-height:1.6;margin:0 0 8px;font-size:13.5px}
.research-table{max-width:100%;overflow-x:auto;margin-top:12px}
table{width:100%;border-collapse:collapse;text-align:left;font-size:13.5px}
caption{text-align:left;font-weight:700;padding-bottom:6px;font-size:14px}
td,th{padding:8px;border-bottom:1px solid var(--border);white-space:nowrap}
thead th{color:var(--muted);font-size:12.5px;font-weight:600;background:color-mix(in srgb,var(--canvas) 75%,transparent)}
button{min-height:40px;padding:6px 14px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:var(--ink);font:inherit;font-size:14px;font-weight:600;cursor:pointer;margin-bottom:8px}
button:hover:not(:disabled){background:var(--canvas)}
button:disabled{opacity:.55;cursor:not-allowed}
button:focus-visible,.research-table:focus-visible{outline:2px solid var(--accent);outline-offset:2px}
</style>
