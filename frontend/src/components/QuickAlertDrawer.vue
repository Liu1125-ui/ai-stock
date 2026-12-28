<script setup lang="ts">
import {computed,nextTick,onMounted,onUnmounted,ref,watch} from 'vue'
import {useRouter} from 'vue-router'
import {useAuthStore} from '../stores/auth'
import {createAlert,type AlertCondition,type AlertRule} from '../api/alerts'
import {formatDecimal} from './market/format'
import {QUICK_ALERT_EVENT,type QuickAlertDetail} from './quickActions'

const auth=useAuthStore(),router=useRouter()
const open=ref(false),detail=ref<QuickAlertDetail|null>(null)
const condition=ref<AlertCondition>('PRICE_BELOW'),threshold=ref(''),submitting=ref(false)
const error=ref(''),created=ref<AlertRule|null>(null)
const previousFocus=ref<HTMLElement|null>(null),firstInput=ref<HTMLSelectElement|null>(null)
let attemptKey='',lastFingerprint=''

const options:{value:AlertCondition;label:string}[]=[
  {value:'PRICE_ABOVE',label:'收盘价 > 阈值（元）'},
  {value:'PRICE_BELOW',label:'收盘价 < 阈值（元）'},
  {value:'DAILY_RISE',label:'日涨幅 > 阈值（%）'},
  {value:'DAILY_FALL',label:'日跌幅 > 阈值（%）'},
]

/** 使用 BigInt 按整数缩放计算阈值价（分），避免浮点精度误差。 */
function scalePriceYuan(raw:string|null|undefined,basisPoints:number):string|null{
  if(!raw||!/^\d+(\.\d+)?$/.test(raw.trim()))return null
  const [whole,frac='']=raw.trim().split('.')
  const scaled=BigInt(whole)*1000000n+BigInt((frac+'000000').slice(0,6))
  if(scaled<=0n)return null
  const product=scaled*BigInt(basisPoints)
  // scaled 为 1e-6 元，basisPoints 为 1e-4 比例，目标保留 2 位小数即除以 1e8。
  const divisor=100000000n
  const cents=(product+divisor/2n)/divisor
  if(cents<=0n)return null
  const digits=cents.toString().padStart(3,'0')
  return digits.slice(0,-2)+'.'+digits.slice(-2)
}

interface Preset{key:string;label:string;condition:AlertCondition;threshold:string}
const presets=computed<Preset[]>(()=>{
  const list:Preset[]=[]
  const close=detail.value?.close
  if(close){
    const p5=scalePriceYuan(close,10500),p10=scalePriceYuan(close,11000)
    const m5=scalePriceYuan(close,9500),m10=scalePriceYuan(close,9000)
    if(p5)list.push({key:'p5',label:`收盘 +5%（${p5}）`,condition:'PRICE_ABOVE',threshold:p5})
    if(p10)list.push({key:'p10',label:`收盘 +10%（${p10}）`,condition:'PRICE_ABOVE',threshold:p10})
    if(m5)list.push({key:'m5',label:`收盘 -5%（${m5}）`,condition:'PRICE_BELOW',threshold:m5})
    if(m10)list.push({key:'m10',label:`收盘 -10%（${m10}）`,condition:'PRICE_BELOW',threshold:m10})
  }
  const ma20=detail.value?.ma20?formatDecimal(detail.value.ma20,2):null
  if(ma20&&/^\d+\.\d{2}$/.test(ma20)&&Number(ma20)>0){
    list.push({key:'ma20-up',label:`突破 MA20（${ma20}）`,condition:'PRICE_ABOVE',threshold:ma20})
    list.push({key:'ma20-dn',label:`跌破 MA20（${ma20}）`,condition:'PRICE_BELOW',threshold:ma20})
  }
  const cost=detail.value?.cost
  if(cost){
    const tp=scalePriceYuan(cost,11500),sl=scalePriceYuan(cost,9200)
    if(tp)list.push({key:'cost-tp',label:`成本 +15%（${tp}）`,condition:'PRICE_ABOVE',threshold:tp})
    if(sl)list.push({key:'cost-sl',label:`成本 -8%（${sl}）`,condition:'PRICE_BELOW',threshold:sl})
  }
  list.push({key:'day-up',label:'日涨幅 > 5%',condition:'DAILY_RISE',threshold:'5'})
  list.push({key:'day-dn',label:'日跌幅 > 5%',condition:'DAILY_FALL',threshold:'5'})
  return list
})

