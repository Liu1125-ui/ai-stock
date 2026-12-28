<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  entryBiasLabel,
  formatQuietHours,
  frequencyLabel,
  horizonLabel,
  styleTemplateLabel,
  type InvestmentPreferenceView,
} from '../../api/investmentPreferences'
import { INDICATOR_LABELS, getStrategyCapabilities, type ValuationCapabilityView } from '../../api/strategies'
import { useAuthStore } from '../../stores/auth'
import { useInvestmentPreferencesStore } from '../../stores/investmentPreferences'
import InvestmentPreferences from '../profile/InvestmentPreferences.vue'
import StrategyManagerPanel from './StrategyManagerPanel.vue'
import StrategySignalsPanel from './StrategySignalsPanel.vue'
import StrategyReviewPanel from './StrategyReviewPanel.vue'

type TabKey = 'overview' | 'manage' | 'signals' | 'review' | 'capabilities'
const TAB_ORDER: TabKey[] = ['overview', 'manage', 'signals', 'review', 'capabilities']
function parseTab(raw: unknown): TabKey {
  const s = typeof raw === 'string' ? raw : ''
  return TAB_ORDER.includes(s as TabKey) ? (s as TabKey) : 'overview'
}

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const store = useInvestmentPreferencesStore()
const tab = ref<TabKey>(parseTab(route.query.tab))
const editingPrefs = ref(false)
const refreshKey = ref(0)
const capabilities = ref<ValuationCapabilityView | null>(null)
const capError = ref('')

const owner = computed(() => auth.profile?.userId || '')
const view = computed(() => (store.owner === owner.value ? store.value : null))
const needsWizard = computed(() => !!view.value && view.value.onboardingState === 'PENDING')

watch(owner, id => {
  editingPrefs.value = false
  capabilities.value = null
  capError.value = ''
  tab.value = parseTab(route.query.tab)
  if (id) {
    void store.ensure(id).catch(() => {})
    void loadCapabilities()
  }
}, { immediate: true, flush: 'sync' })

watch(() => route.query.tab, raw => {
  const next = parseTab(raw)
  if (next !== tab.value) tab.value = next
})

function selectTab(next: TabKey) {
  tab.value = next
  const nextQuery = { ...route.query, tab: next === 'overview' ? undefined : next }
  void router.replace({ query: nextQuery })
}

function onTabKeydown(event: KeyboardEvent, idx: number) {
  let targetIdx = -1
  if (event.key === 'ArrowRight') targetIdx = (idx + 1) % TAB_ORDER.length
  else if (event.key === 'ArrowLeft') targetIdx = (idx - 1 + TAB_ORDER.length) % TAB_ORDER.length
  else if (event.key === 'Home') targetIdx = 0
  else if (event.key === 'End') targetIdx = TAB_ORDER.length - 1
  if (targetIdx < 0) return
  event.preventDefault()
  const next = TAB_ORDER[targetIdx]
  selectTab(next)
  void nextTick(() => {
    document.getElementById(`strategy-tab-${next}`)?.focus()
  })
}

function formatIndicators(list: string[]): string {
  return list.map(code => INDICATOR_LABELS[code] ?? code).join(' · ')
}

async function loadCapabilities() {
  try {
    capabilities.value = await getStrategyCapabilities()
  } catch (e) {
    capError.value = (e as Error).message || '暂未读取估值数据能力状态'
  }
}

function onSaved(_updated: InvestmentPreferenceView) {
  editingPrefs.value = false
}

function onSkipped(_updated: InvestmentPreferenceView) {
  editingPrefs.value = false
}

function onStrategyChanged() {
  refreshKey.value++
}

function retry() {
  if (owner.value) void store.ensure(owner.value, true).catch(() => {})
}
</script>

