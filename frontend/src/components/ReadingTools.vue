<script setup lang="ts">
import {scan} from './monitor'
import {watch,ref,onUnmounted} from 'vue'
import {useRouter} from 'vue-router'
import {prediction} from '../api/predictions'
import 'element-plus/theme-chalk/dark/css-vars.css'
const props=defineProps<{owner:string}>()
const router=useRouter(),recent=ref<string[]>([]),night=ref(false),notice=ref(''),link=ref('')
const cache='stock:reading:'+props.owner
let timer:ReturnType<typeof setTimeout>|undefined,alive=true
try{recent.value=JSON.parse(sessionStorage.getItem(cache)||'[]').filter((s:string)=>/^\/market\/(SH|SZ|HK)\d{5,6}$/.test(s));night.value=localStorage.getItem(cache+':dark')==='true'}catch{}
watch(night,v=>{
 document.documentElement.classList.toggle('dark',v)
 try{localStorage.setItem(cache+':dark',String(v))}catch{}
},{immediate:true})
watch(()=>router.currentRoute.value.path,path=>{
 if(!/^\/market\/(SH|SZ|HK)\d{5,6}$/.test(path))return
 recent.value=[path,...recent.value.filter(v=>v!==path)].slice(0,6)
 try{sessionStorage.setItem(cache,JSON.stringify(recent.value))}catch{}
},{immediate:true})
const waiting=new Set<string>()
const trackKey=cache+':pending'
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
onUnmounted(()=>{clearInterval(interval);window.removeEventListener('stock:signal',signal);window.removeEventListener('stock:scan-now',run)})
onUnmounted(()=>{alive=false;clearTimeout(timer);window.removeEventListener('stock:waiting',track);document.documentElement.classList.remove('dark')})
</script>
<template><div class="reading"><details><summary>使用指南与最近浏览</summary>
<p>搜索股票 → 查看已发布日线 → 加入自选 → 检查五日预测条件。预测完成后，在预测记录中按目标交易日查看实际行情。AI 解读需主动提交。</p>
<p>日线展示收盘行情。预测原点是本次使用的最后一个行情日。实际数据尚未发布时，验证结果会等待更新。</p>
最近浏览（本标签页） <router-link v-for="path in recent" :key="path" :to="path">{{path.split('/').pop()}} </router-link>
<span v-if="!recent.length">暂无记录</span></details>
<label><input type="checkbox" v-model="night"/>深色模式</label>
<div v-if="alerts.length" role="status"><p v-for="a in alerts" :key="a">{{a}}</p><button @click="alerts=[]">关闭技术提示</button></div>
<span role="status" v-if="notice"><router-link :to="link" @click="notice=''">{{notice}}</router-link> <button @click="notice=''">关闭</button></span></div></template>
<style>
.reading{display:flex;flex-wrap:wrap;align-items:baseline;gap:14px;max-width:1180px;margin:10px auto;padding:0 20px;font-size:14px}.reading summary{cursor:pointer;color:var(--accent)}
html.dark{color-scheme:dark;--action-bg:#305cc5;--canvas:#101720;--surface:#172231;--background:#101720;--border:#475a73;--muted:#b6c6db;--ink:#e3eaf6;--text:#e3eaf6;--accent:#9ec7ff;--primary:#315ed0;--el-color-primary:#9ec7ff;--el-bg-color:#172231;--el-bg-color-overlay:#202e41;--el-text-color-regular:#dbe7f7;--el-text-color-secondary:#b6c6db;--el-text-color-placeholder:#a8b6ca}
html.dark .el-button--primary:not(.is-link,.is-text,.is-plain){--el-button-bg-color:#305cc5;--el-button-border-color:#527ee0;--el-button-text-color:#fff;--el-button-hover-bg-color:#254ba8;--el-button-hover-text-color:white;--el-button-disabled-bg-color:#374965;--el-button-disabled-text-color:#c2cfe2}
html.dark :is(input,textarea,select,button){color-scheme:dark}
</style>
