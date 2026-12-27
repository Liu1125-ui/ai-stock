<script setup lang="ts">
import {onUnmounted, ref, watch} from 'vue'
import {predictionHistory, type PredictionRecord} from '../../api/predictions'
import {useAuthStore} from '../../stores/auth'
import {fetchStockNames, formatStockName} from '../stockNames'

const props = defineProps<{inboxMode?: boolean}>()
const auth = useAuthStore()
const rows = ref<PredictionRecord[]>([])
const stockNames = ref(new Map<string, string>())
const status = ref<'loading'|'ready'|'error'>('loading')
const labels = {RUNNING: '处理中', SUCCEEDED: '已生成', FAILED: '未完成'}
let generation = 0, nameSeq = 0

async function hydrateNames(items: PredictionRecord[], current: number, owner: string) {
  const ids = [...new Set(items.map(row => row.instrumentId))].filter(id => !stockNames.value.has(id))
  if (!ids.length) return
  const turn = ++nameSeq
  const loaded = await fetchStockNames(ids)
  if (current !== generation || turn !== nameSeq || owner !== auth.profile?.userId || !loaded.size) return
  const next = new Map(stockNames.value)
  for (const [id, name] of loaded) next.set(id, name)
  stockNames.value = next
}

async function load() {
  const owner = auth.profile?.userId
  const current = ++generation
  rows.value = []
  stockNames.value = new Map()
  status.value = owner ? 'loading' : 'ready'
  if (!owner) return
  try {
    const result = await predictionHistory()
    if (current !== generation || owner !== auth.profile?.userId) return
    rows.value = result.items.filter(row=>!row.hidden).slice(0,props.inboxMode?5:3)
    if(props.inboxMode)for(const row of rows.value)if(row.state==='RUNNING')
      window.dispatchEvent(new CustomEvent('stock:waiting',{detail:row.predictionId}))
    status.value = 'ready'
    void hydrateNames(rows.value, current, owner)
  } catch {
    if (current === generation && owner === auth.profile?.userId) status.value = 'error'
  }
}

const dateFormat = new Intl.DateTimeFormat('zh-CN', {timeZone: 'Asia/Shanghai', dateStyle: 'medium'})
function displayDate(value: string) {
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : dateFormat.format(date)
}
watch(() => auth.profile?.userId, load, {immediate: true, flush: 'sync'})
function completed(event:Event){
 const data=(event as CustomEvent<PredictionRecord>).detail
 const item=rows.value.find(r=>r.predictionId===data.predictionId)
 if(item)item.state=data.state
 else if(props.inboxMode)void load()
}
window.addEventListener('stock:completed',completed)
onUnmounted(() => {generation++;nameSeq++;window.removeEventListener('stock:completed',completed)})
</script>

<template>
  <section v-if="auth.profile" class="recent-predictions" aria-labelledby="recent-forecast-heading">
    <header>
      <h2 id="recent-forecast-heading">{{inboxMode?'近期预测记录':'近期预测'}}</h2>
      <div class="head-actions">
        <button v-if="inboxMode" type="button" class="refresh-btn" @click="load">刷新状态</button>
        <router-link to="/predictions">查看全部</router-link>
      </div>
    </header>
    <p v-if="inboxMode" class="hint">最近五条可见预测 · 时间为提交日期。点击股票查看详情，预测记录不计入预警未读数。</p>
    <p v-if="status === 'loading'" class="hint" role="status">正在读取预测记录…</p>
    <p v-else-if="status === 'error'" class="hint" role="status">
      预测记录暂时无法读取 <el-button text @click="load">重试</el-button>
    </p>
    <p v-else-if="!rows.length" class="hint">暂无预测记录。可从上方的股票搜索或自选股进入预测。</p>
    <ul v-else>
      <li v-for="row in rows" :key="row.predictionId">
        <router-link :to="{path:'/predictions', query:{predictionId:row.predictionId}}">
          <strong>{{ formatStockName(row.instrumentId, stockNames) }}</strong> · {{ row.horizon }} 个交易日
        </router-link>
        <span>{{ labels[row.state] }} · {{ displayDate(row.createdAt) }}</span>
      </li>
    </ul>
  </section>
</template>

<style scoped>
.recent-predictions {background:var(--surface,#fff);border:1px solid var(--border);border-radius:14px;padding:20px 24px;margin-top:24px}
header,li {display:flex;align-items:center;justify-content:space-between;gap:4px 16px;flex-wrap:wrap}
.head-actions {display:flex;align-items:center;gap:12px}
.refresh-btn {min-height:32px;padding:4px 10px;border:1px solid var(--border);border-radius:7px;background:var(--surface,#fff);color:var(--ink);font:inherit;font-size:13px;cursor:pointer}
.refresh-btn:hover {border-color:var(--accent);color:var(--accent)}
h2 {font-size:20px;margin:0}
ul {margin:8px 0 0;padding:0;list-style:none}
li + li {border-top:1px solid var(--border)}
a {display:inline-flex;align-items:center;min-height:44px;gap:4px}
li span {font-size:13px;color:var(--muted)}
@media(max-width:620px){.recent-predictions{padding:16px 18px}}
</style>
