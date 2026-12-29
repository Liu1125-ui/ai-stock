<script setup lang="ts">
import { ref, watch } from 'vue'
import { listStrategyNotices, markStrategyNoticeRead, type StrategyNotice } from '../../api/messages'
import { summaries } from '../../api/market'
import { NOTIFY_STATUS_LABELS } from '../../api/strategies'
import { useAuthStore } from '../../stores/auth'
import { useInboxStore } from '../../stores/inbox'

const auth = useAuthStore()
const inbox = useInboxStore()
const items = ref<StrategyNotice[]>([])
const stockNames = ref<Record<string, string>>({})
const unread = ref(0)
const loading = ref(false)
const error = ref('')
let loadEpoch = 0

function stockLabel(id: string): string {
  const n = stockNames.value[id]
  return n ? `${n}（${id}）` : id
}
async function hydrateNames(list: StrategyNotice[]) {
  const ids = [...new Set(list.map(x => x.instrumentId))].filter(id => !stockNames.value[id] && /^(SH|SZ)[0-9]{6}$/.test(id))
  if (!ids.length) return
  try {
    const qs = await summaries(ids)
    const next = { ...stockNames.value }
    for (const q of qs) {
      const n = q.displayName?.trim()
      if (q.displayNameVerified && n && n !== q.instrumentId) next[q.instrumentId] = n
    }
    stockNames.value = next
  } catch { /* optional */ }
}

function mailStatusText(code: string): string {
  return NOTIFY_STATUS_LABELS[code] ?? '未知状态'
}

async function load() {
  if (!auth.profile) return
  const epoch = ++loadEpoch
  loading.value = true
  error.value = ''
  try {
    const res = await listStrategyNotices(1, 10, false)
    if (epoch !== loadEpoch) return
    items.value = res.items
    void hydrateNames(res.items)
    unread.value = res.unreadCount
  } catch (e) {
    if (epoch !== loadEpoch) return
    error.value = (e as Error).message || '读取策略通知失败'
  } finally {
    if (epoch === loadEpoch) loading.value = false
  }
}

async function read(id: string) {
  const epoch = loadEpoch
  try {
    const updated = await markStrategyNoticeRead(id)
    if (epoch !== loadEpoch) return
    items.value = items.value.map(x => (x.id === id ? updated : x))
    unread.value = Math.max(0, unread.value - 1)
    void inbox.refresh()
  } catch (e) {
    if (epoch !== loadEpoch) return
    error.value = (e as Error).message || '标记已读失败'
  }
}

watch(() => auth.profile?.userId, id => {
  loadEpoch++
  items.value = []
  unread.value = 0
  error.value = ''
  if (id) void load()
}, { immediate: true })
</script>

<template>
  <section id="strategy-notices-section" class="strategy-notices" aria-labelledby="strategy-notices-title" data-test="strategy-notices-section">
    <header class="sn-head">
      <h2 id="strategy-notices-title">策略信号通知<span v-if="unread" class="sn-badge">{{ unread }}</span></h2>
      <div class="sn-actions">
        <button type="button" :disabled="loading" @click="load">刷新</button>
        <router-link to="/strategies">前往策略中心</router-link>
      </div>
    </header>
    <p v-if="error" role="alert" class="sn-err">{{ error }}</p>
    <p v-else-if="!loading && !items.length" class="sn-empty">暂无策略信号通知。启用策略并在收盘后或手动核对触发后会在此展示。</p>
    <ul v-else class="sn-list">
      <li v-for="n in items" :key="n.id" :class="{ unread: !n.readAt }">
        <div class="sn-body">
          <strong>{{ n.title }}</strong>
          <p>{{ n.body }}</p>
          <small>{{ stockLabel(n.instrumentId) }} · {{ n.tradeDate }} · 第 {{ n.strategyVersion }} 版 · 邮件：{{ mailStatusText(n.emailStatus) }}<template v-if="n.emailNote">（{{ n.emailNote }}）</template></small>
        </div>
        <button v-if="!n.readAt" type="button" @click="read(n.id)">标为已读</button>
      </li>
    </ul>
  </section>
</template>

<style scoped>
.strategy-notices { border: 1px solid var(--border); border-radius: 12px; padding: 14px; background: var(--canvas); display: grid; gap: 10px; margin: 12px 0 }
.sn-head { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px }
.sn-head h2 { margin: 0; font-size: 16px; display: inline-flex; align-items: center; gap: 6px }
.sn-badge { padding: 1px 8px; border-radius: 999px; background: var(--action-bg, #315ed0); color: #fff; font-size: 12px }
.sn-actions { display: flex; align-items: center; gap: 10px; font-size: 13px }
.sn-list { list-style: none; margin: 0; padding: 0; display: grid; gap: 8px }
.sn-list li { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px; padding: 10px 12px; border-radius: 10px; border: 1px solid var(--border); background: var(--surface) }
.sn-list li.unread { border-color: var(--accent) }
.sn-body { display: grid; gap: 3px; min-width: 0; overflow-wrap: anywhere }
.sn-body p, .sn-empty, .sn-err { margin: 0; font-size: 13px; color: var(--muted) }
.sn-err { color: light-dark(#b42318, #ff9b9b) }
.sn-body small { font-size: 12px; color: var(--muted) }
button { font: inherit; min-height: 34px; padding: 4px 10px; border: 1px solid var(--border); border-radius: 8px; background: var(--surface); color: var(--ink); cursor: pointer }
</style>