function applyPreset(preset:Preset){
  condition.value=preset.condition
  threshold.value=preset.threshold
  error.value=''
}

function handleOpen(event:Event){
  if(!auth.profile)return
  const payload=(event as CustomEvent<QuickAlertDetail>).detail
  if(!payload||!/^(SH|SZ)[0-9]{6}$/.test(payload.instrumentId.toUpperCase()))return
  previousFocus.value=document.activeElement instanceof HTMLElement?document.activeElement:null
  detail.value={...payload,instrumentId:payload.instrumentId.toUpperCase()}
  condition.value='PRICE_BELOW'
  threshold.value=scalePriceYuan(payload.close,9500)||''
  error.value=''
  created.value=null
  attemptKey=''
  lastFingerprint=''
  open.value=true
  void nextTick(()=>firstInput.value?.focus())
}

function close(restore=true){
  if(!open.value)return
  open.value=false
  if(restore)void nextTick(()=>previousFocus.value?.focus())
}

function onKeydown(event:KeyboardEvent){
  if(event.key==='Escape'&&open.value){event.preventDefault();event.stopPropagation();close()}
}

async function submit(){
  if(!detail.value||submitting.value)return
  const raw=threshold.value.trim()
  if(!/^\d+(\.\d{1,2})?$/.test(raw)||!/[1-9]/.test(raw)){error.value='阈值须为大于 0 的数字，最多两位小数。';return}
  if((condition.value==='DAILY_RISE'||condition.value==='DAILY_FALL')&&BigInt(raw.split('.')[0])>100n){
    error.value='日涨跌幅阈值不能超过 100%。';return
  }
  const fp=`${detail.value.instrumentId}|${condition.value}|${raw}`
  if(fp!==lastFingerprint){attemptKey=crypto.randomUUID();lastFingerprint=fp}
  submitting.value=true;error.value=''
  try{
    created.value=await createAlert({requestId:attemptKey,instrumentId:detail.value.instrumentId,condition:condition.value,threshold:raw})
    attemptKey='';lastFingerprint=''
  }catch(e){
    error.value=(e as Error).message||'创建预警失败，请稍后重试。'
  }finally{
    submitting.value=false
  }
}

function goAlerts(){
  const id=detail.value?.instrumentId
  close(false)
  void router.push(id?{path:'/alerts',query:{instrumentId:id}}:'/alerts')
}

