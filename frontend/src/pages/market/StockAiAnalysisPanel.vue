<script setup lang="ts">
import ReadingPanel from '../../components/ReadingPanel.vue'
import SavedResultNotice from '../../components/SavedResultNotice.vue'
import InfoTip from '../../components/InfoTip.vue'
import { shortVersionId } from '../../components/versionLabel'
import { savedTime } from '../../components/savedTime'
import StockQuestionPanel from './StockQuestionPanel.vue'
import {
  buildSummaryView,
  evidenceRefLabel,
  formatAnalysisPrice,
  humanizeAnalysisText,
  parseAnalysisClauses,
  splitRiskItems,
} from './stockAnalysisView'
import { ref, computed, watch, onBeforeUnmount } from 'vue'
import { useAuthStore } from '../../stores/auth'
import { ApiError } from '../../api/auth'
import {
  analyses,
  generateAnalysis,
  predictionOptions,
  type PredictionOptions,
  type AnalysisList,
  type AnalysisInput,
  type AnalysisAttempt,
} from '../../api/analyses'

const props = defineProps<{
  instrumentId: string
  stockName?: string
  rangeFrom: string
  rangeTo: string
  marketVersionId: string | null
  hasBars: boolean
}>()

const auth = useAuthStore()
const view = ref<AnalysisList | null>(null)
const loading = ref(false)
const generating = ref(false)
const error = ref('')
const pending = ref<AnalysisInput | null>(null)
const attempt = ref<AnalysisAttempt | null>(null)
const selected = ref('')
const page = ref(1)
const choices = ref<PredictionOptions | null>(null)
const choicePage = ref(1)
const choiceLoading = ref(false)
const choiceError = ref('')
const selectedPrediction = ref('')
const knownChoices = ref(new Set<string>())
const historyFrom = ref(props.rangeFrom)
const historyTo = ref(props.rangeTo)
let generation = 0
let choiceGeneration = 0

const result = computed(
  () => view.value?.items.find((x) => x.analysisId === selected.value) || view.value?.items[0] || null,
)
const busy = computed(() => loading.value || generating.value)
const failure = computed(() => {
  const code = attempt.value?.errorCode
  if (!code) return ''
  if (code === 'AI_SERVICE_FROZEN') return 'AI分析服务已暂停，需管理员检查云端服务状态。'
  if (code === 'AI_OUTPUT_INVALID' || code === 'ANALYSIS_EVIDENCE_INVALID') {
    return '返回的分析未通过数据核对，可明确重试。'
  }
  if (code === 'AI_RATE_LIMITED') return '云端请求受到频率限制，请稍后重试。'
  return '本次AI分析未完成，行情与已有分析仍保留。'
})
const oldVersion = computed(() => result.value && result.value.context.marketVersionId !== props.marketVersionId)
const resultPrediction = computed(() => result.value?.context.prediction || null)
const differentSelection = computed(
  () => !!result.value && (resultPrediction.value?.predictionId || '') !== selectedPrediction.value,
)
const unavailableSelection = computed(
  () =>
    !!selectedPrediction.value &&
    !pending.value &&
    (choiceLoading.value || !!choiceError.value || !knownChoices.value.has(selectedPrediction.value)),
)
const summary = computed(() => buildSummaryView(result.value?.context.facts))
const hasSummary = computed(
  () => !!(summary.value.close || summary.value.ma || summary.value.macd || summary.value.rsi),
)
const stockLabel = computed(() =>
  props.stockName && props.stockName !== props.instrumentId
    ? `${props.stockName} · ${props.instrumentId}`
    : props.instrumentId,
)
const predictionSteps = computed(() => {
  const facts = result.value?.context.facts || {}
  return [1, 2, 3, 4, 5].map((step) => ({
    step,
    date: facts[`PRED_D${step}`] || '—',
    rawPrice: facts[`PRED_P${step}`] || '',
    displayPrice: formatAnalysisPrice(facts[`PRED_P${step}`]),
  }))
})

async function loadChoices(turn = generation) {
  if (!auth.profile) return
  const request = ++choiceGeneration
  choiceLoading.value = true
  choiceError.value = ''
  try {
    const data = await predictionOptions(props.instrumentId, choicePage.value)
    if (turn === generation && request === choiceGeneration) {
      choices.value = data
      data.items.forEach((x) => knownChoices.value.add(x.predictionId))
    }
  } catch (e) {
    if (turn === generation && request === choiceGeneration) {
      choiceError.value = '预测候选查询失败：' + (e as Error).message
    }
  } finally {
    if (turn === generation && request === choiceGeneration) choiceLoading.value = false
  }
}

