import {inject, onBeforeUnmount, onMounted, provide, ref, type InjectionKey} from 'vue'
import {publishedModels, supportsFiveDayPrediction, type PublishedModel} from '../../api/predictions'
import type {Summary} from '../../api/market'
import type {MarketPreparation} from '../../api/watchlist'

const preparationLabels: Record<MarketPreparation,string> = {
  MODEL_UNAVAILABLE:'AKShare 预测数据已备好，暂缺适用模型',
  INSUFFICIENT_HISTORY:'可用历史数据不足 60 个交易日',
  CALENDAR_UNAVAILABLE:'未来交易日待核验',
  UNSCHEDULED:'等待后台安排日线，稍后刷新行情状态',
  PREPARING:'后台正在准备日线，稍后刷新行情状态',
  RETRYING:'取数暂未成功，系统将自动重试',
  SOURCE_UNAVAILABLE:'数据源暂不可用，请稍后刷新行情状态',
  FAILED:'日线准备未完成，请稍后刷新行情状态',
  COMPLETED:'行情任务已完成，等待可用日线或核对更新状态',
  STATUS_UNAVAILABLE:'暂无法查询准备进度，请稍后刷新行情状态',
}

const forecastReadiness = {
  READY:'五日预测输入已就绪',
  CHECK_ON_SUBMIT:'行情已准备，提交时核验复权和交易日历',
  NO_DATA:'等待首份日线，行情就绪后可重新检查',
  INSUFFICIENT_HISTORY:'有效日线不足 60 个交易日或历史窗口不完整',
  STALE:'行情待更新，更新后可重新检查',
  CALENDAR_UNAVAILABLE:'交易日历暂无法核验',
  UNAVAILABLE:'预测行情暂不可用',
}

function createCatalog() {
  const models = ref<PublishedModel[]>([])
  const loading = ref(true)
  const failed = ref(false)
  let generation = 0
  async function reload() {
    const current = ++generation
    loading.value = true
    failed.value = false
    try {
      const result = await publishedModels()
      if (!Array.isArray(result?.items)) throw new Error("Invalid model list")
      if (current === generation) models.value = result.items
    } catch {
      if (current === generation) failed.value = true
    } finally {
      if (current === generation) loading.value = false
    }
  }
  onMounted(() => void reload())
  onBeforeUnmount(() => {generation++})
  function supports(id: string) {
    return !loading.value && !failed.value && models.value.some(model => supportsFiveDayPrediction(model, id))
  }
  function canSubmit(id: string, quote?: Summary) {
    if(/^HK[0-9]{5}$/.test(id))return quote?.state==="AVAILABLE"&&quote.forecastReadiness==="READY"
    if (!supports(id) || quote?.state !== 'AVAILABLE') return false
    return !quote.forecastReadiness || quote.forecastReadiness === 'READY' || quote.forecastReadiness === 'CHECK_ON_SUBMIT'
  }
  function reason(id: string, quote?: Summary, preparation?: MarketPreparation) {
    if(id.startsWith("HK"))return canSubmit(id,quote)?"港股实验预测":"加入自选后等待补齐最近60个港股交易日的日线和交易日历"
    const pilotStatus=preparation==='MODEL_UNAVAILABLE'||preparation==='INSUFFICIENT_HISTORY'||preparation==='CALENDAR_UNAVAILABLE'
    if(pilotStatus&&quote?.state!=='AVAILABLE')return preparationLabels[preparation]
    if (loading.value) return '正在检查预测能力'
    if (failed.value) return '暂无法确认预测模型'
    if (!supports(id)) return '暂无支持该股票的已发布五日模型'
    const readiness = quote?.forecastReadiness ?? quote?.state
    if (preparation && !pilotStatus && (!readiness || readiness === 'NO_DATA' || readiness === 'STALE')) {
      const label = preparationLabels[preparation]
      if (label) return label
    }
    if (quote?.forecastReadiness) return forecastReadiness[quote.forecastReadiness]
    if (quote?.state !== 'AVAILABLE') return '暂缺已发布日线'
    return '支持五日预测，提交前核验行情'
  }
  return {loading, failed, reload, supports, canSubmit, reason}
}

const homeCatalog: InjectionKey<ReturnType<typeof createCatalog>> = Symbol('home forecast catalog')
export function provideHomePredictionCatalog() {
  const catalog = createCatalog()
  provide(homeCatalog, catalog)
  return catalog
}
export function usePredictionCatalog() {
  return inject(homeCatalog, null) ?? createCatalog()
}

export function quoteAvailability(quote?: Summary) {
  if (quote?.state === 'UNAVAILABLE') return '行情暂不可用'
  if (quote?.state !== 'AVAILABLE') return '暂缺已发布日线'
  if (quote.freshness === 'STALE') return '可看日线 · 行情待更新'
  if (quote.freshness === 'UNKNOWN') return '可看日线 · 更新状态待确认'
  return '可看日线 · 已核验近期覆盖'
}