watch(()=>auth.profile?.userId,()=>{if(open.value)close(false);detail.value=null;created.value=null})
onMounted(()=>{
  window.addEventListener(QUICK_ALERT_EVENT,handleOpen)
  window.addEventListener('keydown',onKeydown)
})
onUnmounted(()=>{
  window.removeEventListener(QUICK_ALERT_EVENT,handleOpen)
  window.removeEventListener('keydown',onKeydown)
})
</script>
<template>
  <Teleport to="body">
    <div v-if="open&&detail" class="drawer-backdrop" data-test="quick-alert-drawer" @mousedown.self="close()">
      <section class="drawer-panel" role="dialog" aria-modal="true" aria-labelledby="quick-alert-title">
        <header class="drawer-head">
          <div>
            <p class="eyebrow">快捷设预警</p>
            <h2 id="quick-alert-title">{{detail.name||detail.instrumentId}} <small>{{detail.instrumentId}}</small></h2>
          </div>
          <button type="button" class="drawer-close" aria-label="关闭预警抽屉" @click="close()">×</button>
        </header>
        <p class="drawer-hint">预警按收盘行情规则触发并生成站内提醒，不会自动交易；提交后不丢失原页面位置。</p>
        <div v-if="created" class="drawer-success" role="status">
          <p><strong>已创建预警规则</strong> · {{created.instrumentId}}（{{options.find(o=>o.value===created!.condition)?.label||created.condition}} {{created.threshold}}）</p>
          <p class="small">生效交易日：{{created.effectiveAfterTradeDate}} 之后；当前评估状态：{{created.evaluationAvailability==='ENABLED'?'已启用':'待启用'}}。</p>
          <div class="drawer-actions">
            <button type="button" @click="created=null">再建一条</button>
            <button type="button" class="primary" @click="goAlerts">管理全部预警</button>
          </div>
        </div>
        <form v-else class="drawer-form" @submit.prevent="submit">
          <div class="preset-group" role="group" aria-label="快捷阈值预设">
            <button v-for="preset in presets" :key="preset.key" type="button" class="preset-btn" @click="applyPreset(preset)">{{preset.label}}</button>
          </div>
          <label>触发条件
            <select ref="firstInput" v-model="condition">
              <option v-for="opt in options" :key="opt.value" :value="opt.value">{{opt.label}}</option>
            </select>
          </label>
          <label>阈值
            <input v-model="threshold" type="text" inputmode="decimal" placeholder="例如 24.50"/>
          </label>
          <p v-if="error" class="drawer-error" role="alert">{{error}}</p>
          <div class="drawer-actions">
            <button type="button" @click="close()">取消</button>
            <button type="submit" class="primary" :disabled="submitting">{{submitting?'提交中…':'保存预警规则'}}</button>
          </div>
        </form>
      </section>
    </div>
  </Teleport>
</template>
<style scoped>
.drawer-backdrop{position:fixed;inset:0;z-index:130;display:flex;justify-content:flex-end;background:rgba(10,20,35,.4)}
.drawer-panel{width:min(440px,100vw);height:100%;overflow:auto;padding:20px;background:var(--surface);color:var(--ink);border-left:1px solid var(--border);box-shadow:-12px 0 32px rgba(10,25,50,.22);display:flex;flex-direction:column;gap:14px}
.drawer-head{display:flex;align-items:flex-start;justify-content:space-between;gap:12px}
.drawer-head h2{margin:2px 0 0;font-size:20px;overflow-wrap:anywhere}
.drawer-head small{font-size:13px;font-weight:400;color:var(--muted)}
.drawer-close{min-width:44px;min-height:44px;border:1px solid var(--border);border-radius:8px;background:transparent;color:var(--ink);font-size:20px;cursor:pointer}
.drawer-hint,.small{margin:0;font-size:13px;color:var(--muted);line-height:1.6}
.preset-group{display:flex;flex-wrap:wrap;gap:6px}
.preset-btn{min-height:36px;padding:4px 9px;border:1px solid var(--border);border-radius:999px;background:var(--canvas);color:var(--ink);font:inherit;font-size:12px;cursor:pointer}
.preset-btn:hover{border-color:var(--accent);color:var(--accent)}
.drawer-form{display:grid;gap:14px}
.drawer-form label{display:grid;gap:6px;font-size:14px;font-weight:600}
.drawer-form select,.drawer-form input{min-height:44px;padding:6px 10px;border:1px solid var(--border);border-radius:8px;background:var(--canvas);color:var(--ink);font:inherit}
.drawer-error{margin:0;color:light-dark(#b42318,#ffb4ab);font-size:13px}
.drawer-success{padding:12px;border:1px solid var(--border);border-radius:10px;background:color-mix(in srgb,var(--accent) 8%,var(--surface));display:grid;gap:8px}
.drawer-success p{margin:0;font-size:14px}
.drawer-actions{display:flex;justify-content:flex-end;gap:10px;flex-wrap:wrap}
.drawer-actions button{min-height:44px;padding:6px 16px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:var(--ink);font:inherit;cursor:pointer}
.drawer-actions button.primary{border:0;background:var(--action-bg,var(--accent));color:#fff;font-weight:600}
.drawer-actions button:disabled{opacity:.55;cursor:not-allowed}
</style>
