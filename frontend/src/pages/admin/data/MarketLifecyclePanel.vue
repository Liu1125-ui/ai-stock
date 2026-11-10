<script setup lang="ts">
import {onUnmounted,ref} from 'vue'
import {ApiError} from '../../../api/auth'
import {getLifecycleHistory,getLifecycleStatus,type LifecycleHistory,type LifecycleStatus} from '../../../api/marketVersionLifecycle'
import {time} from './marketDataPresentation'

const props=defineProps<{instrumentId:string;versionId:string}>()
const emit=defineEmits<{accessDenied:[error:unknown]}>()
const status=ref<LifecycleStatus|null>(null)
const history=ref<LifecycleHistory|null>(null)
const busy=ref(false)
const statusError=ref(false)
const historyError=ref(false)
const revoked=ref(false)
let alive=true
onUnmounted(()=>{alive=false})

const useLabels={ENABLED:'允许新任务使用',DRAINING:'等待在途任务完成',DISABLED:'已停用'}
const operationLabels={WAITING:'等待在途任务完成',COMPLETED:'已完成',REJECTED:'已拒绝',SUPERSEDED:'已被后续操作替代'}

function deny(error:unknown) {
  if(!(error instanceof ApiError)||(error.status!==401&&error.status!==403))return false
  revoked.value=true
  status.value=null
  history.value=null
  emit('accessDenied',error)
  return true
}

async function refresh() {
  if(busy.value||revoked.value)return
  busy.value=true
  statusError.value=false
  historyError.value=false
  try {
    const [state,records]=await Promise.allSettled([
      getLifecycleStatus(props.instrumentId,props.versionId),
      getLifecycleHistory(props.instrumentId,props.versionId,null),
    ])
    if(!alive)return
    if(state.status==='rejected'&&deny(state.reason)||records.status==='rejected'&&deny(records.reason))return
    if(state.status==='fulfilled')status.value=state.value
    else statusError.value=true
    if(records.status==='fulfilled')history.value=records.value
    else historyError.value=true
  } finally {
    if(alive)busy.value=false
  }
}

async function nextPage() {
  const cursor=history.value?.nextCursor
  if(busy.value||revoked.value||!cursor)return
  busy.value=true
  historyError.value=false
  try {
    const result=await getLifecycleHistory(props.instrumentId,props.versionId,cursor)
    if(alive)history.value=result
  } catch(error) {
    if(alive&&!deny(error))historyError.value=true
  } finally {
    if(alive)busy.value=false
  }
}
</script>

<template>
  <section class="lifecycle-panel" aria-label="行情版本使用状态" :aria-busy="busy">
    <h3>行情版本使用状态</h3>
    <p>这里显示该版本能否供新任务使用，以及已绑定该版本的在途使用数。</p>
    <button type="button" :disabled="busy||revoked" @click="refresh">查询状态与操作历史</button>
    <p v-if="busy" role="status">正在查询版本使用信息…</p>
    <p v-if="statusError" role="alert">版本状态查询失败。{{status?'仍显示上次查询结果。':''}}</p>
    <dl v-if="status">
      <dt>使用状态</dt><dd>{{useLabels[status.useState]}}</dd>
      <dt>在途使用数</dt><dd>{{status.activeUses}}</dd>
      <dt>当前行情版本</dt><dd>{{status.currentHead?'是':'否'}}</dd>
      <dt>使用状态修订号</dt><dd>{{status.revision}}</dd>
      <dt>版本操作</dt><dd>{{status.actionsReady?'服务已就绪，当前页面仅供查询':'暂未开放'}}</dd>
    </dl>
    <h4>操作历史</h4>
    <p v-if="historyError" role="alert">历史查询失败。{{history?'仍显示已读记录。':''}}</p>
    <template v-if="history">
      <p v-if="!history.items.length">暂无操作记录。</p>
      <ul v-else>
        <li v-for="item in history.items" :key="item.operationId">
          <strong>{{item.action==='DISABLE'?'停用':'恢复使用'}} · {{operationLabels[item.state]}}</strong>
          <p>{{time(item.createdAt)}} · {{item.reason}}</p>
          <p v-if="item.errorCode">原因编号 {{item.errorCode}}</p>
        </li>
      </ul>
      <button v-if="history.nextCursor" type="button" :disabled="busy||revoked" @click="nextPage">查看更早记录</button>
    </template>
  </section>
</template>

<style scoped>
.lifecycle-panel {border:1px solid var(--border);border-radius:8px;padding:16px;margin:16px 0;overflow-wrap:anywhere}
.lifecycle-panel button:focus-visible {outline:3px solid var(--accent);outline-offset:3px}
.lifecycle-panel li {margin-block:12px}
.lifecycle-panel li p {margin-block:4px}
</style>