<template>
  <main class="strategies-page" data-test="strategies-page">
    <div class="strategies-shell">
      <header class="strategies-header">
        <div>
          <p class="eyebrow">交易 · 个性化辅助决策</p>
          <h1>我的投资策略</h1>
          <p class="hint">按你的交易习惯配置风格模板、买卖条件、仓位上限与复盘记录；仅作模拟体验与收盘后辅助观察，不自动下单。</p>
        </div>
        <div v-if="view && !needsWizard" class="header-actions">
          <router-link class="link-btn" to="/profile">个人中心</router-link>
        </div>
      </header>

      <p v-if="!view && store.loading" role="status" class="state-card">正在读取投资策略偏好…</p>
      <div v-else-if="!view && store.error" class="state-card error-card" role="alert">
        <p>{{ store.error }}</p>
        <button type="button" @click="retry">重试读取</button>
      </div>

      <section v-else-if="needsWizard" class="surface-card" data-test="strategies-wizard-card">
        <InvestmentPreferences wizard @saved="onSaved" @skipped="onSkipped" />
      </section>

      <template v-else-if="view">
        <nav class="tab-bar" role="tablist" aria-label="投资策略分区">
          <button
            v-for="(key, idx) in TAB_ORDER"
            :id="'strategy-tab-' + key"
            :key="key"
            type="button"
            role="tab"
            :aria-selected="tab === key"
            :aria-controls="'strategy-panel-' + key"
            :tabindex="tab === key ? 0 : -1"
            :class="{ active: tab === key }"
            :data-test="'tab-' + key"
            @click="selectTab(key)"
            @keydown="onTabKeydown($event, idx)"
          >{{ key === 'overview' ? '偏好与模板' : key === 'manage' ? '策略管理' : key === 'signals' ? '策略信号' : key === 'review' ? '执行与复盘' : '数据能力' }}</button>
        </nav>

        <div v-if="tab === 'overview'" id="strategy-panel-overview" role="tabpanel" aria-labelledby="strategy-tab-overview">
          <section v-if="editingPrefs" class="surface-card" data-test="strategies-wizard-card">
            <div class="edit-back">
              <button type="button" @click="editingPrefs = false">返回偏好概览</button>
            </div>
            <InvestmentPreferences @saved="onSaved" @skipped="onSkipped" />
          </section>
          <section v-else class="surface-card overview-card" data-test="strategies-overview">
            <div class="overview-head">
              <div>
                <h2>当前默认投资偏好</h2>
                <p class="hint small" :title="view.templateVersion">模板：{{ view.templateVersion.replace(/^strategy-template-v(\d+)$/, '策略模板第 $1 版') }} · 第 {{ view.revision }} 版（偏好仅影响新建策略）</p>
              </div>
              <div class="head-right">
                <span class="state-pill">
                  {{ view.onboardingState === 'SKIPPED' ? '使用均衡默认（已跳过向导）' : '已完成初始化' }}
                </span>
                <button type="button" data-test="toggle-edit-preferences" @click="editingPrefs = true">调整投资偏好</button>
              </div>
            </div>
            <dl class="fact-grid">
              <div><dt>投资风格</dt><dd>{{ styleTemplateLabel(view.styleTemplate, view.templates) }}</dd></div>
              <div><dt>投资周期</dt><dd>{{ horizonLabel(view.horizon) }}（{{ view.customHoldDays }} 日 / 复核 {{ view.reviewCycleDays }} 日）</dd></div>
              <div><dt>建仓偏好</dt><dd>{{ entryBiasLabel(view.entryBias) }}（左 {{ view.leftBudgetPct }}% / 右 {{ view.rightBudgetPct }}%）</dd></div>
              <div><dt>单股仓位上限</dt><dd>{{ view.maxSingleStockPct }}%</dd></div>
              <div><dt>关注指标</dt><dd>{{ formatIndicators(view.indicators) }}</dd></div>
              <div><dt>通知设置</dt><dd>{{ frequencyLabel(view.notifyFrequency) }} · 站内{{ view.notifyInApp ? '开' : '关' }} · 邮件{{ view.notifyEmail ? '开' : '关' }} · 免打扰 {{ formatQuietHours(view) }}</dd></div>
            </dl>
            <p class="disclaimer">{{ view.disclaimer }}</p>
            <div class="shortcut-grid">
              <router-link to="/watchlist" class="shortcut-card">
                <strong>自选股与动量观察</strong>
                <span>查看客观动量观察池与持仓转弱观察</span>
              </router-link>
              <router-link to="/simulation" class="shortcut-card">
                <strong>模拟账户与复盘</strong>
                <span>手动提交模拟委托、关联预测并复盘</span>
              </router-link>
              <router-link to="/backtest" class="shortcut-card">
                <strong>策略回测与对比</strong>
                <span>复用历史日线比较不同策略参数表现</span>
              </router-link>
              <router-link to="/alerts" class="shortcut-card">
                <strong>预警规则</strong>
                <span>管理现有价格与技术面预警条件</span>
              </router-link>
            </div>
          </section>
        </div>

        <section v-else-if="tab === 'manage'" id="strategy-panel-manage" role="tabpanel" aria-labelledby="strategy-tab-manage" class="surface-card">
          <StrategyManagerPanel :owner="owner" @changed="onStrategyChanged" />
        </section>

        <section v-else-if="tab === 'signals'" id="strategy-panel-signals" role="tabpanel" aria-labelledby="strategy-tab-signals" class="surface-card">
          <StrategySignalsPanel :owner="owner" :refresh-key="refreshKey" />
        </section>

        <section v-else-if="tab === 'review'" id="strategy-panel-review" role="tabpanel" aria-labelledby="strategy-tab-review" class="surface-card">
          <StrategyReviewPanel :owner="owner" :refresh-key="refreshKey" />
        </section>

        <section v-else-if="tab === 'capabilities'" id="strategy-panel-capabilities" role="tabpanel" aria-labelledby="strategy-tab-capabilities" class="surface-card cap-card" data-test="strategy-capabilities-panel">
          <h2>数据能力与边界披露</h2>
          <p v-if="capError" class="msg-error">{{ capError }}</p>
          <div v-else-if="capabilities" class="cap-box">
            <p><strong>估值止盈（功能 38）状态：</strong><span class="state-pill warn">{{ capabilities.status === 'BLOCKED_BY_DATA' ? '数据受阻 · 暂不开放自动触发' : '暂未开放' }}</span></p>
            <p>{{ capabilities.message }}</p>
            <p><strong>当前已有：</strong>{{ capabilities.availableNow.join('；') }}</p>
            <ul>
              <li v-for="(item, idx) in capabilities.missingDependencies" :key="idx">{{ item }}</li>
            </ul>
          </div>
          <div class="cap-box">
            <p><strong>Transformer 五日预测联动（功能 32）说明：</strong></p>
            <p>仅读取检查时已生成且未过期的五日预测快照，不参与未生成预测的回测前瞻；因既有模型实验尚未证明稳定优于不变价基线，系统将其保留为可选实验参考条件，缺失或过期时自动标为「待数据」而不阻塞其余规则。</p>
          </div>
        </section>
      </template>
    </div>
  </main>