function moveChoices(delta: number) {
  choicePage.value += delta
  void loadChoices()
}

function currentInput(operationId: string): AnalysisInput {
  return {
    operationId,
    instrumentId: props.instrumentId,
    from: props.rangeFrom,
    to: props.rangeTo,
    marketVersionId: props.marketVersionId!,
    predictionId: selectedPrediction.value || null,
  }
}

function requestKey() {
  return (
    'aistock:stock-analysis-request:' +
    JSON.stringify([auth.profile?.userId, props.instrumentId, props.rangeFrom, props.rangeTo])
  )
}

function saveRequest(input: AnalysisInput | null) {
  pending.value = input
  if (!auth.profile) return
  try {
    if (input) sessionStorage.setItem(requestKey(), JSON.stringify(input))
    else sessionStorage.removeItem(requestKey())
  } catch {}
}

function restoreRequest(): AnalysisInput | null {
  if (!auth.profile) return null
  try {
    const input = JSON.parse(sessionStorage.getItem(requestKey()) || 'null') as AnalysisInput | null
    if (
      input &&
      input.instrumentId === props.instrumentId &&
      input.from === props.rangeFrom &&
      input.to === props.rangeTo &&
      typeof input.operationId === 'string' &&
      typeof input.marketVersionId === 'string' &&
      (input.predictionId == null || typeof input.predictionId === 'string')
    ) {
      return input
    }
  } catch {}
  return null
}

function applyAttempt(a: AnalysisAttempt | null) {
  attempt.value = a
  if (a?.state === 'RUNNING' && !pending.value && a.marketVersionId && a.instrumentId && a.from && a.to) {
    saveRequest({
      operationId: a.operationId,
      instrumentId: a.instrumentId,
      marketVersionId: a.marketVersionId,
      from: a.from,
      to: a.to,
      predictionId: a.predictionId || null,
    })
    selectedPrediction.value = a.predictionId || ''
  }
  if (a && pending.value?.operationId === a.operationId && a.state !== 'RUNNING') saveRequest(null)
}

async function refresh(turn = generation) {
  if (!auth.profile || !props.rangeFrom || !props.rangeTo) return
  loading.value = true
  error.value = ''
  try {
    const v = await analyses(props.instrumentId, historyFrom.value, historyTo.value, page.value)
    if (turn !== generation) return
    view.value = v
    applyAttempt(v.latestAttempt)
    if (!v.items.some((x) => x.analysisId === selected.value)) selected.value = v.items[0]?.analysisId || ''
  } catch (e) {
    if (turn === generation) error.value = '查询失败：' + (e as Error).message
  } finally {
    if (turn === generation) loading.value = false
  }
}

async function generate() {
  if (
    busy.value ||
    unavailableSelection.value ||
    !auth.profile ||
    (!pending.value && (!props.hasBars || !props.marketVersionId))
  ) {
    return
  }
  const turn = generation
  generating.value = true
  error.value = ''
  const input = pending.value || currentInput(crypto.randomUUID())
  saveRequest(input)
  try {
    const a = await generateAnalysis(input)
    if (turn !== generation) return
    applyAttempt(a)
    if (a.state === 'SUCCEEDED') {
      historyFrom.value = props.rangeFrom
      historyTo.value = props.rangeTo
      page.value = 1
      selected.value = ''
      await refresh(turn)
    }
  } catch (e) {
    if (turn === generation) {
      error.value = '生成未完成：' + (e as Error).message
      if (
        e instanceof ApiError &&
        [
          'AI_BUSY',
          'AI_REQUEST_INVALID',
          'ANALYSIS_EVIDENCE_INVALID',
          'AI_NOT_CONFIGURED',
          'RESOURCE_NOT_FOUND',
          'MARKET_VERSION_UNAVAILABLE',
          'ANALYSIS_PREDICTION_INVALID',
        ].includes(e.code)
      ) {
        saveRequest(null)
      }
    }
  } finally {
    if (turn === generation) generating.value = false
  }
}

function movePage(delta: number) {
  page.value += delta
  selected.value = ''
  void refresh()
}

watch(
  () => [props.instrumentId, props.rangeFrom, props.rangeTo, auth.profile?.userId],
  () => {
    generation++
    historyFrom.value = props.rangeFrom
    historyTo.value = props.rangeTo
    view.value = null
    pending.value = restoreRequest()
    attempt.value = null
    selected.value = ''
    page.value = 1
    error.value = ''
    loading.value = false
    generating.value = false
    choices.value = null
    choicePage.value = 1
    choiceLoading.value = false
    choiceError.value = ''
    selectedPrediction.value = pending.value?.predictionId || ''
    knownChoices.value = new Set()
    void refresh(generation)
    void loadChoices(generation)
  },
  { immediate: true },
)

