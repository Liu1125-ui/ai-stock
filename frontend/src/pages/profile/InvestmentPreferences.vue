<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ApiError } from '../../api/auth'
import { getPreferences as getGlobalAlertPreferences, type NotificationPreference } from '../../api/alerts'
import {
  ENTRY_BIAS_OPTIONS,
  HORIZON_OPTIONS,
  NOTIFY_FREQUENCY_OPTIONS,
  cloneDraft,
  diffPreferenceDraft,
  entryBiasLabel,
  formatQuietHours,
  frequencyLabel,
  horizonLabel,
  styleTemplateLabel,
  validatePreferenceDraft,
  type EntryBias,
  type IndicatorCode,
  type InvestmentHorizon,
  type InvestmentPreferenceView,
  type PreferenceDiffRow,
  type PreferenceDraft,
  type StyleTemplate,
  type StyleTemplateCode,
} from '../../api/investmentPreferences'
import { useAuthStore } from '../../stores/auth'
import { useInvestmentPreferencesStore } from '../../stores/investmentPreferences'

const props = withDefaults(defineProps<{
  wizard?: boolean
  showSecurityAnchor?: boolean
}>(), {
  wizard: false,
  showSecurityAnchor: false,
})

const emit = defineEmits<{
  saved: [view: InvestmentPreferenceView]
  skipped: [view: InvestmentPreferenceView]
}>()

const auth = useAuthStore()
const store = useInvestmentPreferencesStore()

const owner = computed(() => auth.profile?.userId || '')
const serverView = computed(() => store.value)
const loaded = computed(() => !!serverView.value && store.owner === owner.value)

const draft = reactive<PreferenceDraft>({
  styleTemplate: 'BALANCED',
  horizon: 'SWING',
  customHoldDays: 20,
  reviewCycleDays: 10,
  entryBias: 'HYBRID',
  leftBudgetPct: 40,
  rightBudgetPct: 60,
  maxSingleStockPct: 25,
  indicators: ['MA', 'MACD', 'RSI', 'VOLUME', 'PREDICTION_5D'],
  notifyInApp: true,
  notifyEmail: false,
  dailyDigest: true,
  quietHoursEnabled: false,
  quietStartHour: 22,
  quietEndHour: 8,
  notifyFrequency: 'DAILY',
  defaultBuyRules: {
    tranchePcts: [40, 30, 20, 10],
    minIntervalDays: 3,
    useTrendConfirm: true,
    usePullback: true,
    predictionOptional: true,
  },
  defaultSellRules: {
    takeProfitPct: 20,
    trailingDrawdownPct: 8,
    stopLossPct: 8,
    maxHoldDays: 20,
    techSellEnabled: true,
  },
})

const trancheText = ref('40,30,20,10')
const busy = ref(false)
const statusMessage = ref('')
const errorMessage = ref('')
const conflictNotice = ref(false)
const globalNotify = ref<NotificationPreference | null>(null)
const globalNotifyError = ref('')
const previewTemplate = ref<StyleTemplate | null>(null)
const previewMode = ref<'apply' | 'reset'>('apply')
const previewDiff = computed<PreferenceDiffRow[]>(() => {
  if (!previewTemplate.value) return []
  return diffPreferenceDraft(draft, previewTemplate.value.defaults, serverView.value?.templates)
})

let accountEpoch = 0

const templates = computed(() => serverView.value?.templates || [])
const indicatorCatalog = computed(() => serverView.value?.indicatorCatalog || [])
const emailVerified = computed(() => serverView.value?.emailVerified ?? false)
const hybridBudgetSum = computed(() => Number(draft.leftBudgetPct) + Number(draft.rightBudgetPct))
const securityHref = computed(() => props.showSecurityAnchor ? '#security-title' : '/profile#security-title')

const currentTemplateMeta = computed(() => templates.value.find(t => t.code === draft.styleTemplate) || null)

function applyFromView(view: InvestmentPreferenceView) {
  const next = cloneDraft(view)
  Object.assign(draft, next)
  trancheText.value = next.defaultBuyRules.tranchePcts.join(',')
}

