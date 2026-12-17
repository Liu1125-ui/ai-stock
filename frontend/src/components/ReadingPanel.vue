<script setup lang="ts">
import {ref,onUnmounted} from 'vue'
const bar=ref<HTMLElement>(),open=ref(false),msg=ref('')
function toggle(){
 open.value=!open.value
 bar.value?.parentElement?.classList.toggle('reading-side',open.value)
}
async function copy(){
 const panel=bar.value?.parentElement
 if(!panel)return
 const text=Array.from(panel.querySelectorAll('p,dd,dt,h4')).filter(e=>!e.closest('details:not([open])')&&(e as HTMLElement).offsetHeight).map(e=>e.textContent?.trim()).filter(Boolean).join('\n')
 try{await navigator.clipboard.writeText(text);msg.value='已复制面板文字'}catch{msg.value='请手动选择文字复制'}
}
function escape(e:KeyboardEvent){if(e.key==='Escape'&&open.value)toggle()}
window.addEventListener('keydown',escape)
onUnmounted(()=>window.removeEventListener('keydown',escape))
</script>
<template><div ref="bar" class="reading-bar"><button type="button" :aria-pressed="open" @click="toggle">{{open?'返回原位置':'侧栏阅读'}}</button> <button type="button" @click="copy">复制面板文字</button> <span role="status">{{msg}}</span></div></template>
<style>.reading-bar{margin:8px 0}.reading-bar button{background:transparent;border:1px solid currentColor;border-radius:6px;padding:6px;color:var(--accent);cursor:pointer}
#app .reading-side{position:fixed;inset:0 0 0 auto;width:min(540px,100vw);max-height:100dvh;overflow:auto;background:light-dark(white,#172231);z-index:1500;box-shadow:-10px 0 35px #10254026;padding:18px;box-sizing:border-box;margin:0}.reading-side .reading-bar{position:sticky;top:0;background:inherit;z-index:3}</style>
