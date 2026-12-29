<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { pilotLiveQuote, type LiveQuote, type Summary } from '../../api/market'

const props = defineProps<{ daily?: Summary; compact?: boolean }>()
const fallback = computed(() => {
  const d = props.daily
  return d?.instrumentId === 'HK00700' && d.state === 'AVAILABLE' && d.lastTradeDate && d.close ? d : null
})
const quote = ref<LiveQuote>()
const failed = ref(false)
const labels: Record<LiveQuote['state'], string> = {
  LIVE: '盘中更新',
  WAITING: '等待报价',
  CLOSED: '非交易时段',
  STALE: '报价可能延迟',
  DISCONNECTED: '行情连接中断',
  DISABLED: '盘中报价未启用'
}
const status = computed(() => failed.value ? '暂时无法读取报价' : quote.value ? labels[quote.value.state] : '正在读取报价')
const compactStatus = computed(() => {
  if (quote.value?.price) return failed.value || quote.value.state !== 'LIVE' ? '上次报价' : '盘中更新'
  return fallback.value ? `非实时·${failed.value ? '报价暂不可用' : quote.value ? labels[quote.value.state] : '读取中'}` : status.value
})
const detailTitle = computed(() => {
  if (quote.value?.price) {
    const t = quote.value.quoteTime ? `富途 OpenD · ${formatter.format(new Date(quote.value.quoteTime))}（港时）` : ''
    return [status.value, t, failed.value || quote.value.state !== 'LIVE' ? '上次收到的报价' : ''].filter(Boolean).join(' · ')
  }
  if (fallback.value) {
    return `${fallback.value.lastTradeDate} 未复权收盘价（非实时） · 盘中：${status.value}`
  }
  return status.value
})
const formatter = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Hong_Kong', month: '2-digit', day: '2-digit',
  hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23'
})
let timer: number | undefined
let stopped = false
let pending = false

async function refresh() {
  if (stopped || pending || document.hidden) return
  pending = true
  try {
    const data = await pilotLiveQuote()
    if (!stopped) {
      quote.value = data
      failed.value = false
    }
  } catch {
    if (!stopped) failed.value = true
  } finally {
    pending = false
  }
}

onMounted(() => {
  void refresh()
  timer = window.setInterval(refresh, 5000)
  document.addEventListener('visibilitychange', refresh)
})
onBeforeUnmount(() => {
  stopped = true
  window.clearInterval(timer)
  document.removeEventListener('visibilitychange', refresh)
})
</script>

<template>
  <div v-if="compact" class="live-quote is-compact" aria-label="腾讯控股盘中报价" :title="detailTitle">
    <strong v-if="quote?.price">{{ quote.price }} <span class="hk-unit">港元</span></strong>
    <strong v-else-if="fallback">{{ fallback.close }} <span class="hk-unit">港元</span></strong>
    <span v-else class="live-empty">暂无报价</span>
    <small class="compact-status">{{ compactStatus }}</small>
    <span class="sr-only">{{ detailTitle }}</span>
  </div>
  <div v-else class="live-quote" aria-label="腾讯控股盘中报价">
    <div>
      <strong v-if="quote?.price">{{ quote.price }} 港元</strong>
      <template v-else-if="fallback">
        <strong>{{ fallback.close }} 港元</strong>
        <small>{{ fallback.lastTradeDate }} 未复权收盘价（非实时）</small>
      </template>
      <span v-else>暂无报价</span>
    </div>
    <small>{{ !quote?.price && fallback ? '盘中：' : '' }}{{ status }}</small>
    <small v-if="quote?.quoteTime">富途 OpenD · {{ formatter.format(new Date(quote.quoteTime)) }}（港时）</small>
    <small v-if="quote?.price && (failed || quote.state !== 'LIVE')">上次收到的报价</small>
  </div>
</template>

<style scoped>
.live-quote { display: grid; gap: 4px; min-width: 0; }
.live-quote strong { font-size: 1.25rem; }
.live-quote small { color: var(--muted); }
.live-quote.is-compact { display: flex; flex-direction: column; align-items: flex-end; gap: 1px; line-height: 1.25; }
.live-quote.is-compact strong { display: block; font-size: 15px; line-height: 1.3; font-variant-numeric: tabular-nums; white-space: nowrap; }
.live-quote.is-compact .hk-unit { font-size: 11px; font-weight: 500; color: var(--muted); }
.live-quote.is-compact .live-empty { font-size: 12px; color: var(--muted); white-space: nowrap; }
.live-quote.is-compact .compact-status { font-size: 10.5px; line-height: 1.2; color: var(--muted); white-space: nowrap; max-width: 96px; overflow: hidden; text-overflow: ellipsis; }
.sr-only { position: absolute !important; width: 1px; height: 1px; padding: 0; margin: -1px; overflow: hidden; clip: rect(0, 0, 0, 0); white-space: nowrap; border: 0; }
</style>