async function loadAll(userId: string, force = false) {
  const epoch = accountEpoch
  conflictNotice.value = false
  try {
    const view = await store.ensure(userId, force)
    if (epoch !== accountEpoch || !view) return
    applyFromView(view)
  } catch {
    // Store error is rendered cleanly with retry button.
  }
  if (epoch !== accountEpoch) return
  globalNotifyError.value = ''
  try {
    const pref = await getGlobalAlertPreferences()
    if (epoch !== accountEpoch) return
    globalNotify.value = pref
  } catch {
    if (epoch !== accountEpoch) return
    globalNotify.value = null
    globalNotifyError.value = '暂未读取到全局邮件授权状态，已按本人账号邮箱验证状态校验。'
  }
}

watch(owner, id => {
  accountEpoch++
  statusMessage.value = ''
  errorMessage.value = ''
  conflictNotice.value = false
  previewTemplate.value = null
  globalNotify.value = null
  globalNotifyError.value = ''
  if (!id) {
    store.forget()
    return
  }
  void loadAll(id)
}, { immediate: true, flush: 'sync' })

function selectHorizon(next: InvestmentHorizon) {
  draft.horizon = next
  const option = HORIZON_OPTIONS.find(o => o.value === next)
  if (option && next !== 'CUSTOM') {
    draft.customHoldDays = option.holdDays
    draft.reviewCycleDays = option.reviewDays
    draft.defaultSellRules.maxHoldDays = option.holdDays
  }
}

function selectEntryBias(next: EntryBias) {
  draft.entryBias = next
  if (next === 'LEFT') {
    draft.leftBudgetPct = 100
    draft.rightBudgetPct = 0
  } else if (next === 'RIGHT') {
    draft.leftBudgetPct = 0
    draft.rightBudgetPct = 100
  } else if (draft.leftBudgetPct + draft.rightBudgetPct === 0 || draft.leftBudgetPct === 0 || draft.rightBudgetPct === 0) {
    draft.leftBudgetPct = 40
    draft.rightBudgetPct = 60
  }
}

function toggleIndicator(code: IndicatorCode, checked: boolean) {
  if (checked && !draft.indicators.includes(code)) {
    draft.indicators = [...draft.indicators, code]
  } else if (!checked) {
    draft.indicators = draft.indicators.filter(item => item !== code)
  }
}

function parseTranches(): number[] | null {
  const parts = trancheText.value
    .split(/[,，\s]+/)
    .map(s => s.trim())
    .filter(Boolean)
  if (parts.length === 0 || parts.length > 6) return null
  const nums = parts.map(p => Number(p))
  if (nums.some(n => !Number.isInteger(n) || n < 1 || n > 100)) return null
  return nums
}

function openTemplatePreview(template: StyleTemplate, mode: 'apply' | 'reset') {
  previewMode.value = mode
  previewTemplate.value = template
  errorMessage.value = ''
  statusMessage.value = ''
}

function cancelPreview() {
  previewTemplate.value = null
}

async function confirmPreview() {
  const tpl = previewTemplate.value
  if (!tpl) return
  if (previewMode.value === 'apply') {
    const next = cloneDraft(tpl.defaults)
    if (!emailVerified.value) next.notifyEmail = false
    Object.assign(draft, next)
    trancheText.value = next.defaultBuyRules.tranchePcts.join(',')
    previewTemplate.value = null
    statusMessage.value = `已将「${tpl.label}」模板预填到草稿，点击保存后生效`
    return
  }
  await restoreTemplate(tpl.code)
}

async function restoreTemplate(code: StyleTemplateCode) {
  if (busy.value || !owner.value || !serverView.value) return
  const epoch = accountEpoch
  busy.value = true
  errorMessage.value = ''
  statusMessage.value = ''
  conflictNotice.value = false
  try {
    const saved = await store.reset(code, serverView.value.revision, owner.value)
    if (epoch !== accountEpoch) return
    applyFromView(saved)
    previewTemplate.value = null
    statusMessage.value = `已恢复「${styleTemplateLabel(code, saved.templates)}」默认偏好（仅影响新建策略）`
    emit('saved', saved)
  } catch (cause) {
    if (epoch !== accountEpoch) return
    handleSaveError(cause)
  } finally {
    if (epoch === accountEpoch) busy.value = false
  }
}

