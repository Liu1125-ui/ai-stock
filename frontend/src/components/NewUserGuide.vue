<script setup lang="ts">
import {computed,onMounted,onUnmounted,reactive,ref,watch} from 'vue'
import {getPreferences} from '../api/learning'
import {listWatchlist} from '../api/watchlist'
import {predictionHistory} from '../api/predictions'
import {getSimulationTrades} from '../api/simulation'
import {GUIDE_RESTORE_EVENT,dismissGuide,guideVisible,recentAnalysisPath} from './newUserGuide'

type StepKey='preference'|'watchlist'|'analysis'|'prediction'|'simulation'|'review'
interface Step{key:StepKey;title:string;body:string;action:string;to?:string;anchor?:string}

const props=defineProps<{userId:string}>()
const visible=ref(false)
const loading=ref(false)
const error=ref('')
const recent=ref('')
const status=reactive<Record<StepKey,boolean>>({preference:false,watchlist:false,analysis:false,prediction:false,simulation:false,review:false})
const checked=reactive<Record<StepKey,boolean>>({preference:false,watchlist:false,analysis:false,prediction:false,simulation:false,review:false})
const keys:StepKey[]=['preference','watchlist','analysis','prediction','simulation','review']
let generation=0

function resetStatus(){
  for(const key of keys){
    status[key]=false
    checked[key]=false
  }
  error.value=''
}

function refreshVisibility(){
  visible.value=guideVisible(props.userId)
}

function dismiss(){
  dismissGuide(props.userId)
  visible.value=false
}

async function refreshProgress(){
  const owner=props.userId
  if(!owner)return
  const turn=++generation
  resetStatus()
  loading.value=true
  const localRecent=recentAnalysisPath(owner)
  const [preference,watchlist,predictions,trades]=await Promise.allSettled([
    getPreferences(),listWatchlist(1),predictionHistory(1),getSimulationTrades(),
  ])
  if(turn!==generation||owner!==props.userId)return
  let failed=false
  if(preference.status==='fulfilled'){
    checked.preference=true
    status.preference=preference.value.onboardingState==='SAVED'
  }else failed=true
  if(watchlist.status==='fulfilled'){
    checked.watchlist=true
    status.watchlist=watchlist.value.total>0||watchlist.value.items.length>0
  }else failed=true
  checked.analysis=true
  status.analysis=!!localRecent
  recent.value=localRecent
  if(predictions.status==='fulfilled'){
    checked.prediction=true
    const items=predictions.value.items||[]
    status.prediction=items.some(item=>item.state==='SUCCEEDED')||(predictions.value.total>items.length&&items.length===20)
  }else failed=true
  if(trades.status==='fulfilled'){
    checked.simulation=true
    checked.review=true
    const valid=(trades.value||[]).filter(trade=>!trade.voided)
    status.simulation=valid.length>0
    status.review=valid.some(trade=>!!trade.prediction?.predictionId)
  }else{
    failed=true
  }
  if(failed)error.value='部分步骤状态暂时无法读取，未标为完成；请稍后重试。'
  loading.value=false
}

const steps=computed<Step[]>(()=>[
  {key:'preference',title:'设置使用偏好',body:'在个人中心保存首页优先模式与解读口径；也可以先跳过，之后随时修改。',action:'去个人中心',to:'/profile'},
  {key:'watchlist',title:'加入第一只自选股',body:'搜索证券并加入自选，系统会检查并准备所需行情。',action:'去搜索股票',anchor:'#stock-query'},
  {key:'analysis',title:'查看一次行情分析',body:'打开任意证券的分析页，查看日线、指标解释与数据日期。',action:recent.value?'打开最近分析':'搜索并查看分析',...(recent.value?{to:recent.value}:{anchor:'#stock-query'})},
  {key:'prediction',title:'保存一次五日预测',body:'条件满足时发起五日预测，完成后在预测记录按目标交易日核验；不要求调用付费模型或 AI。',action:'查看预测记录',to:'/predictions'},
  {key:'simulation',title:'记一笔模拟交易',body:'在模拟账本登记虚拟买卖流水，与真实持仓分开；可先看账本里的新手引导。',action:'进入模拟账户',to:'/simulation'},
  {key:'review',title:'在预测复盘中对照一次',body:'为模拟流水关联预测后，在“预测复盘”对照预测原点、真实行情核验与模拟盈亏。',action:'打开预测复盘',to:'/simulation?tab=review'},
])
const doneCount=computed(()=>keys.filter(key=>checked[key]&&status[key]).length)
function stateLabel(key:StepKey){
  if(!checked[key])return loading.value?'状态读取中':'暂无法确认'
  return status[key]?'已完成':'未完成'
}
function stateCode(key:StepKey){
  if(!checked[key])return loading.value?'loading':'unknown'
  return status[key]?'done':'pending'
}

function onRestore(event:Event){
  const detail=(event as CustomEvent<string>).detail
  if(detail&&detail!==props.userId)return
  visible.value=true
  void refreshProgress()
}

watch(()=>props.userId,()=>{
  generation++
  resetStatus()
  recent.value=''
  refreshVisibility()
  if(visible.value)void refreshProgress()
})

onMounted(()=>{
  refreshVisibility()
  window.addEventListener(GUIDE_RESTORE_EVENT,onRestore)
  if(visible.value)void refreshProgress()
})
onUnmounted(()=>{
  generation++
  window.removeEventListener(GUIDE_RESTORE_EVENT,onRestore)
})
</script>

