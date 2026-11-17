<script setup lang="ts">
import PageState from '../../components/PageState.vue'
import {computed,onMounted,onUnmounted,ref,watch} from 'vue'
import {useRoute} from 'vue-router'
import {analysisReturn,listReturn} from '../../router/listContext'
import {ApiError} from '../../api/auth'
import {useAuthStore} from '../../stores/auth'
import {publishedModels,supportsFiveDayPrediction,createPrediction,prediction,type PublishedModel,type PredictionInput,type PredictionRecord} from '../../api/predictions'
import PredictionResult from './PredictionResult.vue'
const route=useRoute(),auth=useAuthStore(),models=ref<PublishedModel[]>([]),selected=ref(''),error=ref(''),catalogError=ref(''),busy=ref(false),loading=ref(false),record=ref<PredictionRecord|null>(null),pending=ref<PredictionInput|null>(null),pendingId=ref<string|null>(null)
const stock=computed(()=>String(route.params.id||'')),owner=computed(()=>auth.profile?.userId||''),supported=computed(()=>models.value.filter(m=>supportsFiveDayPrediction(m,stock.value))),canSubmit=computed(()=>!busy.value&&!loading.value&&!!owner.value&&(!!pending.value||supported.value.some(m=>m.modelId===selected.value)))
const returnTarget=computed(()=>listReturn(route.query.from)||analysisReturn(route.query.from,stock.value)||{path:'/market/'+stock.value})
let turn=0,timer:ReturnType<typeof setTimeout>|undefined
const key=()=>`aistock:prediction-request:${owner.value}:${stock.value}`
function remember(){try{if(pending.value)sessionStorage.setItem(key(),JSON.stringify({...pending.value,predictionId:pendingId.value}));else sessionStorage.removeItem(key())}catch{}}
function restore(){try{const raw=sessionStorage.getItem(key());if(raw){const saved=JSON.parse(raw) as PredictionInput & {predictionId?:string};if(saved.instrumentId===stock.value&&saved.horizon===5&&typeof saved.operationId==='string'&&/^[a-f0-9-]{36}$/.test(saved.operationId)&&typeof saved.modelId==='string'){pendingId.value=typeof saved.predictionId==='string' && /^[a-f0-9-]{36}$/i.test(saved.predictionId)?saved.predictionId:null;return {operationId:saved.operationId,modelId:saved.modelId,instrumentId:saved.instrumentId,horizon:5}}}}catch{}return null}
async function load(){const token=++turn;clearTimeout(timer);busy.value=false;loading.value=true;record.value=null;error.value='';catalogError.value='';models.value=[];pendingId.value=null;pending.value=restore();if(pendingId.value)void poll(pendingId.value,token);try{const catalog=await publishedModels();if(token!==turn)return;models.value=catalog.items;selected.value=pending.value?.modelId||supported.value.find(m=>m.recommended)?.modelId||supported.value[0]?.modelId||''}catch(e){if(token===turn)catalogError.value=(e as Error).message}finally{if(token===turn)loading.value=false}}
function follow(value:PredictionRecord,token:number){if(token!==turn)return;record.value=value;error.value='';if(value.state==='RUNNING'){pendingId.value=value.predictionId;remember();timer=setTimeout(()=>void poll(value.predictionId,token),3000)}else{pending.value=null;pendingId.value=null;remember()}}
async function poll(id:string,token:number){try{follow(await prediction(id),token)}catch(e){if(token===turn)error.value=(e as Error).message}}
async function submit(){
 if(!canSubmit.value)return
 const token=turn
 if(pendingId.value){
  clearTimeout(timer);busy.value=true;error.value=''
  try{await poll(pendingId.value,token)}finally{if(token===turn)busy.value=false}
  return
 }
 record.value=null;busy.value=true;error.value='';clearTimeout(timer);if(!pending.value){pending.value={operationId:crypto.randomUUID(),modelId:selected.value,instrumentId:stock.value,horizon:5};remember()}try{follow(await createPrediction({...pending.value}),token)}catch(e){if(token===turn){if(e instanceof ApiError&&[400,404,409,413,422].includes(e.status)){pending.value=null;remember();error.value=e.message}else error.value=(e as Error).message+'。结果尚未确认，重试会复用原请求编号。'}}finally{if(token===turn)busy.value=false}}
onMounted(()=>void load());watch([stock,owner],()=>void load());onUnmounted(()=>{turn++;clearTimeout(timer)})
</script>
<template><main class="account-wrap"><section class="account-card wide"><router-link :to="returnTarget">{{returnTarget.path==='/watchlist'?'← 返回自选股':returnTarget.path==='/'?'← 返回行情':'← 返回行情分析'}}</router-link><p class="eyebrow">Transformer 时序预测</p><h1>{{stock}} · 五交易日预测</h1><p class="hint">从已发布模型生成参考结果，保存模型、行情和输入版本，便于后续核对。</p><PageState v-if="pending&&!busy&&(!record||error)" kind="pending" :message="error || (pendingId?'正在恢复原预测记录，可查询原预测状态。':'原预测请求的结果待确认。可使用原编号重试或查看本人记录。')"/>
<PageState v-else-if="error" kind="error" :message="error"/>
<PageState v-if="loading" kind="loading" message="正在读取已发布模型…"/>
<PageState v-else-if="catalogError" kind="error" :message="'读取模型目录失败。'+catalogError" :action-label="pending?undefined:'重新读取模型'" @action="load"/>
<PageState v-else-if="!supported.length&&!pending" kind="empty" message="暂无已发布且支持此股票的五日模型。管理员审核后才能发起新的预测。"/><el-form label-position="top"><el-form-item label="预测模型"><el-select v-model="selected" :disabled="busy||!!pending" placeholder="请选择已发布模型" aria-label="预测模型"><el-option v-for="m in supported" :key="m.modelId" :value="m.modelId" :label="m.artifactId+(m.recommended?'（推荐）':'')"/></el-select></el-form-item><p>预测期：未来5个交易日。首次准备输入可能需要等待一至两分钟。</p><div class="prediction-actions"><el-button data-test="predict" type="primary" :disabled="!canSubmit" :loading="busy" @click="submit">{{pendingId?'查询原预测状态':pending?'用原编号重试':'发起五日预测'}}</el-button><router-link to="/predictions">查看本人预测记录</router-link><el-button v-if="!busy&&!pending" @click="load">刷新模型列表</el-button></div></el-form><PageState v-if="busy" kind="loading" :message="pendingId?'正在查询原预测状态…':'正在核对模型与输入并计算，成功后自动保存。'"/><PredictionResult v-if="record" :record="record"/></section></main></template>
<style scoped>.prediction-actions{display:flex;gap:18px;align-items:center;flex-wrap:wrap}.el-select{width:100%;max-width:680px}.el-button{min-height:44px}</style>