async function save() {
  if (busy.value || !owner.value || !serverView.value) return
  const epoch = accountEpoch
  errorMessage.value = ''
  statusMessage.value = ''
  conflictNotice.value = false

  const parsedTranches = parseTranches()
  if (!parsedTranches) {
    errorMessage.value = '默认分批建仓比例需为 1 至 6 个 1–100 的整数，用逗号分隔'
    return
  }
  draft.defaultBuyRules.tranchePcts = parsedTranches

  const clientError = validatePreferenceDraft(draft, emailVerified.value)
  if (clientError) {
    errorMessage.value = clientError
    return
  }

  busy.value = true
  try {
    const payload = {
      ...cloneDraft(draft),
      revision: serverView.value.revision,
    }
    const saved = await store.save(payload, owner.value)
    if (epoch !== accountEpoch) return
    applyFromView(saved)
    statusMessage.value = props.wizard
      ? '投资偏好已保存，后续新建策略将默认沿用此设置。'
      : '投资偏好已保存（仅影响新建策略，不影响已有运行中策略）。'
    emit('saved', saved)
  } catch (cause) {
    if (epoch !== accountEpoch) return
    handleSaveError(cause)
  } finally {
    if (epoch === accountEpoch) busy.value = false
  }
}

async function skipWizard() {
  if (busy.value || !owner.value) return
  const epoch = accountEpoch
  busy.value = true
  errorMessage.value = ''
  statusMessage.value = ''
  try {
    const updated = await store.skip(owner.value)
    if (epoch !== accountEpoch) return
    applyFromView(updated)
    emit('skipped', updated)
  } catch (cause) {
    if (epoch !== accountEpoch) return
    handleSaveError(cause)
  } finally {
    if (epoch === accountEpoch) busy.value = false
  }
}

function handleSaveError(cause: unknown) {
  if (cause instanceof ApiError && cause.code === 'REVISION_CONFLICT') {
    conflictNotice.value = true
    errorMessage.value = '投资偏好已在其他窗口更新，当前草稿已保留。请先查看或加载最新设置后再保存。'
    return
  }
  errorMessage.value = (cause as Error).message || '投资偏好保存失败，请稍后重试'
}

async function reloadLatest() {
  if (!owner.value || store.loading) return
  errorMessage.value = ''
  statusMessage.value = ''
  conflictNotice.value = false
  await loadAll(owner.value, true)
}

function onEmailToggle(event: Event) {
  const checked = (event.target as HTMLInputElement).checked
  if (checked && !emailVerified.value) {
    draft.notifyEmail = false
    errorMessage.value = '邮箱尚未验证，请先前往个人中心「账号安全」完成验证后再开启邮件提醒'
    return
  }
  draft.notifyEmail = checked
  if (!checked) {
    statusMessage.value = '已关闭策略邮件提醒，保存后将停止发送新的策略邮件（站内信不受影响）。'
  }
}
</script>

