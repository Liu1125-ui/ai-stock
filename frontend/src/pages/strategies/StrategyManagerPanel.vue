<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { useUnsavedDraft } from '../../router/useUnsavedDraft'
import { useInvestmentPreferencesStore } from '../../stores/investmentPreferences'
import {
  BUCKET_LABELS,
  CONDITION_FIELDS,
  SCOPE_LABELS,
  STATUS_LABELS,
  changeStrategyStatus,
  copyStrategy,
  createStrategy,
  formatFen,
  listStrategies,
  updateStrategy,
  type ConditionLeaf,
  type EntryPlanKind,
  type StrategyBucket,
  type StrategyScopeType,
  type StrategyStatus,
  type StrategySummary,
  type StrategyWriteInput,
} from '../../api/strategies'

const props = defineProps<{ owner: string }>()
const emit = defineEmits<{ changed: [] }>()
const prefsStore = useInvestmentPreferencesStore()

const strategies = ref<StrategySummary[]>([])
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const notice = ref('')
const showEditor = ref(false)
const editingId = ref<string | null>(null)
const editingRevision = ref<number | null>(null)
const editingStatus = ref<StrategyStatus>('ACTIVE')
const editingSnapshot = ref<StrategySummary | null>(null)
const initialFormJson = ref('')

const isDirty = computed(() => showEditor.value && JSON.stringify(form) !== initialFormJson.value)
useUnsavedDraft(isDirty, '策略编辑草稿')

const form = reactive({
  name: '趋势确认分批建仓',
  scopeType: 'WATCHLIST' as StrategyScopeType,
  targetsText: 'SH600036,SH600030',
  bucket: 'FLEXIBLE' as StrategyBucket,
  planKind: 'TRANCHE' as EntryPlanKind,
  entryBias: 'RIGHT' as 'LEFT' | 'RIGHT' | 'HYBRID',
  leftBudgetPct: 40,
  rightBudgetPct: 60,
  budgetYuan: 10000,
  trancheText: '40,30,20,10',
  minIntervalDays: 3,
  gridBasePriceYuan: 100,
  gridSpacingMode: 'RATIO' as 'AMOUNT' | 'RATIO',
  gridSpacingValue: 5,
  gridMaxLevels: 4,
  gridPerLevelYuan: 2000,
  gridFloorPriceYuan: 80,
  gridAllowRepeat: false,
  dcaFrequency: 'MONTHLY' as 'WEEKLY' | 'MONTHLY' | 'EVERY_N_DAYS',
  dcaIntervalValue: 1,
  dcaAmountMode: 'AMOUNT' as 'AMOUNT' | 'QTY',
  dcaFixedValue: 2000,
  dcaStartDate: new Date().toISOString().slice(0, 10),
  dcaEndDate: '',
  fixedTakeProfitPct: 20,
  trailingActivationPct: 0,
  trailingDrawdownPct: 8,
  fixedStopLossPct: 8,
  maxHoldTradingDays: 20,
  techSellMaDeadCross: true,
  techSellMacdDeadCross: true,
  techSellBreakRecentLow: false,
  techSellVolumeDrop: false,
  techSellRsiFromHigh: null as number | null,
  remindOnPredictionVerified: true,
  maxTotalPositionPct: 80,
  minCashReservePct: 20,
  maxSingleStockPct: 25,
  maxIndustryPct: 40,
  cooldownTradingDays: 2,
  rootLogic: 'ALL' as 'ALL' | 'ANY',
  conditions: [
    { field: 'ma5CrossMa20', op: 'EQ', threshold: 1, unit: 'BOOL', windowDays: 20 },
  ] as ConditionLeaf[],
})

const filteredHint = computed(() =>
  form.scopeType === 'INSTRUMENTS' ? '多个沪深 A 股代码用逗号分隔（如 SH600036,SZ000001）' : '动态股票池将按每次检查日快照留档',
)

const budgetPreviewText = computed(() => {
  const b = Number(form.budgetYuan)
  if (!Number.isFinite(b) || b <= 0) return '预算未设置或无效'
  if (form.planKind === 'TRANCHE') {
    const parts = form.trancheText.split(/[,，\s]+/).map(s => s.trim()).filter(Boolean).map(Number)
    if (parts.length && parts.every(n => Number.isInteger(n) && n > 0)) {
      const first = Math.floor((b * parts[0]) / 100)
      const estFee = Math.max(5, first * 0.00025 + first * 0.00001)
      return `首批额度约 ${first.toFixed(2)} 元（含最低预估费用 ${estFee.toFixed(2)} 元）；总仓位上限 ${form.maxTotalPositionPct}% · 现金保留 ${form.minCashReservePct}%`
    }
  }
  return `计划总预算 ${b.toFixed(2)} 元 · 佣金万分之 2.5（最低 5 元），总仓位上限 ${form.maxTotalPositionPct}% · 单股上限 ${form.maxSingleStockPct}%`
})

