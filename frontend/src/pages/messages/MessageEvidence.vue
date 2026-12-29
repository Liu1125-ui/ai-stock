<script setup lang="ts">
import {savedTime} from '../../components/savedTime'
import MessageMailStatus from './MessageMailStatus.vue'
import type {Message} from '../../api/messages'
defineProps<{message:Message}>()
const labels:Record<string,string>={PRICE_ABOVE:'收盘价 >',PRICE_BELOW:'收盘价 <',DAILY_RISE:'日涨幅 >',DAILY_FALL:'日跌幅 >'}
function change(m:Message){const previous=Number(m.previousBackwardClose),current=Number(m.currentBackwardClose);return previous>0&&Number.isFinite(current)&&m.currentBackwardClose!==null?((current-previous)/previous*100).toFixed(4)+'%':'不可计算'}
</script>
<template>
  <div class="evidence">
    <dl class="evidence-facts">
      <div>
        <dt>触发条件</dt>
        <dd>{{ labels[message.condition] || message.condition }} {{ message.threshold }}{{ message.condition.startsWith('PRICE_') ? '元' : '%' }}</dd>
      </div>
      <div>
        <dt>行情日期</dt>
        <dd><time :datetime="message.tradeDate">{{ message.tradeDate }}</time></dd>
      </div>
      <div>
        <dt>{{ message.condition.startsWith('PRICE_') ? '触发收盘价（未复权）' : '复权口径日变化' }}</dt>
        <dd>{{ message.condition.startsWith('PRICE_') ? (message.rawClose === null ? '无数据' : message.rawClose + ' 元') : change(message) }}</dd>
      </div>
    </dl>

    <details>
      <summary>查看固定证据</summary>
      <dl class="evidence-details">
        <dt>未复权收盘价</dt>
        <dd>{{ message.rawClose ?? '无数据' }}</dd>
        <template v-if="message.condition.startsWith('DAILY_')">
          <dt>前一交易日后复权收盘价</dt>
          <dd>{{ message.previousBackwardClose ?? '无数据' }}</dd>
          <dt>当日后复权收盘价</dt>
          <dd>{{ message.currentBackwardClose ?? '无数据' }}</dd>
        </template>
        <dt>来源采集时间</dt>
        <dd><time :datetime="message.capturedAt">{{ savedTime(message.capturedAt) }}</time></dd>
        <dt>定义</dt>
        <dd>{{ message.definition }}</dd>
        <dt>证据ID</dt>
        <dd>{{ message.evidenceId }}</dd>
        <dt>行情版本ID</dt>
        <dd>{{ message.rawVersionId }}</dd>
        <dt>触发记录ID</dt>
        <dd>{{ message.triggerId }}</dd>
        <dt>记录创建时间</dt>
        <dd><time :datetime="message.createdAt">{{ savedTime(message.createdAt) }}</time></dd>
        <dt>首次已读时间</dt>
        <dd><time v-if="message.readAt" :datetime="message.readAt">{{ savedTime(message.readAt) }}</time><template v-else>未读</template></dd>
      </dl>
      <p v-if="!message.condition.startsWith('PRICE_')">仅展示值四舍五入，触发判断使用原始精度。</p>
      <p>该次触发所需数据已核验，记录保留当时的条件与阈值，不表示当前行情仍满足条件。</p>
    </details>
    <MessageMailStatus :message-id="message.id" />
  </div>
</template>

<style scoped>
.evidence { color: var(--muted); font-size: 14px }
.evidence-facts {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 155px), 1fr));
  gap: 12px 16px;
  margin: 0 0 6px;
  padding: 12px;
  border-radius: 8px;
  background: var(--canvas);
}
.evidence-facts dt { font-size: 13px }
.evidence-facts dd { margin-top: 4px; font-weight: 600; font-variant-numeric: tabular-nums }
summary { cursor: pointer; color: var(--accent); min-height: 44px; padding-block: 12px }
summary:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px }
.evidence-details { display: grid; grid-template-columns: minmax(100px, 190px) minmax(0, 1fr); gap: 8px 16px }
dd { margin: 0; color: var(--ink); overflow-wrap: anywhere }
@media (max-width: 600px) {
  .evidence-details { grid-template-columns: 1fr; gap: 4px }
  .evidence-details dd { margin-bottom: 8px }
}
</style>