<template>
  <section class="investment-preferences" data-test="investment-preferences" aria-labelledby="investment-pref-title">
    <div class="pref-head">
      <div>
        <p v-if="wizard" class="eyebrow">首次设置向导 · 01—05</p>
        <h2 id="investment-pref-title">{{ wizard ? '初始化你的投资偏好' : '投资偏好与策略模板' }}</h2>
        <p class="hint small">偏好仅用于模拟体验和新建策略时预填参数；修改不会自动改动已有运行中策略，也不会认定你适合某种投资方式。</p>
      </div>
      <span v-if="loaded && serverView" class="version-pill" data-test="template-version" :title="serverView.templateVersion">{{ serverView.templateVersion.replace(/^strategy-template-v(\d+)$/, '策略模板第 $1 版') }} · 第 {{ serverView.revision }} 版</span>
    </div>

    <p v-if="!loaded && store.loading" role="status">正在读取投资偏好…</p>
    <div v-else-if="!loaded && store.error" class="load-error">
      <p role="alert">{{ store.error }}</p>
      <button type="button" data-test="investment-pref-retry" @click="reloadLatest">重新读取投资偏好</button>
    </div>

    <template v-else-if="loaded && serverView">
      <div class="summary-strip" data-test="investment-pref-summary">
        <span>风格：<strong>{{ styleTemplateLabel(draft.styleTemplate, templates) }}</strong></span>
        <span>周期：<strong>{{ horizonLabel(draft.horizon) }}</strong>（{{ draft.customHoldDays }}日 / 复核{{ draft.reviewCycleDays }}日）</span>
        <span>建仓：<strong>{{ entryBiasLabel(draft.entryBias) }}</strong></span>
        <span>提醒：<strong>{{ frequencyLabel(draft.notifyFrequency) }}</strong> · 免打扰 {{ formatQuietHours(draft) }}</span>
      </div>

      <!-- 01 投资风格与模板 -->
      <fieldset class="pref-section" :disabled="busy">
        <legend>1. 投资风格模板</legend>
        <div class="template-grid">
          <div
            v-for="tpl in templates"
            :key="tpl.code"
            class="template-card"
            :class="{ selected: draft.styleTemplate === tpl.code }"
            :data-test="'template-card-' + tpl.code"
          >
            <div class="template-card-head">
              <strong>{{ tpl.label }}</strong>
              <span v-if="draft.styleTemplate === tpl.code" class="selected-tag">当前草稿</span>
            </div>
            <p class="tpl-desc">{{ tpl.description }}</p>
            <p class="tpl-meta"><span>买入：</span>{{ tpl.buySummary }}</p>
            <p class="tpl-meta"><span>卖出：</span>{{ tpl.sellSummary }}</p>
            <div class="tpl-actions">
              <button
                type="button"
                class="mini-btn"
                :data-test="'preview-template-' + tpl.code"
                @click="openTemplatePreview(tpl, 'apply')"
              >预览并套用</button>
              <button
                v-if="draft.styleTemplate === tpl.code"
                type="button"
                class="mini-btn secondary"
                :data-test="'reset-template-' + tpl.code"
                @click="openTemplatePreview(tpl, 'reset')"
              >恢复模板默认</button>
            </div>
          </div>
        </div>
        <div v-if="currentTemplateMeta" class="tpl-notes">
          <p><strong>数据要求：</strong>{{ currentTemplateMeta.dataRequirements.join('；') }}</p>
          <p><strong>可修改项：</strong>{{ currentTemplateMeta.editableNotes.join('；') }}</p>
          <p class="disclaimer">{{ serverView.disclaimer }}</p>
        </div>
      </fieldset>

      <!-- 模板预览与差异确认框 -->
      <div v-if="previewTemplate" class="diff-panel" role="dialog" aria-modal="false" aria-label="模板变更差异预览" data-test="template-diff-panel">
        <div class="diff-head">
          <h3>{{ previewMode === 'reset' ? '确认恢复模板默认' : '预览模板差异' }}：{{ previewTemplate.label }}</h3>
          <span class="version-pill" :title="previewTemplate.templateVersion">{{ previewTemplate.templateVersion.replace(/^strategy-template-v(\d+)$/, '策略模板第 $1 版') }}</span>
        </div>
        <p class="hint small">
          {{ previewMode === 'reset' ? '确认后将直接把服务端偏好重置为该模板默认值（新版本）。取消将保留当前草稿。' : '确认后仅替换当前页面草稿，仍需点击「保存投资偏好」才写入服务端。取消将保留原草稿。' }}
        </p>
        <p v-if="previewDiff.length === 0" class="hint small">当前草稿与该模板默认参数完全一致。</p>
        <ul v-else class="diff-list">
          <li v-for="row in previewDiff" :key="row.field">
            <strong>{{ row.field }}：</strong>
            <span class="diff-before">{{ row.before }}</span>
            <span aria-hidden="true"> → </span>
            <span class="diff-after">{{ row.after }}</span>
          </li>
        </ul>
        <div class="actions">
          <button type="button" class="primary" data-test="template-diff-confirm" :disabled="busy" @click="confirmPreview">
            {{ previewMode === 'reset' ? '确认恢复默认' : '套用到草稿' }}
          </button>
          <button type="button" data-test="template-diff-cancel" @click="cancelPreview">取消并保留原值</button>
        </div>
      </div>

      <!-- 02 投资周期 -->
      <fieldset class="pref-section" :disabled="busy">
        <legend>2. 投资周期</legend>
        <div class="choice-row">
          <label v-for="opt in HORIZON_OPTIONS" :key="opt.value" class="choice-card" :class="{ selected: draft.horizon === opt.value }">
            <input
              type="radio"
              name="investment-horizon"
              :value="opt.value"
              :checked="draft.horizon === opt.value"
              @change="selectHorizon(opt.value)"
            />
            <span><strong>{{ opt.label }}</strong><small>{{ opt.note }}</small></span>
          </label>
        </div>
        <div class="number-grid">
          <label>预期持有期限（交易日）
            <input v-model.number="draft.customHoldDays" type="number" min="1" max="750" data-test="hold-days-input" />
          </label>
          <label>默认复核周期（交易日）
            <input v-model.number="draft.reviewCycleDays" type="number" min="1" max="365" data-test="review-days-input" />
          </label>
        </div>
        <p class="hint small">周期仅用于预填持有期限与复核提醒，节假日按市场日历顺延；五日预测仍显示原五个目标交易日。</p>
      </fieldset>

      <!-- 03 建仓偏好 -->
      <fieldset class="pref-section" :disabled="busy">
        <legend>3. 建仓偏好与单股上限</legend>
        <div class="choice-row">
          <label v-for="opt in ENTRY_BIAS_OPTIONS" :key="opt.value" class="choice-card" :class="{ selected: draft.entryBias === opt.value }">
            <input
              type="radio"
              name="investment-entry-bias"
              :value="opt.value"
              :checked="draft.entryBias === opt.value"
              @change="selectEntryBias(opt.value)"
            />
            <span><strong>{{ opt.label }}</strong><small>{{ opt.description }}</small></span>
          </label>
        </div>
        <div class="number-grid">
          <label v-if="draft.entryBias === 'HYBRID'">左侧预算占比（%）
            <input v-model.number="draft.leftBudgetPct" type="number" min="0" max="100" data-test="left-budget-input" />
          </label>
          <label v-if="draft.entryBias === 'HYBRID'">右侧预算占比（%）
            <input v-model.number="draft.rightBudgetPct" type="number" min="0" max="100" data-test="right-budget-input" />
          </label>
          <label>共用单股仓位上限（%）
            <input v-model.number="draft.maxSingleStockPct" type="number" min="1" max="100" data-test="single-stock-cap-input" />
          </label>
        </div>
        <p
          v-if="draft.entryBias === 'HYBRID'"
          class="budget-hint"
          :class="{ invalid: hybridBudgetSum <= 0 || hybridBudgetSum > 100 }"
          data-test="hybrid-budget-sum"
        >
          混合预算合计：{{ hybridBudgetSum }}%（须大于 0% 且不超过 100%；未分配部分保留为现金缓冲）
        </p>
      </fieldset>

      <!-- 04 指标偏好 -->
      <fieldset class="pref-section" :disabled="busy">
        <legend>4. 关注指标与数据依赖</legend>
        <div class="indicator-list">
          <label
            v-for="item in indicatorCatalog"
            :key="item.code"
            class="indicator-row"
            :class="{ selected: draft.indicators.includes(item.code) }"
            :data-test="'indicator-item-' + item.code"
          >
            <input
              type="checkbox"
              :checked="draft.indicators.includes(item.code)"
              @change="toggleIndicator(item.code, ($event.target as HTMLInputElement).checked)"
            />
            <div class="indicator-body">
              <div class="indicator-head">
                <strong>{{ item.label }}</strong>
                <span class="status-badge" :class="item.status.toLowerCase()">
                  {{ item.status === 'AVAILABLE' ? '可用' : item.status === 'EXPERIMENTAL' ? '实验参考' : '暂不可用' }}
                </span>
              </div>
              <small>依赖：{{ item.dependency }} · 窗口：{{ item.window }}</small>
              <small>{{ item.statusNote }}</small>
              <small v-if="item.unavailableReason" class="warn-note">{{ item.unavailableReason }}</small>
            </div>
          </label>
        </div>
      </fieldset>

      <!-- 05 通知偏好 -->
      <fieldset class="pref-section" :disabled="busy">
        <legend>5. 策略通知偏好</legend>
        <div class="notify-grid">
          <label class="toggle-row">
            <input v-model="draft.notifyInApp" type="checkbox" data-test="notify-in-app" />
            <span><strong>站内消息提醒</strong><small>收盘检查触发后在消息中心展示（默认开启）。</small></span>
          </label>
          <label class="toggle-row">
            <input
              type="checkbox"
              :checked="draft.notifyEmail"
              :disabled="!emailVerified && !draft.notifyEmail"
              data-test="notify-email"
              @change="onEmailToggle"
            />
            <span>
              <strong>策略邮件提醒</strong>
              <small v-if="emailVerified">邮箱已验证。关闭后将停止发送新的策略邮件（不影响注册验证码）。</small>
              <small v-else class="warn-note">
                邮箱尚未验证，暂不可开启邮件提醒。请先前往 <a :href="securityHref">个人中心「账号安全」</a> 完成邮箱验证。
              </small>
            </span>
          </label>
          <label class="toggle-row">
            <input v-model="draft.dailyDigest" type="checkbox" data-test="notify-digest" />
            <span><strong>每日策略摘要</strong><small>汇总当日触发、待数据与风险限制概览。</small></span>
          </label>
          <label class="toggle-row">
            <input v-model="draft.quietHoursEnabled" type="checkbox" data-test="notify-quiet" />
            <span><strong>启用免打扰时段</strong><small>在指定时段内暂缓邮件外发，站内记录仍保留。</small></span>
          </label>
        </div>
        <div v-if="draft.quietHoursEnabled" class="number-grid">
          <label>免打扰开始小时（0–23）
            <input v-model.number="draft.quietStartHour" type="number" min="0" max="23" />
          </label>
          <label>免打扰结束小时（0–23）
            <input v-model.number="draft.quietEndHour" type="number" min="0" max="23" />
          </label>
        </div>
        <div class="frequency-row">
          <label v-for="freq in NOTIFY_FREQUENCY_OPTIONS" :key="freq.value" class="choice-card" :class="{ selected: draft.notifyFrequency === freq.value }">
            <input v-model="draft.notifyFrequency" type="radio" name="investment-notify-freq" :value="freq.value" />
            <span><strong>{{ freq.label }}</strong><small>{{ freq.description }}</small></span>
          </label>
        </div>
        <p class="global-auth-note" data-test="global-notify-status">
          <template v-if="globalNotify">
            全局预警邮件授权：<strong>{{ globalNotify.emailEnabled ? '已开启接收意愿' : '已关闭' }}</strong> ·
            {{ globalNotify.emailVerified ? '邮箱已验证' : '邮箱未验证' }}
            （实际发送同时受全局授权与此处开关控制）
          </template>
          <template v-else-if="globalNotifyError">{{ globalNotifyError }}</template>
        </p>
      </fieldset>

      <!-- 默认买卖预填参数（折叠） -->
      <details class="defaults-disclosure">
        <summary>查看与调整新建策略默认买卖参数（分批比例 / 止盈 / 回撤 / 止损）</summary>
        <div class="number-grid">
          <label>分批建仓比例（%，逗号分隔）
            <input v-model="trancheText" type="text" placeholder="40,30,20,10" data-test="tranche-input" />
          </label>
          <label>最小建仓间隔（交易日）
            <input v-model.number="draft.defaultBuyRules.minIntervalDays" type="number" min="0" max="60" />
          </label>
          <label>默认固定止盈（%）
            <input v-model.number="draft.defaultSellRules.takeProfitPct" type="number" min="1" max="500" />
          </label>
          <label>默认移动回撤（%）
            <input v-model.number="draft.defaultSellRules.trailingDrawdownPct" type="number" min="1" max="80" />
          </label>
          <label>默认固定止损（%）
            <input v-model.number="draft.defaultSellRules.stopLossPct" type="number" min="1" max="80" />
          </label>
          <label>默认持有期限（交易日）
            <input v-model.number="draft.defaultSellRules.maxHoldDays" type="number" min="1" max="750" />
          </label>
        </div>
      </details>

      <div v-if="conflictNotice" class="conflict-banner" role="alert" data-test="revision-conflict-banner">
        <p>{{ errorMessage }}</p>
        <button type="button" data-test="reload-latest-pref" @click="reloadLatest">加载最新服务端设置（覆盖草稿）</button>
      </div>
      <p v-else-if="errorMessage" class="error" role="alert" data-test="investment-pref-error">{{ errorMessage }}</p>
      <p v-if="statusMessage" class="status" role="status" data-test="investment-pref-status">{{ statusMessage }}</p>

      <div class="actions">
        <button type="button" class="primary" data-test="investment-pref-save" :disabled="busy" @click="save">
          {{ busy ? '正在保存…' : (wizard ? '保存并进入策略中心' : '保存投资偏好') }}
        </button>
        <button v-if="wizard" type="button" data-test="investment-pref-skip" :disabled="busy" @click="skipWizard">
          暂先跳过，使用均衡默认
        </button>
        <button
          v-if="currentTemplateMeta"
          type="button"
          data-test="investment-pref-restore"
          :disabled="busy"
          @click="openTemplatePreview(currentTemplateMeta, 'reset')"
        >恢复模板默认</button>
      </div>
    </template>
  </section>