function openCreate() {
  editingId.value = null
  editingRevision.value = null
  editingStatus.value = 'ACTIVE'
  editingSnapshot.value = null
  const pref = prefsStore.owner === props.owner ? prefsStore.value : null
  form.name = ''
  form.scopeType = 'WATCHLIST'
  form.targetsText = 'SH600036'
  form.bucket = 'FLEXIBLE'
  form.planKind = 'TRANCHE'
  form.entryBias = pref?.entryBias ?? 'RIGHT'
  form.leftBudgetPct = pref?.leftBudgetPct ?? 40
  form.rightBudgetPct = pref?.rightBudgetPct ?? 60
  form.budgetYuan = 10000
  form.trancheText = pref?.defaultBuyRules?.tranchePcts?.join(',') || '40,30,20,10'
  form.minIntervalDays = pref?.defaultBuyRules?.minIntervalDays ?? 3
  form.gridBasePriceYuan = 100
  form.gridSpacingMode = 'RATIO'
  form.gridSpacingValue = 5
  form.gridMaxLevels = 4
  form.gridPerLevelYuan = 2000
  form.gridFloorPriceYuan = 80
  form.gridAllowRepeat = false
  form.dcaFrequency = 'MONTHLY'
  form.dcaIntervalValue = 1
  form.dcaAmountMode = 'AMOUNT'
  form.dcaFixedValue = 2000
  form.dcaStartDate = new Date().toISOString().slice(0, 10)
  form.dcaEndDate = ''
  form.fixedTakeProfitPct = pref?.defaultSellRules?.takeProfitPct ?? 20
  form.trailingActivationPct = 0
  form.trailingDrawdownPct = pref?.defaultSellRules?.trailingDrawdownPct ?? 8
  form.fixedStopLossPct = pref?.defaultSellRules?.stopLossPct ?? 8
  form.maxHoldTradingDays = pref?.defaultSellRules?.maxHoldDays ?? 20
  form.techSellMaDeadCross = pref?.defaultSellRules?.techSellEnabled ?? true
  form.techSellMacdDeadCross = pref?.defaultSellRules?.techSellEnabled ?? true
  form.techSellBreakRecentLow = false
  form.techSellVolumeDrop = false
  form.techSellRsiFromHigh = null
  form.remindOnPredictionVerified = true
  form.maxTotalPositionPct = 80
  form.minCashReservePct = 20
  form.maxSingleStockPct = pref?.maxSingleStockPct ?? 25
  form.maxIndustryPct = 40
  form.cooldownTradingDays = 2
  form.rootLogic = 'ALL'
  form.conditions = [{ field: 'ma5CrossMa20', op: 'EQ', threshold: 1, unit: 'BOOL', windowDays: 20 }]
  error.value = ''
  notice.value = ''
  showEditor.value = true
  initialFormJson.value = JSON.stringify(form)
}

function openEdit(s: StrategySummary) {
  if (s.status === 'ARCHIVED') {
    error.value = '归档策略为只读历史记录，不可编辑；如需沿用规则请点击「复制」。'
    return
  }
  editingId.value = s.strategyId
  editingRevision.value = s.revision
  editingStatus.value = s.status
  editingSnapshot.value = s
  form.name = s.name
  form.scopeType = s.scopeType
  form.targetsText = s.targetIds.join(',')
  form.bucket = s.bucket
  form.planKind = s.entryPlan.planKind
  form.entryBias = (s.entryPlan.entryBias ?? 'RIGHT') as 'LEFT' | 'RIGHT' | 'HYBRID'
  form.leftBudgetPct = s.entryPlan.leftBudgetPct ?? 40
  form.rightBudgetPct = s.entryPlan.rightBudgetPct ?? 60
  form.budgetYuan = Math.round(s.entryPlan.budgetFen / 100)
  form.trancheText = s.entryPlan.tranche?.tranchePcts.join(',') || '40,30,20,10'
  form.minIntervalDays = s.entryPlan.tranche?.minIntervalDays ?? 3
  if (s.entryPlan.grid) {
    form.gridBasePriceYuan = s.entryPlan.grid.basePriceFen / 100
    form.gridSpacingMode = s.entryPlan.grid.spacingMode
    form.gridSpacingValue = s.entryPlan.grid.spacingValue / 100
    form.gridMaxLevels = s.entryPlan.grid.maxLevels
    form.gridPerLevelYuan = s.entryPlan.grid.perLevelBudgetFen / 100
    form.gridFloorPriceYuan = s.entryPlan.grid.floorPriceFen / 100
    form.gridAllowRepeat = s.entryPlan.grid.allowRepeat
  }
  if (s.entryPlan.dca) {
    form.dcaFrequency = s.entryPlan.dca.frequency
    form.dcaIntervalValue = s.entryPlan.dca.intervalValue
    form.dcaAmountMode = s.entryPlan.dca.amountMode
    form.dcaFixedValue = s.entryPlan.dca.amountMode === 'AMOUNT'
      ? s.entryPlan.dca.fixedValue / 100
      : s.entryPlan.dca.fixedValue
    form.dcaStartDate = s.entryPlan.dca.startDate
    form.dcaEndDate = s.entryPlan.dca.endDate || ''
  }
  form.fixedTakeProfitPct = s.exitPlan.fixedTakeProfitPct ?? 20
  form.trailingActivationPct = s.exitPlan.trailingActivationPct ?? 0
  form.trailingDrawdownPct = s.exitPlan.trailingDrawdownPct ?? 8
  form.fixedStopLossPct = s.exitPlan.fixedStopLossPct ?? 8
  form.maxHoldTradingDays = s.exitPlan.maxHoldTradingDays ?? 20
  form.techSellMaDeadCross = s.exitPlan.techSellMaDeadCross
  form.techSellMacdDeadCross = s.exitPlan.techSellMacdDeadCross
  form.techSellBreakRecentLow = s.exitPlan.techSellBreakRecentLow
  form.techSellVolumeDrop = s.exitPlan.techSellVolumeDrop
  form.techSellRsiFromHigh = s.exitPlan.techSellRsiFromHigh
  form.remindOnPredictionVerified = s.exitPlan.remindOnPredictionVerified
  form.maxTotalPositionPct = s.riskLimits.maxTotalPositionPct
  form.minCashReservePct = s.riskLimits.minCashReservePct
  form.maxSingleStockPct = s.riskLimits.maxSingleStockPct
  form.maxIndustryPct = s.riskLimits.maxIndustryPct ?? 40
  form.cooldownTradingDays = s.riskLimits.cooldownTradingDays
  form.rootLogic = s.conditionTree.rootLogic
  form.conditions = s.conditionTree.groups[0]?.conditions.map(c => ({ ...c })) || []
  error.value = ''
  notice.value = ''
  showEditor.value = true
  initialFormJson.value = JSON.stringify(form)
}

