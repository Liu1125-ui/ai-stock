<script setup lang="ts">
import {useRouter} from 'vue-router'
import {COMPARE_TRAY_LIMIT,useCompareTray} from '../stores/compareTray'

const router=useRouter()
const tray=useCompareTray()

function startCompare(){
  if(!tray.canCompare.value)return
  void router.push({path:'/comparisons',query:{ids:tray.compareQuery.value}})
}
</script>
<template>
  <aside v-if="tray.count.value>0" class="compare-tray" aria-label="对比暂存篮" data-test="compare-tray">
    <div class="tray-chips">
      <span class="tray-title">对比篮 {{tray.count.value}}/{{COMPARE_TRAY_LIMIT}}</span>
      <span v-for="item in tray.items.value" :key="item.instrumentId" class="tray-chip">
        <span>{{item.name||item.instrumentId}}</span>
        <button type="button" :aria-label="`从对比篮移除 ${item.name||item.instrumentId}`" @click="tray.remove(item.instrumentId)">×</button>
      </span>
    </div>
    <p v-if="tray.notice.value" class="tray-notice" role="status">{{tray.notice.value}}</p>
    <div class="tray-actions">
      <button type="button" class="tray-clear" @click="tray.clear()">清空</button>
      <button type="button" class="tray-go" :disabled="!tray.canCompare.value" data-test="compare-tray-go" @click="startCompare">
        {{tray.canCompare.value?'开始对比':'再选 1 只'}}
      </button>
    </div>
  </aside>
</template>
<style scoped>
.compare-tray{position:fixed;left:50%;bottom:16px;transform:translateX(-50%);z-index:75;display:flex;align-items:center;flex-wrap:wrap;gap:8px 12px;width:min(760px,calc(100vw - 24px));padding:8px 12px;border:1px solid var(--border);border-radius:12px;background:var(--surface);color:var(--ink);box-shadow:0 10px 30px rgba(15,30,60,.22)}
.tray-chips{display:flex;align-items:center;flex-wrap:wrap;gap:6px;flex:1 1 auto;min-width:0}
.tray-title{font-size:13px;font-weight:700;color:var(--accent);white-space:nowrap;margin-right:2px}
.tray-chip{display:inline-flex;align-items:center;gap:4px;padding:2px 4px 2px 9px;border:1px solid var(--border);border-radius:999px;background:var(--canvas);font-size:13px;max-width:180px}
.tray-chip>span{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.tray-chip button{display:inline-grid;place-items:center;width:24px;height:24px;padding:0;border:0;border-radius:50%;background:transparent;color:var(--muted);cursor:pointer;font-size:15px}
.tray-chip button:hover{color:var(--ink);background:var(--border)}
.tray-notice{margin:0;width:100%;font-size:12px;color:light-dark(#8a5300,#ffcf89)}
.tray-actions{display:flex;align-items:center;gap:8px;flex:none}
.tray-clear,.tray-go{min-height:40px;padding:4px 12px;border-radius:8px;font:inherit;font-size:13px;cursor:pointer}
.tray-clear{border:1px solid var(--border);background:transparent;color:var(--muted)}
.tray-go{border:0;background:var(--action-bg,var(--accent));color:#fff;font-weight:600}
.tray-go:disabled{opacity:.5;cursor:not-allowed}
.tray-clear:focus-visible,.tray-go:focus-visible,.tray-chip button:focus-visible{outline:2px solid var(--accent);outline-offset:2px}
@media(max-width:768px){.compare-tray{bottom:64px;width:calc(100vw - 16px);padding:8px 10px}}
</style>