</template>

<style scoped>
.investment-preferences { min-width: 0; display: grid; gap: 16px }
.pref-head { display: flex; flex-wrap: wrap; align-items: flex-start; justify-content: space-between; gap: 10px }
.pref-head h2 { margin: 0 0 6px; font-size: 20px }
.hint { margin: 0; color: var(--muted); line-height: 1.6 }
.version-pill { padding: 4px 10px; border-radius: 999px; border: 1px solid var(--border); font-size: 12px; color: var(--muted); background: var(--canvas); white-space: nowrap }
.summary-strip { display: flex; flex-wrap: wrap; gap: 8px 18px; padding: 10px 14px; border-radius: 10px; background: var(--canvas); font-size: 13px; color: var(--muted) }
.summary-strip strong { color: var(--ink) }
.pref-section { border: 1px solid var(--border); border-radius: 12px; padding: 14px 16px; margin: 0; min-width: 0; display: grid; gap: 12px }
.pref-section legend { font-weight: 700; font-size: 15px; padding: 0 6px }
.template-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(210px, 1fr)); gap: 10px }
.template-card { border: 1px solid var(--border); border-radius: 10px; padding: 12px; background: var(--surface); display: grid; gap: 6px; min-width: 0 }
.template-card.selected { border-color: var(--accent); background: color-mix(in srgb, var(--accent) 6%, var(--surface)) }
.template-card-head { display: flex; align-items: center; justify-content: space-between; gap: 8px }
.selected-tag { font-size: 12px; color: var(--accent); font-weight: 600 }
.tpl-desc, .tpl-meta { margin: 0; font-size: 13px; color: var(--muted); line-height: 1.5; overflow-wrap: anywhere }
.tpl-meta span { color: var(--ink); font-weight: 600 }
.tpl-actions { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 4px }
.tpl-notes { padding: 10px 12px; border-radius: 8px; background: var(--canvas); font-size: 13px; color: var(--muted); display: grid; gap: 4px }
.tpl-notes p { margin: 0; line-height: 1.5 }
.disclaimer { font-size: 12px }
.diff-panel { border: 2px solid var(--accent); border-radius: 12px; padding: 14px 16px; background: color-mix(in srgb, var(--accent) 5%, var(--surface)); display: grid; gap: 10px }
.diff-head { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px }
.diff-head h3 { margin: 0; font-size: 16px }
.diff-list { margin: 0; padding-left: 18px; display: grid; gap: 6px; font-size: 13px }
.diff-before { color: var(--muted); text-decoration: line-through }
.diff-after { color: var(--accent); font-weight: 600 }
.choice-row, .frequency-row { display: grid; grid-template-columns: repeat(auto-fit, minmax(175px, 1fr)); gap: 8px }
.choice-card { display: flex; gap: 8px; align-items: flex-start; padding: 10px 12px; border: 1px solid var(--border); border-radius: 8px; cursor: pointer; background: var(--surface); min-width: 0 }
.choice-card.selected { border-color: var(--accent); background: color-mix(in srgb, var(--accent) 7%, var(--surface)) }
.choice-card input { margin-top: 3px; accent-color: var(--accent); flex: none }
.choice-card strong, .choice-card small { display: block; overflow-wrap: anywhere }
.choice-card small { color: var(--muted); font-size: 12px; line-height: 1.45 }
.number-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); gap: 10px }
.number-grid label { display: grid; gap: 4px; font-size: 13px; color: var(--muted); min-width: 0 }
.number-grid input { width: 100%; min-width: 0; min-height: 40px; padding: 6px 10px; border: 1px solid var(--border); border-radius: 8px; background: var(--surface); color: var(--ink); font: inherit }
.budget-hint { margin: 0; font-size: 13px; color: var(--muted) }
.budget-hint.invalid { color: light-dark(#b42318, #ff9b9b); font-weight: 600 }
.indicator-list, .notify-grid { display: grid; gap: 8px }
.indicator-row, .toggle-row { display: flex; gap: 10px; align-items: flex-start; padding: 10px 12px; border: 1px solid var(--border); border-radius: 8px; background: var(--surface); cursor: pointer }
.indicator-row.selected { border-color: var(--accent); background: color-mix(in srgb, var(--accent) 5%, var(--surface)) }
.indicator-row input, .toggle-row input { margin-top: 3px; width: 16px; height: 16px; accent-color: var(--accent); flex: none }
.indicator-body { display: grid; gap: 2px; min-width: 0 }
.indicator-head { display: flex; flex-wrap: wrap; align-items: center; gap: 8px }
.indicator-body small, .toggle-row small { display: block; color: var(--muted); font-size: 12px; line-height: 1.5; overflow-wrap: anywhere }
.toggle-row strong { display: block; font-size: 14px }
.status-badge { padding: 2px 8px; border-radius: 999px; font-size: 11px; font-weight: 600 }
.status-badge.available { background: light-dark(#e7f5ec, #193832); color: light-dark(#1f6d4a, #80e3b4) }
.status-badge.experimental { background: light-dark(#fff3db, #3f2f12); color: light-dark(#9a6100, #ffd480) }
.status-badge.unavailable { background: light-dark(#fdecec, #3b1e1e); color: light-dark(#b42318, #ffabab) }
.warn-note { color: light-dark(#9a6100, #ffd480) !important }
.global-auth-note { margin: 0; font-size: 13px; color: var(--muted); padding: 8px 10px; border-radius: 8px; background: var(--canvas) }
.defaults-disclosure { border: 1px solid var(--border); border-radius: 10px; padding: 10px 14px }
.defaults-disclosure summary { cursor: pointer; font-weight: 600; font-size: 14px; color: var(--accent); min-height: 36px; display: flex; align-items: center }
.defaults-disclosure .number-grid { margin-top: 12px }
.conflict-banner { border: 1px solid light-dark(#f0b5b0, #7a3b3b); background: light-dark(#fef3f2, #3b1e1e); padding: 12px 14px; border-radius: 10px; display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 10px }
.conflict-banner p { margin: 0; color: light-dark(#b42318, #ffabab); font-size: 14px }
.error { margin: 0; color: light-dark(#b42318, #ff9b9b); font-size: 14px }
.status { margin: 0; color: var(--accent); font-size: 14px }
.load-error p { margin: 0 0 8px; color: light-dark(#b42318, #ff9b9b); font-size: 14px }
.actions { display: flex; flex-wrap: wrap; gap: 10px }
button { font: inherit; min-height: 42px; padding: 7px 14px; border: 1px solid var(--border); border-radius: 8px; background: var(--surface); color: var(--ink); cursor: pointer }
button.mini-btn { min-height: 36px; padding: 4px 10px; font-size: 13px }
button.mini-btn.secondary { color: var(--muted) }
button.primary { background: var(--action-bg, #315ed0); border-color: transparent; color: #fff; font-weight: 600 }
button:disabled { opacity: .6; cursor: default }
button:focus-visible, input:focus-visible, summary:focus-visible { outline: 3px solid var(--accent); outline-offset: 2px }
</style>