function closeEditor() {
  if (isDirty.value && !window.confirm('当前编辑有未保存修改，确定放弃？')) return
  showEditor.value = false
}

function addCondition() {
  if (form.conditions.length >= 10) return
  form.conditions.push({ field: 'rsi14', op: 'LT', threshold: 35, unit: 'SCORE', windowDays: 14 })
}

function removeCondition(idx: number) {
  if (form.conditions.length <= 1) return
  form.conditions.splice(idx, 1)
}

function onFieldChange(idx: number, field: string) {
  const meta = CONDITION_FIELDS.find(f => f.value === field)
  if (!meta) return
  form.conditions[idx].field = field
  form.conditions[idx].unit = meta.unit
  form.conditions[idx].threshold = meta.unit === 'BOOL' ? 1 : 20
}

async function load() {
  if (!props.owner) return
  loading.value = true
  error.value = ''
  try {
    strategies.value = await listStrategies()
  } catch (e) {
    error.value = (e as Error).message || '读取策略列表失败'
  } finally {
    loading.value = false
  }
}

watch(() => props.owner, id => {
  strategies.value = []
  showEditor.value = false
  editingId.value = null
  editingSnapshot.value = null
  if (id) void load()
}, { immediate: true })

async function submit() {
  error.value = ''
  notice.value = ''
  if (!form.name.trim()) {
    error.value = '请输入策略名称'
    return
  }
  const budgetYuanNum = Number(form.budgetYuan)
  if (!Number.isFinite(budgetYuanNum) || budgetYuanNum < 0) {
    error.value = '计划预算不能为负数'
    return
  }
  const rawTrancheTokens = form.trancheText.split(/[,，\s]+/).map(s => s.trim()).filter(Boolean)
  const tranchePcts = rawTrancheTokens.map(Number)
  if (form.planKind === 'TRANCHE') {
    if (budgetYuanNum <= 0) {
      error.value = '分批建仓计划预算必须大于 0'
      return
    }
    if (tranchePcts.length === 0 || tranchePcts.some(n => !Number.isInteger(n) || n <= 0)) {
      error.value = '分批建仓每档占比必须为正整数（不能含 0、负数或非数字）'
      return
    }
    if (tranchePcts.reduce((a, b) => a + b, 0) !== 100) {
      error.value = '分批建仓各批占比合计须等于 100%'
      return
    }
    if (!Number.isInteger(form.minIntervalDays) || form.minIntervalDays < 0) {
      error.value = '分批最小间隔天数不能为负数'
      return
    }
  }
  if (form.planKind === 'GRID') {
    if (form.gridBasePriceYuan <= 0 || form.gridSpacingValue <= 0 || form.gridMaxLevels < 1 || form.gridMaxLevels > 20
        || form.gridPerLevelYuan <= 0 || form.gridFloorPriceYuan < 0 || form.gridFloorPriceYuan >= form.gridBasePriceYuan) {
      error.value = '请检查网格参数：基准价、档距、档数(1-20)、单档金额须大于 0，下限需非负且低于基准价'
      return
    }
    if (form.gridSpacingMode === 'RATIO' && form.gridSpacingValue * form.gridMaxLevels >= 100) {
      error.value = '网格档数与比例间距乘积须小于 100%'
      return
    }
  }
  if (form.planKind === 'DCA') {
    if (form.dcaIntervalValue < 1 || form.dcaFixedValue <= 0 || !form.dcaStartDate) {
      error.value = '请填写有效的定投周期、投入值和开始日期'
      return
    }
    if (form.dcaEndDate && form.dcaEndDate < form.dcaStartDate) {
      error.value = '定投结束日期不能早于开始日期'
      return
    }
  }
  const targets = form.scopeType === 'INSTRUMENTS'
    ? form.targetsText.split(/[,，\s]+/).map(s => s.trim().toUpperCase()).filter(Boolean)
    : []
  if (form.scopeType === 'INSTRUMENTS') {
    if (targets.length === 0) {
      error.value = '指定股票范围至少需要填写一只沪深 A 股代码'
      return
    }
    const bad = targets.find(t => !/^(SH|SZ)[0-9]{6}$/.test(t))
    if (bad) {
      error.value = `股票代码格式不正确：${bad}（仅支持沪深 A 股，如 SH600036）`
      return
    }
  }
  if (form.conditions.length === 0 || form.conditions.some(c => !c.field || !Number.isFinite(Number(c.threshold)))) {
    error.value = '请至少保留一项有效买入条件，并填写数值阈值'
    return
  }
  if (form.fixedTakeProfitPct <= 0 || form.fixedStopLossPct <= 0 || form.trailingDrawdownPct <= 0 || form.trailingDrawdownPct >= 100) {
    error.value = '止盈、止损（正数表示下跌幅度）与移动回撤比例须为合法正数'
    return
  }
  if (form.maxTotalPositionPct < 1 || form.maxTotalPositionPct > 100 || form.minCashReservePct < 0 || form.minCashReservePct > 100
      || form.maxTotalPositionPct + form.minCashReservePct > 100) {
    error.value = '总仓位上限与最低现金保留之和不能超过 100%'
    return
  }
  if (form.maxSingleStockPct < 1 || form.maxSingleStockPct > form.maxTotalPositionPct) {
    error.value = '单股仓位上限须在 1% 至总仓位上限之间'
    return
  }
  if (form.entryBias === 'HYBRID') {
    if (!Number.isInteger(form.leftBudgetPct) || !Number.isInteger(form.rightBudgetPct)
        || form.leftBudgetPct < 0 || form.rightBudgetPct < 0 || form.leftBudgetPct + form.rightBudgetPct > 100) {
      error.value = '混合建仓左右侧预算比例须为非负整数且合计不超过 100%'
      return
    }
  }
  const budgetFen = Math.round(budgetYuanNum * 100)
  const snap = editingSnapshot.value
  const payload: StrategyWriteInput = {
    name: form.name.trim(),
    scopeType: form.scopeType,
    targetIds: targets,
    bucket: form.bucket,
    status: editingId.value ? editingStatus.value : 'ACTIVE',
    templateSource: snap?.templateSource ?? 'CUSTOM',
    entryPlan: {
      planKind: form.planKind,
      budgetFen,
      entryBias: form.entryBias,
      leftBudgetPct: form.entryBias === 'HYBRID' ? form.leftBudgetPct : null,
      rightBudgetPct: form.entryBias === 'HYBRID' ? form.rightBudgetPct : null,
      tranche: form.planKind === 'TRANCHE'
        ? { budgetFen, tranchePcts, minIntervalDays: form.minIntervalDays, endDate: snap?.entryPlan.tranche?.endDate ?? null }
        : null,
      grid: form.planKind === 'GRID'
        ? {
            basePriceFen: Math.round(Number(form.gridBasePriceYuan) * 100),
            spacingMode: form.gridSpacingMode,
            spacingValue: Math.round(Number(form.gridSpacingValue) * 100),
            maxLevels: Math.round(Number(form.gridMaxLevels)),
            perLevelBudgetFen: Math.round(Number(form.gridPerLevelYuan) * 100),
            totalBudgetCapFen: budgetFen > 0 ? budgetFen : Math.round(Number(form.gridPerLevelYuan) * 100 * form.gridMaxLevels),
            floorPriceFen: Math.round(Number(form.gridFloorPriceYuan) * 100),
            allowRepeat: form.gridAllowRepeat,
          }
        : null,
      dca: form.planKind === 'DCA'
        ? {
            frequency: form.dcaFrequency,
            intervalValue: Math.round(Number(form.dcaIntervalValue)),
            amountMode: form.dcaAmountMode,
            fixedValue: form.dcaAmountMode === 'AMOUNT'
              ? Math.round(Number(form.dcaFixedValue) * 100)
              : Math.round(Number(form.dcaFixedValue)),
            startDate: form.dcaStartDate,
            endDate: form.dcaEndDate || null,
          }
        : null,
      cooldownDays: form.cooldownTradingDays,
    },
    exitPlan: {
      fixedTakeProfitPct: form.fixedTakeProfitPct,
      fixedTakeProfitSellPct: snap?.exitPlan.fixedTakeProfitSellPct ?? 100,
      tieredTakeProfit: snap?.exitPlan.tieredTakeProfit ?? [
        { profitPct: 10, sellPct: 30, sellRemaining: false },
        { profitPct: 20, sellPct: 30, sellRemaining: false },
        { profitPct: 30, sellPct: 0, sellRemaining: true },
      ],
      trailingActivationPct: form.trailingActivationPct,
      trailingDrawdownPct: form.trailingDrawdownPct,
      fixedStopLossPriceFen: snap?.exitPlan.fixedStopLossPriceFen ?? null,
      fixedStopLossPct: form.fixedStopLossPct,
      maxLossAmountFen: snap?.exitPlan.maxLossAmountFen ?? null,
      techSellMaDeadCross: form.techSellMaDeadCross,
      techSellMacdDeadCross: form.techSellMacdDeadCross,
      techSellRsiFromHigh: form.techSellRsiFromHigh,
      techSellBreakRecentLow: form.techSellBreakRecentLow,
      techSellVolumeDrop: form.techSellVolumeDrop,
      maxHoldTradingDays: form.maxHoldTradingDays,
      remindOnPredictionVerified: form.remindOnPredictionVerified,
    },
    riskLimits: {
      maxTotalPositionPct: form.maxTotalPositionPct,
      minCashReservePct: form.minCashReservePct,
      maxSingleStockPct: form.maxSingleStockPct,
      maxIndustryPct: form.maxIndustryPct,
      dailyMaxBuyFen: snap?.riskLimits.dailyMaxBuyFen ?? null,
      dailyMaxTrades: snap?.riskLimits.dailyMaxTrades ?? null,
      maxConsecutiveAddOns: snap?.riskLimits.maxConsecutiveAddOns ?? null,
      maxDrawdownStopBuyPct: snap?.riskLimits.maxDrawdownStopBuyPct ?? 10,
      consecutiveLossCooldownCount: snap?.riskLimits.consecutiveLossCooldownCount ?? 3,
      cooldownTradingDays: form.cooldownTradingDays,
    },
    conditionTree: {
      rootLogic: form.rootLogic,
      groups: [{ logic: form.rootLogic, conditions: form.conditions }],
    },
    holdThesis: snap?.holdThesis ?? null,
    expectedRevision: editingRevision.value,
  }
  busy.value = true
  try {
    if (editingId.value) {
      await updateStrategy(editingId.value, payload)
      notice.value = '已保存新版本，历史提醒仍保留原版本依据。'
    } else {
      await createStrategy(payload)
      notice.value = '策略已创建并启用。'
    }
    showEditor.value = false
    initialFormJson.value = JSON.stringify(form)
    await load()
    emit('changed')
  } catch (e) {
    error.value = (e as Error).message || '保存策略失败'
  } finally {
    busy.value = false
  }
}