</template>

<style scoped>
.strategies-page { padding: 32px 24px 64px }
.strategies-shell { max-width: 1120px; margin: auto; display: grid; gap: 16px }
.strategies-header { display: flex; flex-wrap: wrap; align-items: flex-end; justify-content: space-between; gap: 12px }
.strategies-header h1 { margin: 4px 0 8px; font-size: clamp(24px, 4vw, 30px) }
.tab-bar { display: flex; flex-wrap: wrap; gap: 6px; padding: 6px; background: var(--surface); border: 1px solid var(--border); border-radius: 12px }
.tab-bar button { flex: 1 1 110px; min-height: 40px; border: 0; border-radius: 8px; background: transparent; color: var(--muted); font: inherit; font-weight: 600; cursor: pointer }
.tab-bar button.active { background: var(--action-bg, #315ed0); color: #fff }
.surface-card, .state-card { background: var(--surface); border: 1px solid var(--border); border-radius: 14px; padding: clamp(16px, 3vw, 24px) }
.edit-back { margin-bottom: 12px }
.error-card p, .msg-error { color: light-dark(#b42318, #ff9b9b); margin: 0 0 10px }
.overview-card, .cap-card { display: grid; gap: 16px }
.overview-head { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 10px }
.head-right { display: flex; flex-wrap: wrap; align-items: center; gap: 8px }
.overview-head h2, .cap-card h2 { margin: 0 0 4px; font-size: 19px }
.state-pill { padding: 4px 12px; border-radius: 999px; font-size: 12px; font-weight: 600; background: light-dark(#e9effb, #22334b); color: var(--accent) }
.state-pill.warn { background: light-dark(#fff3db, #3f2f12); color: light-dark(#9a6100, #ffd480) }
.fact-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(220px, 1fr)); gap: 12px; margin: 0 }
.fact-grid div { padding: 10px 12px; border-radius: 10px; background: var(--canvas) }
.fact-grid dt { font-size: 12px; color: var(--muted) }
.fact-grid dd { margin: 4px 0 0; font-size: 14px; font-weight: 600; overflow-wrap: anywhere }
.disclaimer { margin: 0; font-size: 12px; color: var(--muted) }
.shortcut-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(200px, 1fr)); gap: 10px }
.shortcut-card { border: 1px solid var(--border); border-radius: 10px; padding: 12px 14px; background: var(--canvas); display: grid; gap: 4px; color: var(--ink) }
.shortcut-card:hover { border-color: var(--accent) }
.shortcut-card strong { font-size: 15px; color: var(--accent) }
.shortcut-card span { font-size: 13px; color: var(--muted) }
.cap-box { padding: 12px 14px; border-radius: 10px; background: var(--canvas); display: grid; gap: 6px; font-size: 14px }
.cap-box p { margin: 0; line-height: 1.6 }
.cap-box ul { margin: 0; padding-left: 18px; color: var(--muted) }
button, .link-btn { display: inline-flex; align-items: center; min-height: 40px; padding: 6px 14px; border: 1px solid var(--border); border-radius: 8px; background: var(--surface); color: var(--ink); font: inherit; cursor: pointer }
button:focus-visible, .link-btn:focus-visible, .shortcut-card:focus-visible { outline: 3px solid var(--accent); outline-offset: 2px }
@media (max-width: 720px) { .strategies-page { padding: 18px 12px 76px } }
</style>
