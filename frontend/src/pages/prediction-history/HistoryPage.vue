<script setup lang="ts">
import {savedTime} from '../../components/savedTime'
import PredictionScorecard from './PredictionScorecard.vue'
import PredictionReplay from './PredictionReplay.vue'
import PredictionExample from "../prediction/PredictionExample.vue"
import SavedResultChanges from '../../components/SavedResultChanges.vue'
import {predictionChanges} from '../../components/savedResultChanges'
import PageState from '../../components/PageState.vue'
import {computed,nextTick,onMounted,onUnmounted,ref,watch} from 'vue'
import {useRoute} from 'vue-router'
import {useAuthStore} from '../../stores/auth'
import {predictionHistory,prediction,hidePrediction,predictionFailure,type PredictionHistory,type PredictionRecord} from '../../api/predictions'
import {summaries} from '../../api/market'
import PredictionResult from '../prediction/PredictionResult.vue'
import FusionPreviewPanel from './FusionPreviewPanel.vue'
const route=useRoute()
const auth=useAuthStore()
const history=ref<PredictionHistory|null>(null)
const stockNames=ref(new Map<string,string>())
const detail=ref<PredictionRecord|null>(null)
const page=ref(1)
const error=ref('')
const detailError=ref('')
const notice=ref('')
const busy=ref(false)
let generation=0,listRequest=0,selection=0
const selectedId=ref('')
const reading=ref(false)
// Move one keyed detail row so the saved comparison baseline survives selection changes.
const rows=computed(()=>{
 const items:(PredictionRecord|null)[]=[...(history.value?.items??[])]
 const index=items.findIndex(item=>item?.predictionId===selectedId.value)
 items.splice(index+1,0,null) // A deep link may refer to a record outside this page.
 return items
})
function clearSelection(){
 selection++
 selectedId.value=''
 reading.value=false
 detail.value=null
 detailError.value=''
}
async function loadStockNames(items:PredictionRecord[],owner:number,request:number){
 const ids=[...new Set(items.map(record=>record.instrumentId))]
 if(!ids.length)return
 try{
  const results=await summaries(ids)
  if(owner!==generation||request!==listRequest)return
  const names=new Map<string,string>()
  for(const stock of results){
   const name=stock.displayName?.trim()
   if(stock.displayNameVerified&&name&&name!==stock.instrumentId)names.set(stock.instrumentId,name)
  }
  stockNames.value=names
 }catch{
  // Stock labels are optional; history and its saved predictions remain usable.
 }
}
async function load(){
 if(!auth.profile)return
 const owner=generation,request=++listRequest
 busy.value=true
 error.value=''
 try{
  const result=await predictionHistory(page.value)
  if(owner===generation&&request===listRequest){
   history.value=result
   void loadStockNames(result.items,owner,request)
  }
 }catch(e){
  if(owner===generation&&request===listRequest)error.value='读取预测记录失败。'+(e as Error).message
 }finally{if(owner===generation&&request===listRequest)busy.value=false}
}
async function view(id:string){
 if(!auth.profile)return
 if(reading.value&&selectedId.value===id)return
 selectedId.value=id
 reading.value=true
 const owner=generation,chosen=++selection
 if(detail.value?.predictionId!==id)detail.value=null
 detailError.value=''
 try{
  const result=await prediction(id)
  if(owner===generation&&chosen===selection)detail.value=result
 }catch(e){
  if(owner===generation&&chosen===selection)detailError.value='读取预测详情失败。'+(e as Error).message
 }finally{if(owner===generation&&chosen===selection)reading.value=false}
}
async function hide(id:string){
 if(!window.confirm('从本人列表隐藏此记录？已保存的预测依据仍会保留。'))return
 const owner=generation
 error.value=''
 try{
  notice.value=''
  await hidePrediction(id)
  if(owner!==generation)return
  notice.value='已从本人列表隐藏。预测依据仍随原记录保存。'
  if(selectedId.value===id)clearSelection()
  await load()
 }catch(e){if(owner===generation)error.value=(e as Error).message}
}
function linkedId(){
 const id=route.query.predictionId
 return typeof id==='string'&&/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(id)?id:null
}
function loadLinked(){
 const id=selectedId.value||linkedId()
 void load()
 if(id)void view(id)
}
onMounted(async()=>{
 const id=linkedId()
 if(id)void view(id)
 await load()
 if(id&&selectedId.value===id){
  await nextTick()
  document.querySelector('.history-list .detail-row')?.scrollIntoView?.({block:'start'})
 }
})
watch(page,()=>{clearSelection();void load()})
watch(()=>auth.profile?.userId,owner=>{
 generation++
 clearSelection()
 history.value=null
 stockNames.value=new Map()
 notice.value=''
 detailError.value=''
 error.value=''
 busy.value=false
 if(page.value!==1)page.value=1
 else if(owner)void load()
},{flush:'sync'})
onUnmounted(()=>{generation++})
</script>
<template><main class="account-wrap"><section class="account-card wide"><p class="eyebrow">本人记录</p><h1>预测历史</h1><PredictionExample/><PredictionScorecard v-if="auth.profile && history && !busy" :key="auth.profile.userId" :names="stockNames"/><PredictionReplay v-if="auth.profile && history && !busy" :key="'replay-'+auth.profile.userId" :names="stockNames"/><p class="hint">数值与生成时版本保持原样；隐藏只影响列表。成功记录的详情可查看真实行情验证进度及历史版本。</p><PageState v-if="error" kind="error" :message="error"/><p v-if="notice" role="status">{{notice}}</p><el-button :loading="busy" @click="loadLinked">刷新记录</el-button><PageState v-if="busy" kind="loading" message="正在加载本人记录…"/><PageState v-else-if="history&&!history.items.length" kind="empty" message="当前没有可见预测记录。可从行情分析页发起五日预测。"/>
<ul class="history-list">
 <li v-for="r in rows" :key="r?.predictionId ?? 'detail'" v-show="r ? !busy : !!selectedId"
     :class="r ? 'record-row' : 'detail-row'">
  <template v-if="r">
   <div>
    <strong>{{stockNames.get(r.instrumentId) || '股票名称暂不可用'}} · {{r.horizon}}交易日</strong>
    <p><time :datetime="r.createdAt">{{savedTime(r.createdAt)}}</time> · {{r.state==='SUCCEEDED'?'数值已生成':r.state==='RUNNING'?'正在处理':predictionFailure(r.errorCode)}}</p>
   </div>
   <div class="actions">
    <el-button :aria-expanded="selectedId===r.predictionId" @click="selectedId===r.predictionId?clearSelection():view(r.predictionId)">
     {{selectedId===r.predictionId?'收起详情':'查看详情'}}
    </el-button>
    <el-button @click="hide(r.predictionId)">隐藏</el-button>
   </div>
  </template>
  <template v-else>
   <p v-if="reading" role="status">正在读取详情…</p>
   <div v-if="detailError" role="alert">
    <PageState kind="error" :message="detailError"/>
    <el-button @click="view(selectedId)">重试</el-button>
   </div>
   <SavedResultChanges :owner="auth.profile?.userId" :snapshot="predictionChanges(detail)"/>
   <PredictionResult v-if="detail" :key="detail.predictionId" :record="detail" historical/>
  </template>
 </li>
</ul>
<el-pagination v-if="history&&history.total>history.size" v-model:current-page="page" :page-size="history.size" :total="history.total" layout="prev,pager,next"/><FusionPreviewPanel v-if="history?.items.length" :records="history.items"/></section></main></template>
<style scoped>
.history-list{padding:0;list-style:none}
.record-row{display:flex;justify-content:space-between;align-items:center;gap:16px;padding:18px 0;border-bottom:1px solid var(--border)}
.record-row>div{min-width:0;overflow-wrap:anywhere}
.actions{flex-shrink:0}
.record-row p,.detail-row>p{margin:6px 0;color:var(--muted)}
.detail-row{scroll-margin-top:90px;min-width:0;padding:12px 0;overflow-wrap:anywhere;border-bottom:1px solid var(--border)}
@media(max-width:680px){.record-row{align-items:flex-start;flex-direction:column}}
</style>
