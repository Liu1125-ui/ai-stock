<script setup lang="ts">
import PageState from '../../components/PageState.vue'
import {onMounted,onUnmounted,ref,watch} from 'vue'
import {useRoute} from 'vue-router'
import {useAuthStore} from '../../stores/auth'
import {predictionHistory,prediction,hidePrediction,predictionFailure,type PredictionHistory,type PredictionRecord} from '../../api/predictions'
import PredictionResult from '../prediction/PredictionResult.vue'
import FusionPreviewPanel from './FusionPreviewPanel.vue'
const route=useRoute();
const auth=useAuthStore(),history=ref<PredictionHistory|null>(null),detail=ref<PredictionRecord|null>(null),page=ref(1),error=ref(''),busy=ref(false);let generation=0,selection=0
async function load(){const token=++generation;selection++;busy.value=true;error.value='';detail.value=null;history.value=null;try{const value=await predictionHistory(page.value);if(token===generation)history.value=value}catch(e){if(token===generation)error.value=(e as Error).message}finally{if(token===generation)busy.value=false}}
async function view(id:string){const token=generation,chosen=++selection;detail.value=null;error.value='';try{const value=await prediction(id);if(token===generation&&chosen===selection)detail.value=value}catch(e){if(token===generation&&chosen===selection)error.value=(e as Error).message}}
async function hide(id:string){if(!window.confirm('从本人列表隐藏此记录？已保存的预测依据仍会保留。'))return;const token=generation;error.value='';try{await hidePrediction(id);if(token===generation)await load()}catch(e){if(token===generation)error.value=(e as Error).message}}
async function loadLinked(){const id=detail.value?.predictionId||route.query.predictionId;const token=generation+1,chosen=selection+1;await load();if(token===generation&&selection===chosen&&typeof id==='string'&&/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(id))await view(id)}
onMounted(()=>void loadLinked());watch(page,()=>void load());watch(()=>auth.profile?.userId,()=>{page.value=1;void load()});onUnmounted(()=>{generation++})
</script>
<template><main class="account-wrap"><section class="account-card wide"><p class="eyebrow">本人记录</p><h1>预测历史</h1><p class="hint">数值与生成时版本保持原样；隐藏只影响列表。成功记录的详情可查看真实行情验证进度及历史版本。</p><PageState v-if="error" kind="error" :message="error"/><el-button :loading="busy" @click="loadLinked">刷新记录</el-button><PageState v-if="busy" kind="loading" message="正在加载本人记录…"/><PageState v-else-if="history&&!history.items.length" kind="empty" message="当前没有可见预测记录。可从行情分析页发起五日预测。"/><ul v-else-if="history" class="history-list"><li v-for="r in history.items" :key="r.predictionId"><div><strong>{{r.instrumentId}} · {{r.horizon}}交易日</strong><p>{{r.createdAt}} · {{r.state==='SUCCEEDED'?'数值已生成':r.state==='RUNNING'?'正在处理':predictionFailure(r.errorCode)}}</p></div><div><el-button @click="view(r.predictionId)">查看详情</el-button><el-button @click="hide(r.predictionId)">隐藏</el-button></div></li></ul><el-pagination v-if="history&&history.total>history.size" v-model:current-page="page" :page-size="history.size" :total="history.total" layout="prev,pager,next"/><FusionPreviewPanel v-if="history?.items.length" :records="history.items"/><PredictionResult v-if="detail" :record="detail" historical/></section></main></template>
<style scoped>.history-list{padding:0;list-style:none}.history-list li{display:flex;justify-content:space-between;align-items:center;gap:16px;padding:18px 0;border-bottom:1px solid var(--border)}.history-list p{margin:6px 0;color:var(--muted)}@media(max-width:680px){.history-list li{align-items:flex-start;flex-direction:column}}</style>
