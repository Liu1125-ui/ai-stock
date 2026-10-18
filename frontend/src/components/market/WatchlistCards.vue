<script setup lang="ts">
import {onMounted,onBeforeUnmount,ref} from 'vue'
import {publishedModels,supportsFiveDayPrediction,type PublishedModel} from '../../api/predictions'
import type {WatchlistItem} from '../../api/watchlist'
import type {Summary} from '../../api/market'
import {formatDecimal} from './format'
defineProps<{items:WatchlistItem[];summaries:Record<string,Summary>;marketError?:string;busyId?:string}>()
defineEmits<{remove:[id:string]}>()
const models=ref<PublishedModel[]>([]),modelsLoading=ref(true),modelsError=ref(false)
let generation=0
async function loadModels(){
 const turn=++generation;models.value=[];modelsLoading.value=true;modelsError.value=false
 try{const result=await publishedModels();if(turn===generation)models.value=result.items}
 catch{if(turn===generation)modelsError.value=true}
 finally{if(turn===generation)modelsLoading.value=false}
}
const supported=(id:string)=>models.value.some(model=>supportsFiveDayPrediction(model,id))
const unavailableReason=()=>modelsLoading.value?'正在检查预测能力':modelsError.value?'暂无法确认预测模型':'暂无支持该股票的已发布五日模型'
onMounted(()=>void loadModels());onBeforeUnmount(()=>{generation++})
</script>
<template><div v-if="items.length" class="watch-cards"><article v-for="item in items" :key="item.instrumentId" class="watch-card"><div><p class="stock-code">{{item.instrumentId}}</p><p class="stock-name"><span v-if="summaries[item.instrumentId]?.displayName">{{summaries[item.instrumentId]?.displayName}} · </span>{{summaries[item.instrumentId]?.displayNameVerified && summaries[item.instrumentId]?.displayName?'名称已核验':'名称待核验'}}</p><p class="stock-date">{{summaries[item.instrumentId]?.state==='AVAILABLE'?`日线截至 ${summaries[item.instrumentId]?.lastTradeDate}`:'暂无已发布行情'}}</p></div><div class="watch-price"><strong v-if="summaries[item.instrumentId]?.close">{{formatDecimal(summaries[item.instrumentId]?.close??null,2)}}</strong><span v-else>—</span><small>未复权收盘价</small></div><div class="watch-actions"><router-link class="action-link" :to="`/market/${item.instrumentId}`">查看分析</router-link><span class="prediction-entry"><router-link v-if="supported(item.instrumentId)&&!modelsLoading&&!modelsError" class="action-link" :to="`/market/${item.instrumentId}/predict`">发起预测</router-link><template v-else><el-button text disabled :title="unavailableReason()">发起预测</el-button><small role="status">{{unavailableReason()}}</small></template></span><el-button text type="danger" :loading="busyId===item.instrumentId" :disabled="!!busyId" @click="$emit('remove',item.instrumentId)">移除自选</el-button></div></article></div><p v-else class="empty-note">还没有自选股。先搜索股票，再加入自己的列表。</p><p v-if="marketError" class="inline-warning" role="status">{{marketError}}；自选记录仍可查看和移除。</p><p v-if="modelsError" class="inline-warning" role="status">暂无法确认预测模型，行情和自选记录仍可使用。<el-button text @click="loadModels">重新检查预测入口</el-button></p></template>
<style scoped>.watch-cards{display:grid;gap:12px}.watch-card{display:grid;grid-template-columns:minmax(140px,1fr) minmax(115px,.6fr) auto;align-items:center;gap:18px;background:#fff;border:1px solid var(--border);border-radius:12px;padding:18px 22px}.stock-code{font-weight:700;font-size:18px;margin:0}.stock-name,.stock-date,.watch-price small{display:block;color:var(--muted);font-size:13px;margin:2px 0}.watch-price strong{display:block;font-size:22px}.watch-actions{display:flex;align-items:center;gap:8px;flex-wrap:wrap}.prediction-entry{display:inline-flex;flex-direction:column;align-items:flex-start}.prediction-entry small{max-width:210px;white-space:normal;font-size:12px;color:var(--muted)}.action-link{font-weight:600;padding:9px}.empty-note{color:var(--muted);padding:24px}.inline-warning{color:#a0481b;font-size:14px}@media(max-width:760px){.watch-card{grid-template-columns:1fr 1fr}.watch-actions{grid-column:1/-1}}@media(max-width:420px){.watch-card{grid-template-columns:1fr}.watch-actions{grid-column:auto}}</style>