onBeforeUnmount(() => {
  generation++
  choiceGeneration++
})

const titles: Record<string, string> = {
  overview: '行情概览',
  readout: '指标解读',
  risk: '风险与限制',
}

function sectionTitle(kind: string): string {
  if (kind === 'readout' && resultPrediction.value) return '指标与预测解读'
  return titles[kind] || kind
}

function paragraphClauses(kind: string, text: string) {
  return parseAnalysisClauses(text, kind === 'readout')
}

function riskLines(text: string) {
  return splitRiskItems(text)
}

function time(value: string) {
  return savedTime(value)
}
</script>

<template>
  <section class="ai-panel" aria-labelledby="stock-ai-heading">
    <ReadingPanel />

    <header class="panel-head">
      <div class="title-block">
        <div class="title-line">
          <h2 id="stock-ai-heading">AI股票分析</h2>
          <InfoTip label="AI分析说明">
            <p>分析绑定生成时的行情版本，刷新仅查询已保存记录，点击生成才调用 AI。</p>
            <p>展示数值已按阅读习惯收短，完整精度与依据编号保留在下方“查看分析依据”。分析仅供辅助参考。</p>
          </InfoTip>
        </div>
        <p class="subtitle">基于已保存行情版本 · 仅点击生成时调用 AI · 仅供辅助参考</p>
      </div>
      <div class="actions">
        <button data-refresh :disabled="busy || !auth.profile" @click="refresh()">刷新分析记录</button>
        <button
          data-testid="generate-analysis"
          class="primary"
          :disabled="
            busy ||
            unavailableSelection ||
            !auth.profile ||
            (!pending && (!hasBars || !marketVersionId || view?.configured === false))
          "
          @click="generate"
        >
          {{
            generating
              ? '正在生成…'
              : pending
                ? '核对原请求（可能继续处理）'
                : result
                  ? '基于当前行情生成分析'
                  : '生成AI分析'
          }}
        </button>
      </div>
    </header>

    <div class="control-strip">
      <div class="control-row prediction-row">
        <label class="inline-field grow" for="ai-prediction-select">
          <span class="field-label">引用预测</span>
          <select
            id="ai-prediction-select"
            data-testid="prediction-choice"
            v-model="selectedPrediction"
            :disabled="busy || !!pending || choiceLoading"
          >
            <option value="">不引用预测，仅分析行情</option>
            <option
              v-if="selectedPrediction && !choices?.items.some((x) => x.predictionId === selectedPrediction)"
              :value="selectedPrediction"
            >
              已保留选择（当前页未列出）
            </option>
            <option v-for="option in choices?.items || []" :key="option.predictionId" :value="option.predictionId">
              原点 {{ option.originDate }} · 目标 {{ option.targetFrom }} 至 {{ option.targetTo }} ·
              {{ option.artifactId }} · {{ time(option.createdAt) }}
            </option>
          </select>
        </label>
        <button
          data-testid="refresh-predictions"
          class="compact-btn"
          :disabled="busy || choiceLoading || !!pending || !auth.profile"
          @click="loadChoices()"
        >
          刷新预测候选
        </button>
      </div>

      <div
        v-if="choiceLoading || choiceError || (choices && !choices.total) || (choices && choices.total > choices.size)"
        class="control-meta"
      >
        <span v-if="choiceLoading" role="status" class="muted-text">正在查询本人同股票预测…</span>
        <span v-else-if="choiceError" role="status" class="error-inline">
          {{ choiceError }}；可明确选择不引用预测，继续行情分析。
        </span>
        <span v-else-if="choices && !choices.total" class="muted-text">
          尚无本人同股票的可引用成功预测，可直接分析行情。
        </span>
        <div v-if="choices && choices.total > choices.size" class="pager-inline">
          <button
            class="compact-btn"
            :disabled="choiceLoading || busy || !!pending || choicePage === 1"
            @click="moveChoices(-1)"
          >
            上一页候选
          </button>
          <span class="muted-text">候选第{{ choicePage }}页</span>
          <button
            class="compact-btn"
            :disabled="choiceLoading || busy || !!pending || choicePage * choices.size >= choices.total"
            @click="moveChoices(1)"
          >
            下一页候选
          </button>
        </div>
      </div>

      <div class="control-row history-row">
        <span class="field-label">过往记录</span>
        <div class="date-range">
          <input
            aria-label="过往分析起始日期"
            data-testid="history-from"
            v-model="historyFrom"
            type="date"
            :disabled="busy || !!pending"
          />
          <span class="muted-text">至</span>
          <input
            aria-label="过往分析结束日期"
            data-testid="history-to"
            v-model="historyTo"
            type="date"
            :disabled="busy || !!pending"
          />
        </div>
        <button
          data-testid="query-history"
          class="compact-btn"
          :disabled="busy || !!pending || !auth.profile || !historyFrom || !historyTo || historyFrom > historyTo"
          @click="page = 1; selected = ''; refresh()"
        >
          查询过往分析
        </button>
        <span class="range-hint">仅筛选历史记录，生成仍用上方行情范围</span>
      </div>
    </div>

    <div
      v-if="!hasBars || view?.configured === false || error || generating || pending || failure"
      class="status-stack"
    >
      <p v-if="!hasBars" class="status-note">此范围没有有效行情，暂不能生成分析。</p>
      <p v-if="view?.configured === false" role="status" class="status-note">AI分析尚未配置，行情仍可查看。</p>
      <p v-if="error" role="alert" class="status-note is-error">{{ error }}</p>
      <p v-if="generating" role="status" class="status-note is-info">正在核对数据并生成分析，请稍候。</p>
      <p v-else-if="pending" role="status" class="status-note is-info">
        原请求状态尚未确认。可离开本页，返回相同股票和日期范围后刷新分析记录。
      </p>
      <p v-if="failure" role="status" class="status-note is-warn">{{ failure }}</p>
    </div>

    <template v-if="result">
      <SavedResultNotice
        :label="oldVersion ? '历史分析 · 使用旧行情版本' : '已保存分析'"
        :saved-at="result.createdAt"
      >
        <span class="basis-pill">行情截至 {{ result.context.facts.AS_OF }}</span>
        <span class="basis-pill">{{ result.context.provider }} · 未复权</span>
        <span class="basis-pill" :title="result.context.marketVersionId">
          行情编号 {{ shortVersionId(result.context.marketVersionId) }}
        </span>
        <template #actions>
          <a href="#stock-daily-heading" class="inline-link">查看当前日线 →</a>
        </template>
      </SavedResultNotice>

      <div v-if="view && view.items.length > 1" class="record-switcher">
        <label for="saved-analysis-select">切换已保存分析</label>
        <select id="saved-analysis-select" v-model="selected">
          <option v-for="item in view.items" :key="item.analysisId" :value="item.analysisId">
            {{ time(item.createdAt) }}
          </option>
        </select>
      </div>

      <p v-if="differentSelection" class="warning">
        当前选择与这份已保存分析不同；以下内容仍使用保存时的预测依据，选择不会重新生成。
      </p>

      <section v-if="hasSummary" class="summary-strip" aria-label="核心指标速览">
        <div v-if="summary.close" class="summary-card" :title="summary.close.raw">
          <div class="card-top">
            <span class="card-label">收盘价</span>
            <span class="tone-pill muted">未复权</span>
          </div>
          <div class="card-value num">{{ summary.close.value }}<span class="unit">元</span></div>
          <div class="card-sub">截至 {{ summary.close.asOf || '—' }}</div>
        </div>

        <div v-if="summary.ma" class="summary-card">
          <div class="card-top">
            <span class="card-label">均线位置</span>
            <span class="tone-pill" :class="summary.ma.tone">{{ summary.ma.badge }}</span>
          </div>
          <div class="ma-chips">
            <div v-for="chip in summary.ma.chips" :key="chip.label" class="ma-chip" :title="chip.raw">
              <span class="chip-name">{{ chip.label }}</span>
              <span class="chip-val num">{{ chip.value }}</span>
            </div>
          </div>
        </div>

        <div v-if="summary.macd" class="summary-card">
          <div class="card-top">
            <span class="card-label">MACD 动能</span>
            <span class="tone-pill" :class="summary.macd.tone">{{ summary.macd.badge }}</span>
          </div>
          <div v-if="summary.macd.subBadge" class="card-sub strong-sub">{{ summary.macd.subBadge }}</div>
          <div v-if="summary.macd.items.length" class="mini-kv-row">
            <span v-for="item in summary.macd.items" :key="item.label" :title="item.raw">
              {{ item.label }} <strong class="num">{{ item.value }}</strong>
            </span>
          </div>
        </div>

        <div v-if="summary.rsi" class="summary-card" :title="summary.rsi.raw">
          <div class="card-top">
            <span class="card-label">RSI14 强弱</span>
            <span class="tone-pill" :class="summary.rsi.tone">{{ summary.rsi.badge }}</span>
          </div>
          <div class="card-value num">{{ summary.rsi.value }}</div>
          <div v-if="summary.rsi.percent !== null" class="rsi-bar-wrap" aria-hidden="true">
            <div class="rsi-track">
              <span class="rsi-mark" style="left: 30%" />
              <span class="rsi-mark" style="left: 70%" />
              <span class="rsi-dot" :style="{ left: `${summary.rsi.percent}%` }" />
            </div>
            <div class="rsi-scale">
              <span>0</span><span>30</span><span>70</span><span>100</span>
            </div>
          </div>
        </div>
      </section>

      <section v-if="resultPrediction" class="prediction-card" aria-label="本次引用的预测">
        <div class="card-head-row">
          <div>
            <h3>本次引用的预测</h3>
            <p class="card-head-meta">
              原点 {{ resultPrediction.originDate }} · 模型 {{ resultPrediction.artifactId }} ·
              {{
                resultPrediction.verificationVersionId
                  ? `验证版本 ${shortVersionId(resultPrediction.verificationVersionId)}`
                  : '尚无有效验证版本'
              }}
            </p>
          </div>
          <a
            :href="'/predictions?predictionId=' + encodeURIComponent(resultPrediction.predictionId)"
            class="inline-link"
          >
            查看原预测 →
          </a>
        </div>
        <div class="pred-grid">
          <div v-for="item in predictionSteps" :key="item.step" class="pred-cell" :title="item.rawPrice">
            <span class="pred-day">D{{ item.step }} · {{ item.date }}</span>
            <strong class="pred-price num">{{ item.displayPrice }}</strong>
          </div>
        </div>
        <p class="pred-caption">目标日预测参考价格，非实际行情，不与历史未复权价格直接拼接收益。</p>
      </section>

      <div class="sections-stack">
        <article
          v-for="paragraph in result.paragraphs"
          :key="paragraph.kind"
          class="analysis-card"
          :class="'kind-' + paragraph.kind"
        >
          <div class="section-title-row">
            <h3>{{ sectionTitle(paragraph.kind) }}</h3>
            <span v-if="paragraph.kind === 'overview'" class="stock-pill">{{ stockLabel }}</span>
          </div>

          <ul v-if="paragraph.kind === 'risk'" class="risk-list">
            <li v-for="(line, idx) in riskLines(paragraph.text)" :key="idx">
              <p>{{ line }}</p>
            </li>
          </ul>

          <div v-else-if="paragraph.kind === 'readout'" class="clause-list">
            <div
              v-for="(clause, idx) in paragraphClauses(paragraph.kind, paragraph.text)"
              :key="idx"
              class="clause-row"
            >
              <span v-if="clause.label" class="clause-badge">{{ clause.label }}</span>
              <div class="clause-content">
                <p class="clause-main">{{ clause.main }}</p>
                <p v-if="clause.note" class="clause-note">{{ clause.note }}</p>
              </div>
            </div>
          </div>

          <div v-else class="overview-body">
            <p
              v-for="(clause, idx) in paragraphClauses(paragraph.kind, paragraph.text)"
              :key="idx"
              class="overview-lead"
            >
              {{ clause.main }}<span v-if="clause.note" class="overview-note">（{{ clause.note }}）</span>
            </p>
          </div>

          <div v-if="paragraph.refs.length" class="ref-row">
            <span class="ref-prefix">依据</span>
            <span v-for="refKey in paragraph.refs" :key="refKey" class="ref-chip" :title="refKey">
              {{ evidenceRefLabel(refKey) }}
            </span>
          </div>
        </article>
      </div>

      <details class="evidence-details">
        <summary>查看分析依据与原始精度</summary>
        <dl class="evidence-grid">
          <div class="ev-item">
            <dt>所选范围</dt>
            <dd>{{ result.context.from }} 至 {{ result.context.to }}</dd>
          </div>
          <div class="ev-item">
            <dt>行情版本</dt>
            <dd>{{ result.context.marketVersionId }}</dd>
          </div>
          <template v-if="resultPrediction">
            <div class="ev-item">
              <dt>引用预测编号 ／ 输入版本</dt>
              <dd>{{ resultPrediction.predictionId }} ／ {{ resultPrediction.inputVersionId }}</dd>
            </div>
            <div class="ev-item">
              <dt>预测原始行情版本 ／ 模型依据</dt>
              <dd>
                {{ resultPrediction.rawVersionId }} ／ {{ resultPrediction.manifestHash }} ／
                {{ resultPrediction.checkpointHash }}
              </dd>
            </div>
          </template>
          <div class="ev-item">
            <dt>指标公式 ／ 提示词版本</dt>
            <dd>{{ result.context.formulaVersion }} ／ {{ result.context.promptVersion }}</dd>
          </div>
          <div class="ev-item">
            <dt>文本模型 ／ 生成时间</dt>
            <dd>{{ result.context.providerModel }} ／ {{ time(result.createdAt) }}</dd>
          </div>
          <div v-for="(value, key) in result.context.facts" :key="key" class="ev-item">
            <dt>{{ evidenceRefLabel(String(key)) }}（{{ key }}）</dt>
            <dd>{{ value }}</dd>
          </div>
        </dl>
      </details>

      <StockQuestionPanel :analysis-id="result.analysisId" :instrument-id="instrumentId" />
    </template>

    <p v-else-if="!busy && !failure && !error" class="empty-hint">
      还没有此范围的分析记录，可以点击右上角生成；先生成或选择一份已保存分析，再继续提问。
    </p>

    <div v-if="view && view.total > 10" class="actions pagination">
      <button :disabled="busy || page === 1" @click="movePage(-1)">上一页</button>
      <span class="muted-text">第{{ page }}页</span>
      <button :disabled="busy || page * 10 >= view.total" @click="movePage(1)">下一页</button>
    </div>
  </section>