async function onCopy(id: string) {
  busy.value = true
  try {
    await copyStrategy(id)
    notice.value = '已复制为草稿副本。'
    await load()
    emit('changed')
  } catch (e) {
    error.value = (e as Error).message || '复制策略失败'
  } finally {
    busy.value = false
  }
}

async function onStatus(s: StrategySummary, next: StrategyStatus) {
  if (next === 'ARCHIVED') {
    if (!window.confirm(`归档策略「${s.name}」后将不再参与调度检查，且历史信号无法再创建或提交新委托；已有成交与复盘仍可查阅。确认归档？`)) {
      return
    }
  }
  busy.value = true
  error.value = ''
  try {
    await changeStrategyStatus(s.strategyId, next, s.revision)
    notice.value = `策略「${s.name}」已更新为${STATUS_LABELS[next]}。`
    await load()
    emit('changed')
  } catch (e) {
    error.value = (e as Error).message || '更新状态失败'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <section class="panel" data-test="strategy-manager-panel">
    <div class="panel-head">
      <div>
        <h2>策略管理（不可变版本）</h2>
        <p class="hint small">每次编辑保存均生成新版本号；暂停后停止新检查，已提交的模拟委托单独管理。</p>
      </div>
      <button type="button" class="primary" data-test="open-create-strategy" @click="openCreate">+ 新建策略</button>
    </div>

    <p v-if="error" role="alert" class="msg-error">{{ error }}</p>
    <p v-if="notice" role="status" class="msg-ok">{{ notice }}</p>

    <form v-if="showEditor" class="editor-card" data-test="strategy-editor" @submit.prevent="submit">
      <h3>{{ editingId ? '编辑策略（保存将产生新版本）' : '新建个性化策略' }}</h3>
      <div class="grid">
        <label>策略名称
          <input v-model="form.name" type="text" maxlength="80" placeholder="例如：趋势确认分批建仓" data-test="strategy-name-input" />
        </label>
        <label>资金层级
          <select v-model="form.bucket">
            <option v-for="(label, key) in BUCKET_LABELS" :key="key" :value="key">{{ label }}</option>
          </select>
        </label>
        <label>适用范围
          <select v-model="form.scopeType">
            <option v-for="(label, key) in SCOPE_LABELS" :key="key" :value="key">{{ label }}</option>
          </select>
        </label>
        <label v-if="form.scopeType === 'INSTRUMENTS'">标的列表
          <input v-model="form.targetsText" type="text" placeholder="SH600036,SH600030" />
          <small class="hint">{{ filteredHint }}</small>
        </label>
        <label>建仓方式
          <select v-model="form.planKind">
            <option value="TRANCHE">分批建仓</option>
            <option value="GRID">网格买入</option>
            <option value="DCA">定期定额</option>
            <option value="SINGLE">单笔条件</option>
          </select>
        </label>
        <label>建仓偏向
          <select v-model="form.entryBias" data-test="strategy-entry-bias-select">
            <option value="RIGHT">右侧交易</option>
            <option value="LEFT">左侧交易</option>
            <option value="HYBRID">混合建仓（独立左右预算）</option>
          </select>
        </label>
        <template v-if="form.entryBias === 'HYBRID'">
          <label>左侧预算占比（%）
            <input v-model.number="form.leftBudgetPct" type="number" min="0" max="100" data-test="hybrid-left-pct" />
          </label>
          <label>右侧预算占比（%）
            <input v-model.number="form.rightBudgetPct" type="number" min="0" max="100" data-test="hybrid-right-pct" />
          </label>
          <p class="hint small" style="grid-column:1/-1;margin:-4px 0 0">未分配 {{ Math.max(0, 100 - (form.leftBudgetPct || 0) - (form.rightBudgetPct || 0)) }}% 不自动挪给任一侧</p>
        </template>
        <label>计划预算（元）
          <input v-model.number="form.budgetYuan" type="number" min="0" step="100" />
        </label>
        <label v-if="form.planKind === 'TRANCHE'">分批占比（%，逗号分隔）
          <input v-model="form.trancheText" type="text" placeholder="40,30,20,10" />
        </label>
        <label v-if="form.planKind === 'TRANCHE'">最小间隔（交易日）
          <input v-model.number="form.minIntervalDays" type="number" min="0" max="60" />
        </label>
        <template v-if="form.planKind === 'GRID'">
          <label>基准价格（元）<input v-model.number="form.gridBasePriceYuan" type="number" min="0.01" step="0.01" /></label>
          <label>间距方式
            <select v-model="form.gridSpacingMode">
              <option value="RATIO">按比例（%）</option>
              <option value="AMOUNT">按金额（元）</option>
            </select>
          </label>
          <label>{{ form.gridSpacingMode === 'RATIO' ? '网格间距（%）' : '网格间距（元）' }}
            <input v-model.number="form.gridSpacingValue" type="number" min="0.1" step="0.1" />
          </label>
          <label>最大档数<input v-model.number="form.gridMaxLevels" type="number" min="1" max="20" /></label>
          <label>单档金额（元）<input v-model.number="form.gridPerLevelYuan" type="number" min="100" step="100" /></label>
          <label>价格下限（元，跌破暂停）<input v-model.number="form.gridFloorPriceYuan" type="number" min="0" step="0.01" /></label>
          <label class="inline-row"><input v-model="form.gridAllowRepeat" type="checkbox" /> 允许重复触发已执行档</label>
        </template>
        <template v-if="form.planKind === 'DCA'">
          <label>定投周期
            <select v-model="form.dcaFrequency">
              <option value="WEEKLY">每周（1-5=周一至五）</option>
              <option value="MONTHLY">每月（1-31=月末顺延）</option>
              <option value="EVERY_N_DAYS">每 N 个交易日</option>
            </select>
          </label>
          <label>周期值<input v-model.number="form.dcaIntervalValue" type="number" min="1" max="60" /></label>
          <label>投入方式
            <select v-model="form.dcaAmountMode">
              <option value="AMOUNT">固定金额（元）</option>
              <option value="QTY">固定股数（股）</option>
            </select>
          </label>
          <label>{{ form.dcaAmountMode === 'AMOUNT' ? '每期金额（元）' : '每期股数（股）' }}
            <input v-model.number="form.dcaFixedValue" type="number" min="100" step="100" />
          </label>
          <label>开始日期<input v-model="form.dcaStartDate" type="date" /></label>
          <label>结束日期（选填）<input v-model="form.dcaEndDate" type="date" /></label>
        </template>
      </div>

      <fieldset class="sub-box">
        <legend>买入条件组合（支持两层 AND / OR 与可选五日预测）</legend>
        <label class="inline-row">组合逻辑
          <select v-model="form.rootLogic">
            <option value="ALL">全部满足（AND）</option>
            <option value="ANY">任一满足（OR）</option>
          </select>
        </label>
        <div v-for="(cond, idx) in form.conditions" :key="idx" class="cond-row">
          <select :value="cond.field" @change="onFieldChange(idx, ($event.target as HTMLSelectElement).value)">
            <option v-for="f in CONDITION_FIELDS" :key="f.value" :value="f.value">{{ f.label }}</option>
          </select>
          <select v-model="cond.op">
            <option value="EQ">等于</option>
            <option value="GT">大于</option>
            <option value="GTE">大于等于</option>
            <option value="LT">小于</option>
            <option value="LTE">小于等于</option>
          </select>
          <input v-model.number="cond.threshold" type="number" step="0.1" />
          <select v-if="form.entryBias === 'HYBRID'" v-model="cond.budgetSide" aria-label="预算归属侧">
            <option :value="undefined">待确认</option>
            <option value="LEFT">左侧预算</option>
            <option value="RIGHT">右侧预算</option>
          </select>
          <button type="button" class="mini" @click="removeCondition(idx)">移除</button>
        </div>
        <button type="button" class="mini" @click="addCondition">+ 添加条件</button>
      </fieldset>

      <fieldset class="sub-box">
        <legend>卖出、时间退出与风险上限</legend>
        <div class="grid">
          <label>固定止盈（%）<input v-model.number="form.fixedTakeProfitPct" type="number" min="1" max="500" /></label>
          <label>移动激活（%）<input v-model.number="form.trailingActivationPct" type="number" min="0" max="200" /></label>
          <label>移动回撤（%）<input v-model.number="form.trailingDrawdownPct" type="number" min="1" max="80" /></label>
          <label>固定止损（%）<input v-model.number="form.fixedStopLossPct" type="number" min="1" max="80" />
            <small class="hint">等价条件：收益率 ≤ −{{ form.fixedStopLossPct > 0 ? form.fixedStopLossPct : '?' }}%</small>
          </label>
          <label>RSI 回落阈值（选填）<input v-model.number="form.techSellRsiFromHigh" type="number" min="50" max="95" placeholder="例如 70" /></label>
          <label>最大持有（交易日）<input v-model.number="form.maxHoldTradingDays" type="number" min="1" max="750" /></label>
          <label>总仓位上限（%）<input v-model.number="form.maxTotalPositionPct" type="number" min="1" max="100" /></label>
          <label>最低现金保留（%）<input v-model.number="form.minCashReservePct" type="number" min="0" max="100" /></label>
          <label>单股上限（%）<input v-model.number="form.maxSingleStockPct" type="number" min="1" max="100" /></label>
          <label>行业上限（%）<input v-model.number="form.maxIndustryPct" type="number" min="1" max="100" /></label>
        </div>
        <div class="checks">
          <label><input v-model="form.techSellMaDeadCross" type="checkbox" /> MA5 下穿 MA20</label>
          <label><input v-model="form.techSellMacdDeadCross" type="checkbox" /> MACD 死叉</label>
          <label><input v-model="form.techSellBreakRecentLow" type="checkbox" /> 跌破近 20 日收盘低点</label>
          <label><input v-model="form.techSellVolumeDrop" type="checkbox" /> 放量下跌</label>
          <label><input v-model="form.remindOnPredictionVerified" type="checkbox" /> 五日预测核验完成提醒</label>
        </div>
      </fieldset>

      <p class="hint budget-preview" data-test="strategy-budget-preview">{{ budgetPreviewText }}</p>
      <div class="actions">
        <button type="submit" class="primary" data-test="save-strategy-btn" :disabled="busy">{{ busy ? '保存中…' : '保存策略' }}</button>
        <button type="button" @click="closeEditor">取消</button>
      </div>
    </form>

    <p v-if="loading" role="status" class="hint">正在读取策略列表…</p>
    <p v-else-if="strategies.length === 0" class="empty-note">暂未创建策略，点击右上角「+ 新建策略」配置第一条个性化规则。</p>
    <div v-else class="strategy-list">
      <article v-for="s in strategies" :key="s.strategyId" class="strategy-card" data-test="strategy-card">
        <div class="card-head">
          <div>
            <strong>{{ s.name }}</strong>
            <span class="ver-pill">第 {{ s.currentVersion }} 版</span>
            <span class="status-pill" :class="s.status.toLowerCase()">{{ STATUS_LABELS[s.status] }}</span>
          </div>
          <span class="bucket-tag">{{ BUCKET_LABELS[s.bucket] }}</span>
        </div>
        <p class="meta">
          范围：{{ SCOPE_LABELS[s.scopeType] }}<template v-if="s.targetIds.length">（{{ s.targetIds.join('、') }}）</template>
          · 预算：{{ formatFen(s.entryPlan.budgetFen) }}
          · 单股上限：{{ s.riskLimits.maxSingleStockPct }}%
        </p>
        <p class="meta">
          退出：止盈 {{ s.exitPlan.fixedTakeProfitPct ?? '—' }}% / 移动回撤 {{ s.exitPlan.trailingDrawdownPct ?? '—' }}% / 止损 {{ s.exitPlan.fixedStopLossPct ?? '—' }}%
        </p>
        <div class="card-actions">
          <button v-if="s.status !== 'ARCHIVED'" type="button" class="mini" data-test="edit-strategy-btn" @click="openEdit(s)">编辑</button>
          <span v-else class="hint small" data-test="archived-readonly-hint">只读历史（如需使用请复制）</span>
          <button type="button" class="mini" @click="onCopy(s.strategyId)">复制</button>
          <button v-if="s.status === 'ACTIVE'" type="button" class="mini" @click="onStatus(s, 'PAUSED')">暂停</button>
          <button v-else-if="s.status === 'PAUSED' || s.status === 'DRAFT'" type="button" class="mini" @click="onStatus(s, 'ACTIVE')">启用</button>
          <button v-if="s.status !== 'ARCHIVED'" type="button" class="mini" @click="onStatus(s, 'ARCHIVED')">归档</button>
        </div>
      </article>
    </div>
  </section>
</template>

<style scoped>
.panel { display: grid; gap: 14px }
.panel-head { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 10px }
.panel-head h2 { margin: 0 0 4px; font-size: 19px }
.hint { margin: 0; color: var(--muted); font-size: 13px }
.msg-error { margin: 0; color: light-dark(#b42318, #ff9b9b); font-size: 14px }
.msg-ok { margin: 0; color: var(--accent); font-size: 14px }
.editor-card { border: 1px solid var(--accent); border-radius: 12px; padding: 14px; background: var(--canvas); display: grid; gap: 12px }
.editor-card h3 { margin: 0; font-size: 16px }
.grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(175px, 1fr)); gap: 10px }
.grid label { display: grid; gap: 4px; font-size: 13px; color: var(--muted); min-width: 0 }
input, select { width: 100%; min-width: 0; min-height: 38px; padding: 5px 9px; border: 1px solid var(--border); border-radius: 8px; background: var(--surface); color: var(--ink); font: inherit }
.sub-box { border: 1px solid var(--border); border-radius: 10px; padding: 10px 12px; margin: 0; display: grid; gap: 8px; min-width: 0 }
.sub-box legend { font-weight: 600; font-size: 13px; padding: 0 6px }
.cond-row { display: grid; grid-template-columns: minmax(0, 2fr) minmax(0, 1fr) minmax(0, 1fr) auto; gap: 8px; align-items: center }
.checks { display: flex; flex-wrap: wrap; gap: 10px 16px; font-size: 13px }
.checks label { display: inline-flex; align-items: center; gap: 6px }
.checks input { width: auto }
.inline-row { display: inline-flex; align-items: center; gap: 8px; font-size: 13px }
.inline-row input[type="checkbox"] { width: auto }
.budget-preview { padding: 8px 10px; border-radius: 8px; background: var(--surface); border: 1px solid var(--border) }
.strategy-list { display: grid; gap: 10px }
.strategy-card { border: 1px solid var(--border); border-radius: 12px; padding: 12px 14px; background: var(--surface); display: grid; gap: 6px }
.card-head { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px }
.ver-pill, .bucket-tag, .status-pill { display: inline-block; margin-left: 6px; padding: 2px 8px; border-radius: 999px; font-size: 11px; font-weight: 600; background: var(--canvas); color: var(--muted) }
.status-pill.active { background: light-dark(#e7f5ec, #193832); color: light-dark(#1f6d4a, #80e3b4) }
.status-pill.paused { background: light-dark(#fff3db, #3f2f12); color: light-dark(#9a6100, #ffd480) }
.status-pill.archived { background: light-dark(#f1f5f9, #2a3340); color: light-dark(#475569, #cbd5e1) }
.meta { margin: 0; font-size: 13px; color: var(--muted); overflow-wrap: anywhere }
.card-actions, .actions { display: flex; flex-wrap: wrap; gap: 8px; align-items: center }
.empty-note { margin: 0; padding: 16px; border: 1px dashed var(--border); border-radius: 10px; color: var(--muted); font-size: 14px; text-align: center }
button { font: inherit; min-height: 40px; padding: 6px 12px; border: 1px solid var(--border); border-radius: 8px; background: var(--surface); color: var(--ink); cursor: pointer }
button.mini { min-height: 34px; padding: 4px 10px; font-size: 13px }
button.primary { background: var(--action-bg, #315ed0); border-color: transparent; color: #fff; font-weight: 600 }
@media (max-width: 640px) { .cond-row { grid-template-columns: 1fr 1fr } }
</style>
