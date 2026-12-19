<script setup lang="ts">
import {scan} from './monitor'
import {watch,ref,onUnmounted} from 'vue'
import {useRouter} from 'vue-router'
import {prediction} from '../api/predictions'
import {initReadingPreferences,readingHistoryKey,readingPendingKey} from '../stores/readingPreferences'
import 'element-plus/theme-chalk/dark/css-vars.css'
const props=defineProps<{owner:string}>()
const router=useRouter(),recent=ref<string[]>([]),notice=ref(''),link=ref('')
const cache=readingHistoryKey(props.owner)
initReadingPreferences(props.owner)
let timer:ReturnType<typeof setTimeout>|undefined,alive=true
try{recent.value=JSON.parse(sessionStorage.getItem(cache)||'[]').filter((s:string)=>/^\/market\/(SH|SZ|HK)\d{5,6}$/.test(s))}catch{}
watch(()=>router.currentRoute.value.path,path=>{
 if(!/^\/market\/(SH|SZ|HK)\d{5,6}$/.test(path))return
 recent.value=[path,...recent.value.filter(v=>v!==path)].slice(0,8)
 try{sessionStorage.setItem(cache,JSON.stringify(recent.value))}catch{}
},{immediate:true})
const waiting=new Set<string>()
const trackKey=readingPendingKey(props.owner)
function persist(){
 try{sessionStorage.setItem(trackKey,JSON.stringify([...waiting]))}catch{}
}
try{
 const ids=JSON.parse(sessionStorage.getItem(trackKey)||'[]')
 if(Array.isArray(ids))for(const id of ids.slice(0,20))if(typeof id==='string'&&/^[a-f0-9-]{36}$/i.test(id))waiting.add(id)
}catch{}
if(waiting.size)timer=setTimeout(check,10000)
async function check(){
 if(!alive)return
 for(const id of [...waiting]){
  if(!alive)return
  try{
   const r=await prediction(id)
   if(r.state!=='RUNNING'&&alive){
    waiting.delete(id)
    persist()
    window.dispatchEvent(new CustomEvent('stock:completed',{detail:r}))
    notice.value=r.instrumentId+(r.state==='SUCCEEDED'?' 五日预测已完成':' 预测未完成')
    link.value='/predictions?predictionId='+encodeURIComponent(id)
   }
  }catch{if(alive){waiting.delete(id);persist()}}
 }
 if(alive&&waiting.size)timer=setTimeout(check,15000)
 else timer=undefined
}
function track(e:Event){
 const id=(e as CustomEvent<string>).detail
 if(!/^[a-f0-9-]{36}$/i.test(id))return
 if(waiting.size>=20)return
 waiting.add(id);persist()
 if(!timer)timer=setTimeout(check,10000)
}
window.addEventListener('stock:waiting',track)
const alerts=ref<string[]>([])
function signal(e:Event){
 const {id,date,result}=(e as CustomEvent).detail
 alerts.value=[id+' · '+date+' · '+result,...alerts.value].slice(0,6)
}
let running=false,again=false
async function run(){
 if(running){again=true;return}
 running=true
 try{do{again=false;await scan(props.owner,()=>alive)}while(again&&alive)}finally{running=false}
}
window.addEventListener('stock:signal',signal)
window.addEventListener('stock:scan-now',run)
void run()
const interval=setInterval(run,900000)
onUnmounted(()=>{
 clearInterval(interval)
 window.removeEventListener('stock:signal',signal)
 window.removeEventListener('stock:scan-now',run)
 window.removeEventListener('stock:waiting',track)
 alive=false
 clearTimeout(timer)
})
</script>
<template>
  <Teleport to="body">
    <div v-if="alerts.length||notice" class="reading-toast" role="status" aria-live="polite" data-test="reading-toast">
      <p v-for="a in alerts" :key="a">{{a}}</p>
      <p v-if="notice"><router-link :to="link" @click="notice=''">{{notice}}</router-link></p>
      <button v-if="alerts.length" type="button" @click="alerts=[]">关闭技术提示</button>
      <button v-if="notice" type="button" @click="notice=''">关闭</button>
    </div>
  </Teleport>
</template>
<style>
.reading-toast{position:fixed;right:16px;top:76px;z-index:110;max-width:min(360px,calc(100vw - 32px));padding:10px 14px;border:1px solid var(--border);border-radius:10px;background:var(--surface);box-shadow:0 8px 22px rgba(20,40,80,.18);font-size:13px;color:var(--ink)}
.reading-toast p{margin:0 0 6px;overflow-wrap:anywhere}.reading-toast button{min-height:36px}
.reading-toast a{font-weight:600}
html.dark{color-scheme:dark;--action-bg:#305cc5;--canvas:#101720;--surface:#172231;--background:#101720;--border:#475a73;--muted:#b6c6db;--ink:#e3eaf6;--text:#e3eaf6;--accent:#9ec7ff;--primary:#315ed0;--el-color-primary:#9ec7ff;--el-bg-color:#172231;--el-bg-color-overlay:#202e41;--el-text-color-regular:#dbe7f7;--el-text-color-secondary:#b6c6db;--el-text-color-placeholder:#a8b6ca}
html.dark .el-button--primary:not(.is-link,.is-text,.is-plain){--el-button-bg-color:#305cc5;--el-button-border-color:#527ee0;--el-button-text-color:#fff;--el-button-hover-bg-color:#254ba8;--el-button-hover-text-color:white;--el-button-disabled-bg-color:#374965;--el-button-disabled-text-color:#c2cfe2}
html.dark :is(input,textarea,select,button){color-scheme:dark}
@media(max-width:768px){.reading-toast{top:64px;right:12px;left:12px;max-width:none}}
</style>