<template>
 <section v-if="visible" class="first-guide" aria-labelledby="new-user-guide-title" data-testid="new-user-guide">
  <div class="guide-head">
   <div>
    <p class="eyebrow">第一次使用</p>
    <h2 id="new-user-guide-title">按六个步骤完成第一次有依据的分析</h2>
   </div>
   <button type="button" class="guide-close" data-testid="new-user-guide-close" aria-label="关闭新手引导" @click="dismiss">关闭</button>
  </div>
  <p class="guide-progress" role="status" data-test="new-user-guide-progress">已完成 {{doneCount}}/6 步 · 只按已有业务记录判断，点击下方入口不会直接标为完成，也不会自动发起预测、AI 或交易。
   <button v-if="error" type="button" class="retry-guide" data-test="new-user-guide-retry" :disabled="loading" @click="refreshProgress">{{loading?'读取中…':'重试状态读取'}}</button>
  </p>
  <p v-if="error" class="error" role="alert" data-test="new-user-guide-error">{{error}}</p>
  <ol class="guide-steps">
   <li v-for="(step,index) in steps" :key="step.key" :data-step="step.key" :data-done="checked[step.key]&&status[step.key]?'true':'false'">
    <div class="step-head">
     <span class="step-no" aria-hidden="true">{{index+1}}</span>
     <strong>{{step.title}}</strong>
     <em class="step-state" :data-state="stateCode(step.key)">{{stateLabel(step.key)}}</em>
    </div>
    <p>{{step.body}}</p>
    <router-link v-if="step.to" :to="step.to">{{step.action}}</router-link>
    <a v-else :href="step.anchor">{{step.action}}</a>
   </li>
  </ol>
  <p class="boundary">本系统按交易日提供日线辅助分析。历史评价中模型并非在每个样本都优于价格不变基线；系统不承诺准确率或收益，结果不构成投资建议。</p>
  <div class="guide-actions">
   <router-link to="/help">查看完整使用说明</router-link>
   <router-link to="/simulation">模拟账本新手引导</router-link>
   <button type="button" data-testid="new-user-guide-dismiss" @click="dismiss">跳过引导（之后可恢复）</button>
   <span>之后可在顶部“更多 → 重新显示新手引导”恢复。</span>
  </div>
 </section>
</template>

<style scoped>
.first-guide{width:calc(100% - 40px);max-width:1180px;margin:14px auto 0;padding:18px 20px;border:1px solid var(--border);border-radius:12px;background:var(--surface);color:var(--ink);box-sizing:border-box}
.guide-head{display:flex;align-items:flex-start;justify-content:space-between;gap:12px}
.eyebrow{font-size:13px;font-weight:600;color:var(--accent);margin:0}
h2{font-size:20px;line-height:1.4;margin:4px 0 12px}
.guide-close{font:inherit;min-height:40px;padding:6px 12px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:var(--muted);cursor:pointer;flex:none}
.guide-progress{font-size:14px;line-height:1.7;color:var(--muted);margin:0 0 12px;overflow-wrap:anywhere}
.retry-guide{font:inherit;min-height:36px;padding:4px 10px;margin-left:6px;border:1px solid var(--border);border-radius:8px;background:var(--canvas);color:var(--accent);cursor:pointer}
.error{color:light-dark(#b42318,#ffb4ab);font-size:14px;margin:0 0 10px}
.guide-steps{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:12px;list-style:none;padding:0;margin:0}
.guide-steps li{border:1px solid var(--border);border-left:3px solid var(--accent);border-radius:10px;padding:10px 12px;min-width:0;background:var(--canvas);overflow-wrap:anywhere}
.guide-steps li[data-done="true"]{border-left-color:light-dark(#1a7f4b,#7ee2a8)}
.step-head{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
.step-no{display:inline-grid;place-items:center;width:22px;height:22px;border-radius:50%;background:var(--accent);color:#fff;font-size:12px;font-weight:700;flex:none}
.step-head strong{font-size:15px}
.step-state{font-style:normal;font-size:12px;padding:1px 8px;border-radius:999px;background:var(--surface);color:var(--muted);border:1px solid var(--border)}
.step-state[data-state="done"]{color:light-dark(#155f39,#8be3b4);border-color:currentColor}
.step-state[data-state="unknown"]{color:light-dark(#8a5a00,#ffcf89)}
.guide-steps p{font-size:14px;color:var(--muted);line-height:1.6;margin:8px 0}
.guide-steps a{display:inline-flex;align-items:center;min-height:40px;font-weight:600;font-size:14px}
.boundary{margin:14px 0 0;line-height:1.6;font-size:14px;color:var(--muted);overflow-wrap:anywhere}
.guide-actions{display:flex;flex-wrap:wrap;align-items:center;gap:10px 16px;margin-top:12px}
.guide-actions a,.guide-actions button{min-height:44px;padding:6px 12px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:var(--accent);font:inherit;cursor:pointer;text-decoration:none;display:inline-flex;align-items:center}
.guide-actions button{color:var(--muted)}
.guide-actions span{font-size:14px;color:var(--muted);overflow-wrap:anywhere}
.guide-actions :focus-visible,.guide-steps :focus-visible,.guide-close:focus-visible,.retry-guide:focus-visible{outline:3px solid var(--accent);outline-offset:2px}
@media(max-width:900px){.guide-steps{grid-template-columns:repeat(2,minmax(0,1fr))}}
@media(max-width:760px){.first-guide{padding:16px}.guide-steps{grid-template-columns:1fr}}
</style>