</template>

<style scoped>
.ai-panel {
  margin-top: 24px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: 14px;
  padding: 20px 24px 24px;
}

.ai-panel > :deep(.reading-bar) {
  margin: 0 0 10px;
  display: flex;
  justify-content: flex-end;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.ai-panel > :deep(.reading-bar button) {
  min-height: 30px;
  padding: 4px 10px;
  font-size: 12px;
  color: var(--muted);
  border: 1px solid var(--border);
  border-radius: 6px;
  background: transparent;
}

.ai-panel > :deep(.reading-bar button:hover) {
  color: var(--accent);
  border-color: var(--accent);
}

.panel-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px 16px;
  margin-bottom: 14px;
}

.title-line {
  display: flex;
  align-items: center;
  gap: 4px;
}

h2 {
  font-size: 20px;
  font-weight: 700;
  margin: 0;
  color: var(--ink);
}

.subtitle {
  margin: 2px 0 0;
  font-size: 12.5px;
  color: var(--muted);
}

h3 {
  font-size: 15px;
  font-weight: 700;
  margin: 0;
  color: var(--ink);
}

.actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.control-strip {
  background: var(--canvas);
  border: 1px solid var(--border);
  border-radius: 10px;
  padding: 12px 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.control-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 10px;
}

.inline-field {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.inline-field.grow {
  flex: 1 1 320px;
}

.field-label {
  font-size: 13px;
  font-weight: 600;
  color: var(--muted);
  white-space: nowrap;
}

.inline-field select {
  flex: 1 1 auto;
  min-width: 0;
  width: 100%;
  min-height: 36px;
  padding: 6px 10px;
  font-size: 13.5px;
}

.date-range {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.date-range input {
  font: inherit;
  font-size: 13.5px;
  padding: 6px 10px;
  min-height: 36px;
  box-sizing: border-box;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: light-dark(white, #172231);
  color: var(--ink);
}

.history-row {
  padding-top: 10px;
  border-top: 1px solid var(--border);
}

.range-hint {
  font-size: 12px;
  color: var(--muted);
}

.control-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  font-size: 12.5px;
}

.pager-inline {
  display: flex;
  align-items: center;
  gap: 8px;
}

.muted-text {
  font-size: 12.5px;
  color: var(--muted);
}

.error-inline {
  font-size: 12.5px;
  color: #b42318;
}

button,
select {
  font: inherit;
  min-height: 40px;
  padding: 7px 14px;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: light-dark(white, #172231);
  color: var(--ink);
}

button.compact-btn {
  min-height: 36px;
  padding: 5px 12px;
  font-size: 13px;
}

button {
  cursor: pointer;
}

button.primary {
  background: var(--action-bg, var(--accent));
  border-color: transparent;
  color: white;
  font-weight: 600;
}

button:disabled,
select:disabled,
input:disabled {
  opacity: 0.58;
  cursor: default;
}

button:focus-visible,
summary:focus-visible,
select:focus-visible,
input:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: 2px;
}

.status-stack {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: 12px;
}

.status-note {
  margin: 0;
  padding: 9px 12px;
  border-radius: 8px;
  font-size: 13.5px;
  background: var(--canvas);
  color: var(--muted);
  border: 1px solid var(--border);
}

.status-note.is-info {
  border-color: color-mix(in srgb, var(--accent) 35%, var(--border));
  color: var(--ink);
}

.status-note.is-warn {
  border-color: color-mix(in srgb, #d97706 40%, var(--border));
  color: light-dark(#92400e, #fcd34d);
}

.status-note.is-error {
  border-color: color-mix(in srgb, #dc2626 40%, var(--border));
  color: light-dark(#b42318, #fca5a5);
}

.basis-pill {
  font-size: 12.5px;
  color: var(--muted);
}

.inline-link {
  color: var(--accent);
  font-size: 13px;
  font-weight: 600;
  text-decoration: none;
  white-space: nowrap;
}

.inline-link:hover {
  text-decoration: underline;
}

.record-switcher {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin: 8px 0 12px;
  font-size: 13px;
  color: var(--muted);
}

.record-switcher select {
  min-height: 36px;
  padding: 4px 10px;
  font-size: 13px;
}

.warning {
  margin: 10px 0 12px;
  padding: 8px 12px;
  border-left: 3px solid var(--accent);
  background: var(--canvas);
  border-radius: 0 8px 8px 0;
  font-size: 13px;
  color: var(--ink);
}

.summary-strip {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(190px, 1fr));
  gap: 10px;
  margin: 14px 0;
}

.summary-card {
  border: 1px solid var(--border);
  border-radius: 10px;
  padding: 12px 14px;
  background: light-dark(white, #172231);
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}

.card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  flex-wrap: wrap;
}

.card-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--muted);
}

.card-value {
  font-size: 22px;
  font-weight: 700;
  color: var(--ink);
  line-height: 1.25;
}

.unit {
  font-size: 13px;
  font-weight: 500;
  color: var(--muted);
  margin-left: 3px;
}

.card-sub {
  font-size: 12px;
  color: var(--muted);
}

.strong-sub {
  color: var(--ink);
  font-weight: 600;
}

.num {
  font-variant-numeric: tabular-nums;
}

.tone-pill {
  display: inline-flex;
  align-items: center;
  padding: 2px 7px;
  border-radius: 999px;
  font-size: 11.5px;
  font-weight: 600;
  white-space: nowrap;
}

.tone-pill.info {
  background: color-mix(in srgb, var(--accent) 12%, transparent);
  color: var(--accent);
}

.tone-pill.caution {
  background: color-mix(in srgb, #d97706 14%, transparent);
  color: light-dark(#9a3412, #fdba74);
}

.tone-pill.neutral {
  background: var(--canvas);
  color: var(--ink);
}

.tone-pill.muted {
  background: var(--canvas);
  color: var(--muted);
}

.ma-chips {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.ma-chip {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  font-size: 13px;
  color: var(--ink);
}

.chip-name {
  color: var(--muted);
  font-size: 12px;
}

.chip-val {
  font-weight: 600;
}

.mini-kv-row {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 10px;
  font-size: 12px;
  color: var(--muted);
}

.mini-kv-row strong {
  color: var(--ink);
  font-weight: 600;
}

.rsi-bar-wrap {
  margin-top: 2px;
}

.rsi-track {
  position: relative;
  height: 6px;
  border-radius: 999px;
  background: linear-gradient(
    90deg,
    color-mix(in srgb, #d97706 24%, var(--canvas)) 0% 30%,
    var(--canvas) 30% 70%,
    color-mix(in srgb, #d97706 24%, var(--canvas)) 70% 100%
  );
  border: 1px solid var(--border);
}

.rsi-mark {
  position: absolute;
  top: -1px;
  bottom: -1px;
  width: 1px;
  background: var(--border);
}

.rsi-dot {
  position: absolute;
  top: 50%;
  width: 10px;
  height: 10px;
  border-radius: 50%;
  background: var(--accent);
  border: 2px solid light-dark(white, #172231);
  transform: translate(-50%, -50%);
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.25);
}

.rsi-scale {
  display: flex;
  justify-content: space-between;
  margin-top: 3px;
  font-size: 10.5px;
  color: var(--muted);
  font-variant-numeric: tabular-nums;
}

.prediction-card {
  margin: 14px 0;
  padding: 14px 16px;
  border: 1px solid color-mix(in srgb, var(--accent) 30%, var(--border));
  border-radius: 10px;
  background: color-mix(in srgb, var(--accent) 4%, light-dark(white, #172231));
}

.card-head-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 10px;
}

.card-head-meta {
  margin: 3px 0 0;
  font-size: 12.5px;
  color: var(--muted);
}

.pred-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(120px, 1fr));
  gap: 8px;
}

.pred-cell {
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 8px 10px;
  background: light-dark(white, #172231);
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.pred-day {
  font-size: 11.5px;
  color: var(--muted);
}

.pred-price {
  font-size: 16px;
  color: var(--ink);
}

.pred-caption {
  margin: 8px 0 0;
  font-size: 12px;
  color: var(--muted);
}

.sections-stack {
  display: flex;
  flex-direction: column;
  gap: 12px;
  margin-top: 12px;
}

.analysis-card {
  border: 1px solid var(--border);
  border-radius: 10px;
  padding: 14px 16px;
  background: light-dark(white, #172231);
}

.analysis-card.kind-overview {
  border-inline-start: 3px solid var(--accent);
}

.analysis-card.kind-risk {
  background: var(--canvas);
  border-inline-start: 3px solid light-dark(#d97706, #f59e0b);
}

.section-title-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}

.stock-pill {
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  background: var(--canvas);
  color: var(--muted);
}

.overview-body {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.overview-lead {
  margin: 0;
  font-size: 15px;
  line-height: 1.7;
  color: var(--ink);
  overflow-wrap: anywhere;
}

.overview-note {
  color: var(--muted);
  font-size: 13.5px;
}

.clause-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.clause-row {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 10px;
  align-items: start;
  padding-top: 10px;
  border-top: 1px dashed var(--border);
}

.clause-row:first-child {
  padding-top: 0;
  border-top: 0;
}

.clause-badge {
  display: inline-flex;
  align-items: center;
  padding: 3px 8px;
  border-radius: 6px;
  font-size: 12px;
  font-weight: 600;
  background: var(--canvas);
  color: var(--ink);
  white-space: nowrap;
  margin-top: 1px;
}

.clause-content {
  min-width: 0;
}

.clause-main {
  margin: 0;
  font-size: 14.5px;
  line-height: 1.6;
  color: var(--ink);
  overflow-wrap: anywhere;
}

.clause-note {
  margin: 2px 0 0;
  font-size: 12px;
  line-height: 1.5;
  color: var(--muted);
}

.risk-list {
  margin: 0;
  padding-left: 18px;
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.risk-list p {
  margin: 0;
  font-size: 13.5px;
  line-height: 1.6;
  color: var(--muted);
}

.ref-row {
  margin-top: 12px;
  padding-top: 8px;
  border-top: 1px solid var(--border);
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.ref-prefix {
  font-size: 11.5px;
  color: var(--muted);
  margin-right: 2px;
}

.ref-chip {
  padding: 2px 7px;
  border-radius: 6px;
  font-size: 11.5px;
  color: var(--muted);
  background: var(--canvas);
}

.evidence-details {
  margin-top: 12px;
  border: 1px solid var(--border);
  border-radius: 10px;
  padding: 0 14px;
  background: var(--canvas);
}

.evidence-details summary {
  cursor: pointer;
  min-height: 40px;
  display: flex;
  align-items: center;
  font-size: 13px;
  font-weight: 600;
  color: var(--muted);
}

.evidence-details[open] summary {
  border-bottom: 1px solid var(--border);
}

.evidence-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 10px 16px;
  padding: 12px 0;
  margin: 0;
}

.ev-item dt {
  font-size: 12px;
  font-weight: 600;
  color: var(--muted);
}

.ev-item dd {
  margin: 2px 0 0;
  font-size: 13px;
  color: var(--ink);
  overflow-wrap: anywhere;
}

.empty-hint {
  margin: 16px 0 0;
  padding: 18px 16px;
  border-radius: 10px;
  border: 1px dashed var(--border);
  text-align: center;
  font-size: 13.5px;
  color: var(--muted);
}

.pagination {
  margin-top: 16px;
  justify-content: flex-end;
}

@media (max-width: 680px) {
  .ai-panel {
    padding: 16px;
  }

  .actions {
    width: 100%;
  }

  .clause-row {
    grid-template-columns: 1fr;
    gap: 4px;
  }

  .clause-badge {
    justify-self: start;
  }

  .inline-field.grow {
    flex-basis: 100%;
  }
}
</style>
