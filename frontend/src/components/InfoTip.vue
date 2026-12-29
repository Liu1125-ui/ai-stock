<script setup lang="ts">
import {nextTick,onBeforeUnmount,onMounted,ref,useId} from 'vue'
const props=withDefaults(defineProps<{label?:string;summary?:string;variant?:'popover'|'details';align?:'start'|'end'}>(),{
  label:'口径说明',summary:'口径与风险说明',variant:'popover',align:'start',
})
const open=ref(false),trigger=ref<HTMLButtonElement|null>(null),root=ref<HTMLElement|null>(null)
const id='info-tip-'+useId()
function toggle(){open.value=!open.value}
function close(returnFocus=true){
  open.value=false
  if(returnFocus)void nextTick(()=>trigger.value?.focus())
}
function onKeydown(event:KeyboardEvent){
  if(event.key==='Escape'&&open.value){event.preventDefault();event.stopPropagation();close()}
}
function onDocumentPointer(event:Event){
  if(open.value&&root.value&&!root.value.contains(event.target as Node))close(false)
}
onMounted(()=>document.addEventListener('pointerdown',onDocumentPointer,true))
onBeforeUnmount(()=>document.removeEventListener('pointerdown',onDocumentPointer,true))
</script>
<template>
  <span v-if="props.variant==='popover'" ref="root" class="info-tip" @keydown="onKeydown">
    <button ref="trigger" type="button" class="info-tip-trigger" :aria-label="props.label" :aria-expanded="open" :aria-controls="id" @click="toggle">ⓘ</button>
    <span v-show="open" :id="id" class="info-tip-popover" :class="'align-'+props.align" role="region" :aria-label="props.label">
      <slot/>
      <button type="button" class="info-tip-close" aria-label="关闭说明" @click="close()">×</button>
    </span>
  </span>
  <details v-else class="info-tip-details">
    <summary>{{ props.summary }}</summary>
    <div :id="id" class="info-tip-details-body" role="region" :aria-label="props.summary"><slot/></div>
  </details>
</template>
<style scoped>
.info-tip{position:relative;display:inline-flex;align-items:center;vertical-align:middle}
.info-tip-trigger{display:inline-grid;place-items:center;min-width:44px;min-height:44px;padding:0;border:0;border-radius:50%;background:transparent;color:var(--muted);font-size:16px;line-height:1;cursor:pointer}
.info-tip-trigger:hover,.info-tip-trigger[aria-expanded="true"]{color:var(--accent);background:color-mix(in srgb,var(--accent) 10%,transparent)}
.info-tip-trigger:focus-visible{outline:3px solid var(--accent);outline-offset:2px}
.info-tip-popover{position:absolute;top:calc(100% + 4px);left:0;z-index:30;width:min(360px,calc(100vw - 32px));padding:12px 46px 12px 14px;border:1px solid var(--border);border-radius:10px;background:var(--surface);color:var(--ink);font-size:13px;line-height:1.65;font-weight:400;text-align:left;white-space:normal;box-shadow:0 10px 26px rgba(20,40,80,.18)}
.info-tip-popover.align-end{left:auto;right:0}
.info-tip-close{position:absolute;right:2px;top:2px;min-width:44px;min-height:44px;border:0;background:transparent;color:var(--muted);font-size:18px;cursor:pointer;border-radius:6px}
.info-tip-close:hover{color:var(--ink);background:var(--canvas)}
.info-tip-details{margin:8px 0;font-size:13px;color:var(--muted)}
.info-tip-details summary{cursor:pointer;min-height:44px;align-content:center;color:var(--accent);font-weight:600}
.info-tip-details summary:focus-visible{outline:3px solid var(--accent);outline-offset:2px}
.info-tip-details-body{padding:2px 0 6px;line-height:1.65}
</style>