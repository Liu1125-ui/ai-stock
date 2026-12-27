import {beforeEach,expect,it,vi} from 'vitest'
import {flushPromises,mount} from '@vue/test-utils'
import {ApiError} from '../../api/auth'
import * as api from '../../api/portfolioLedger'
import Panel from './PortfolioAnalyticsPanel.vue'

vi.mock('../../api/portfolioLedger',()=>mocks())
function mocks(){
  return {
    portfolioValuations:vi.fn(),portfolioAnalytics:vi.fn(),savePortfolioValuation:vi.fn(),
    portfolioLedger:vi.fn(),portfolioTransactions:vi.fn(),openPortfolioLedger:vi.fn(),appendPortfolioTransaction:vi.fn()
  }
}

const completeValuation:api.PortfolioValuation={
  valuationDate:'2026-09-07',state:'COMPLETE',cashFen:299500,marketValueFen:315000,equityFen:614500,
  positions:[{instrumentId:'SH600030',quantity:100,priceFen:1050,marketValueFen:105000}],missing:[],computedAt:'2026-09-07T10:00:00Z'
}
const incompleteValuation:api.PortfolioValuation={
  valuationDate:'2026-09-08',state:'INCOMPLETE',cashFen:299500,marketValueFen:null,equityFen:null,
  positions:[{instrumentId:'SH600030',quantity:100,priceFen:1050,marketValueFen:105000},{instrumentId:'SZ000002',quantity:100,priceFen:null,marketValueFen:null}],
  missing:[{instrumentId:'SZ000002',reason:'SUSPENDED'}],computedAt:'2026-09-08T10:00:00Z'
}
const analysis:api.PortfolioAnalysis={
  active:true,
  curve:{
    state:'AVAILABLE',reason:null,
    points:[
      {date:'2026-09-07',cashFen:299500,marketValueFen:315000,equityFen:614500,twrIndex:100,returnPercent:0},
      {date:'2026-09-09',cashFen:299500,marketValueFen:320000,equityFen:619500,twrIndex:100.8137,returnPercent:0.8137}
    ],
    startDate:'2026-09-07',endDate:'2026-09-09',twrPercent:0.8137,maxDrawdownPercent:0,netExternalFlowFen:0,
    staleDates:[],incompleteDates:['2026-09-08']
  },
  risk:{
    asOfDate:'2026-09-09',volatilityState:'AVAILABLE',volatilityReason:null,volatilityPercent:2.1794,windowDays:21,
    correlation:{state:'AVAILABLE',reason:null,average:0.4231,pairs:[{a:'SH600030',b:'SZ000002',value:0.4231}]},
    concentration:{state:'AVAILABLE',reason:null,topInstrumentId:'SZ000002',topWeightPercent:75.8621,thresholdPercent:50,concentrationTriggered:true},
    industryRisk:{
      state:'AVAILABLE',reason:null,standard:'证监会行业分类',snapshotDate:'2026-12-14',
      groups:[
        {industry:'K70房地产业',count:1,marketValueFen:140000,weightPercent:44.4444},
        {industry:'J66货币金融服务',count:1,marketValueFen:105000,weightPercent:33.3333}
      ],
      unclassifiedCount:1,unclassifiedValueFen:70000,coveragePercent:77.7778
    },
    maxDrawdownPercent:0.8137,
    notes:['相关性与波动样本较短（20 个日收益率），仅作参考，不构成确定结论。'],
    missing:[]
  },
  attribution:{
    state:'AVAILABLE',reason:null,fromDate:'2026-09-07',toDate:'2026-09-09',
    equityStartFen:614500,equityEndFen:619500,netCashFlowFen:0,netGainFen:5000,
    priceImpactFen:3000,tradeImpactFen:-500,dividendImpactFen:2000,feeImpactFen:-300,correctionImpactFen:800,
    externalFlowFen:0,actualChangeFen:5000,differenceFen:0,reconciled:true
  },
  benchmark:{
    state:'AVAILABLE',reason:null,indexId:'CSI_300',indexName:'沪深300',indexType:'价格指数（不含分红）',
    fromDate:'2026-09-07',toDate:'2026-09-09',commonDates:2,portfolioReturnPercent:0.8137,benchmarkReturnPercent:0.5,excessPercent:0.3137,
    points:[{date:'2026-09-07',portfolioIndex:100,indexClose:'4000'},{date:'2026-09-09',portfolioIndex:100.8137,indexClose:'4020'}]
  }
}

function mountPanel(props:Partial<{owner:string;active:boolean;revision:number}>={}){
  return mount(Panel,{props:{owner:'owner',active:true,revision:0,...props}})
}

beforeEach(()=>{
  vi.resetAllMocks()
  vi.mocked(api.portfolioValuations).mockResolvedValue({points:[completeValuation,incompleteValuation]})
  vi.mocked(api.portfolioAnalytics).mockResolvedValue(analysis)
})

it('shows an inactive hint without calling APIs before the ledger is enabled',async()=>{
  const w=mountPanel({active:false})
  await flushPromises()
  expect(w.get('[data-test="analytics-inactive"]').text()).toContain('启用组合账本后')
  expect(api.portfolioValuations).not.toHaveBeenCalled()
  expect(api.portfolioAnalytics).not.toHaveBeenCalled()
  w.unmount()
})

it('renders valuations, curve, risk, attribution and benchmark with missing data shown without zero',async()=>{
  const w=mountPanel()
  try{
    await flushPromises()
    const records=w.get('[data-test="valuation-records"]').text()
    expect(records).toContain('2026-09-07')
    expect(records).toContain('完整')
    expect(records).toContain('6145.00')
    expect(records).toContain('2026-09-08')
    expect(records).toContain('不完整')
    expect(records).toContain('SZ000002：停牌/非正常交易')
    expect(records).toContain('—')
    expect(w.get('[data-test="curve-twr"]').text()).toBe('0.8137%')
    expect(w.get('[data-test="curve-drawdown"]').text()).toBe('0.0000%')
    expect(w.get('[data-test="curve-points"]').text()).toContain('100.8137')
    expect(w.get('[data-test="curve-incomplete"]').text()).toContain('2026-09-08')
    expect(w.get('[data-test="risk-volatility"]').text()).toBe('2.18%')
    expect(w.get('[data-test="risk-correlation"]').text()).toContain('0.4231')
    expect(w.get('[data-test="risk-concentration"]').text()).toContain('75.8621%')
    expect(w.get('[data-test="risk-concentration"]').text()).toContain('触发集中度提示')
    const industryGroups=w.get('[data-test="risk-industry-groups"]')
    expect(industryGroups.text()).toContain('K70房地产业')
    expect(industryGroups.text()).toContain('1400.00')
    expect(industryGroups.text()).toContain('44.4444%')
    expect(industryGroups.text()).toContain('J66货币金融服务')
    expect(industryGroups.text()).toContain('1050.00')
    expect(industryGroups.text()).toContain('33.3333%')
    expect(industryGroups.element.parentElement?.classList.contains('table-wrap')).toBe(true)
    const industryMeta=w.get('[data-test="risk-industry-meta"]').text()
    expect(industryMeta).toContain('证监会行业分类')
    expect(industryMeta).toContain('2026-12-14')
    expect(industryMeta).toContain('已分类持仓 2 只')
    expect(industryMeta).toContain('未分类 1 只')
    expect(industryMeta).toContain('700.00')
    expect(industryMeta).toContain('77.7778%')
    expect(w.find('[data-test="risk-industry-reason"]').exists()).toBe(false)
    expect(w.get('[data-test="attr-price"]').text()).toBe('30.00')
    expect(w.get('[data-test="attr-fee"]').text()).toBe('-3.00')
    expect(w.get('[data-test="attr-flow"]').text()).toBe('0.00')
    expect(w.get('[data-test="attr-reconciled"]').text()).toContain('已对账（差异 0 分）')
    expect(w.get('[data-test="benchmark-common"]').text()).toBe('2')
    expect(w.get('[data-test="benchmark-excess"]').text()).toBe('0.3137%')
    expect(w.get('[data-test="benchmark-points"]').text()).toContain('4000')
    expect(w.text()).toContain('不构成投资建议')
  }finally{w.unmount()}
})

it('saves a valuation with optional date, reports reuse and keeps the date on failure for retry',async()=>{
  const w=mountPanel()
  try{
    await flushPromises()
    vi.mocked(api.savePortfolioValuation).mockResolvedValue({valuation:completeValuation,reused:false})
    await w.get('[data-test="valuation-save"]').trigger('click')
    await flushPromises()
    expect(api.savePortfolioValuation).toHaveBeenCalledWith(undefined)
    expect(w.get('[data-test="valuation-notice"]').text()).toContain('2026-09-07 估值已保存：完整')

    vi.mocked(api.savePortfolioValuation).mockResolvedValue({valuation:completeValuation,reused:true})
    await w.get('[data-test="valuation-date"]').setValue('2026-09-07')
    await w.get('[data-test="valuation-save"]').trigger('click')
    await flushPromises()
    expect(api.savePortfolioValuation).toHaveBeenLastCalledWith('2026-09-07')
    expect(w.get('[data-test="valuation-notice"]').text()).toContain('复用已保存结果')

    vi.mocked(api.savePortfolioValuation).mockRejectedValueOnce(new ApiError('PORTFOLIO_VALUATION_DATE_INVALID','所选日期不是沪深交易日',422))
      .mockResolvedValueOnce({valuation:completeValuation,reused:false})
    await w.get('[data-test="valuation-date"]').setValue('2026-09-12')
    await w.get('[data-test="valuation-save"]').trigger('click')
    await flushPromises()
    expect(w.get('[data-test="valuation-error"]').text()).toContain('所选日期不是沪深交易日')
    expect((w.get('[data-test="valuation-date"]').element as HTMLInputElement).value).toBe('2026-09-12')
    await w.get('[data-test="valuation-save"]').trigger('click')
    await flushPromises()
    expect(api.savePortfolioValuation).toHaveBeenLastCalledWith('2026-09-12')
    expect(w.find('[data-test="valuation-error"]').exists()).toBe(false)
  }finally{w.unmount()}
})

it('hides incomparable numbers when curve, risk, attribution or benchmark are unavailable',async()=>{
  vi.mocked(api.portfolioAnalytics).mockResolvedValue({
    active:true,
    curve:{...analysis.curve!,state:'INSUFFICIENT',reason:'至少需要两个完整估值日才能计算区间收益与回撤',twrPercent:null,maxDrawdownPercent:null,points:[],staleDates:['2026-09-08'],incompleteDates:[]},
    risk:{...analysis.risk!,volatilityState:'INSUFFICIENT',volatilityReason:'共同有效交易日不足 21 个（实际 2 个），样本不足不输出结论',volatilityPercent:null,
      correlation:{state:'NOT_APPLICABLE',reason:'仅一只持仓，无需计算相关性',average:null,pairs:[]},
      concentration:{state:'UNAVAILABLE',reason:'当前无持仓，无法计算集中度',topInstrumentId:null,topWeightPercent:null,thresholdPercent:50,concentrationTriggered:null},
      industryRisk:{state:'UNAVAILABLE',reason:'行情服务行业分类暂不可用，未计算行业风险',standard:null,snapshotDate:null,
        groups:[],unclassifiedCount:0,unclassifiedValueFen:0,coveragePercent:null},
      maxDrawdownPercent:null},
    attribution:{...analysis.attribution!,state:'STALE',reason:'存在早于最新账本流水的完整估值，请重新计算对应日期估值后再对账',priceImpactFen:null,tradeImpactFen:null,dividendImpactFen:null,feeImpactFen:null,correctionImpactFen:null,externalFlowFen:null,netGainFen:null,actualChangeFen:null,differenceFen:null,reconciled:null},
    benchmark:{...analysis.benchmark!,state:'UNAVAILABLE',reason:'沪深300指数行情暂不可用或覆盖不足',commonDates:null,portfolioReturnPercent:null,benchmarkReturnPercent:null,excessPercent:null,points:[]}
  })
  const w=mountPanel()
  try{
    await flushPromises()
    expect(w.get('[data-test="curve-insufficient"]').text()).toContain('至少需要两个完整估值日')
    expect(w.find('[data-test="curve-twr"]').exists()).toBe(false)
    expect(w.get('[data-test="risk-volatility-unavailable"]').text()).toContain('样本不足不输出结论')
    expect(w.find('[data-test="risk-volatility"]').exists()).toBe(false)
    expect(w.get('[data-test="risk-correlation-unavailable"]').text()).toContain('仅一只持仓')
    expect(w.get('[data-test="risk-concentration-unavailable"]').text()).toContain('当前无持仓')
    expect(w.get('[data-test="risk-industry"]').text()).toContain('行情服务行业分类暂不可用')
    expect(w.get('[data-test="risk-industry"]').text()).toContain('其余风险指标仍按原口径计算')
    expect(w.find('[data-test="risk-industry-groups"]').exists()).toBe(false)
    expect(w.get('[data-test="attribution-unavailable"]').text()).toContain('请重新计算对应日期估值')
    expect(w.find('[data-test="attribution-table"]').exists()).toBe(false)
    expect(w.get('[data-test="benchmark-unavailable"]').text()).toContain('暂不可用')
    expect(w.find('[data-test="benchmark-portfolio"]').exists()).toBe(false)
    expect(w.find('[data-test="benchmark-excess"]').exists()).toBe(false)
  }finally{w.unmount()}
})

it('reloads on ledger revision change and ignores late responses after account switch',async()=>{
  const w=mountPanel()
  try{
    await flushPromises()
    expect(api.portfolioAnalytics).toHaveBeenCalledTimes(1)
    await w.setProps({revision:1})
    await flushPromises()
    expect(api.portfolioAnalytics).toHaveBeenCalledTimes(2)

    let resolveOld!:(value:api.PortfolioAnalysis)=>void
    vi.mocked(api.portfolioAnalytics).mockReturnValueOnce(new Promise(done=>{resolveOld=done}))
    vi.mocked(api.portfolioValuations).mockResolvedValueOnce({points:[]})
    await w.setProps({revision:2})
    await flushPromises()
    vi.mocked(api.portfolioValuations).mockResolvedValue({points:[incompleteValuation]})
    vi.mocked(api.portfolioAnalytics).mockResolvedValue({active:true,curve:null,risk:null,attribution:null,benchmark:null})
    await w.setProps({owner:'other'})
    await flushPromises()
    resolveOld(analysis)
    await flushPromises()
    expect(w.text()).not.toContain('0.8137%')
    expect(w.get('[data-test="valuation-records"]').text()).toContain('不完整')
  }finally{w.unmount()}
})

it('shows industry caveat and keeps listing groups when fewer than two classified holdings exist',async()=>{
  vi.mocked(api.portfolioAnalytics).mockResolvedValue({
    ...analysis,
    risk:{...analysis.risk!,
      industryRisk:{
        state:'AVAILABLE',
        reason:'已分类持仓仅 1 只（不足 2 只），样本不足，仅列示行业分布数据，不作确定行业集中风险结论',
        standard:'证监会行业分类',snapshotDate:'2026-12-14',
        groups:[{industry:'J66货币金融服务',count:1,marketValueFen:315000,weightPercent:100}],
        unclassifiedCount:0,unclassifiedValueFen:0,coveragePercent:100
      }}
  })
  const w=mountPanel()
  try{
    await flushPromises()
    const reason=w.get('[data-test="risk-industry-reason"]').text()
    expect(reason).toContain('不足 2 只')
    expect(reason).toContain('不作确定行业集中风险结论')
    expect(w.get('[data-test="risk-industry-groups"]').text()).toContain('J66货币金融服务')
    expect(w.get('[data-test="risk-industry-groups"]').text()).toContain('100.0000%')
    expect(w.get('[data-test="risk-industry-meta"]').text()).toContain('已分类持仓 1 只')
    expect(w.get('[data-test="risk-industry-meta"]').text()).toContain('覆盖率 100.0000%')
  }finally{w.unmount()}
})

it('shows unavailable industry reason plus unclassified coverage without inventing groups',async()=>{
  vi.mocked(api.portfolioAnalytics).mockResolvedValue({
    ...analysis,
    risk:{...analysis.risk!,
      industryRisk:{
        state:'UNAVAILABLE',
        reason:'持仓股票均未匹配到当前行业分类（未分类 2 只），不推断行业归属',
        standard:'证监会行业分类',snapshotDate:'2026-12-14',
        groups:[],unclassifiedCount:2,unclassifiedValueFen:315000,coveragePercent:0
      }}
  })
  const w=mountPanel()
  try{
    await flushPromises()
    const unavailable=w.get('[data-test="risk-industry"]').text()
    expect(unavailable).toContain('未匹配到当前行业分类')
    expect(unavailable).toContain('不推断行业归属')
    expect(unavailable).toContain('其余风险指标仍按原口径计算')
    expect(w.find('[data-test="risk-industry-groups"]').exists()).toBe(false)
    const meta=w.get('[data-test="risk-industry-meta"]').text()
    expect(meta).toContain('证监会行业分类')
    expect(meta).toContain('2026-12-14')
    expect(meta).toContain('未分类 2 只')
    expect(meta).toContain('3150.00')
    expect(meta).toContain('0.0000%')
  }finally{w.unmount()}
})

it('keeps legacy fixed industryRisk payload readable during rolling upgrade',async()=>{
  vi.mocked(api.portfolioAnalytics).mockResolvedValue({
    ...analysis,
    risk:{...analysis.risk!,
      industryRisk:{state:'UNAVAILABLE',reason:'行业分类数据源暂缓（16），未计算行业风险'} as api.IndustryRisk}
  })
  const w=mountPanel()
  try{
    await flushPromises()
    expect(w.get('[data-test="risk-industry"]').text()).toContain('行业分类数据源暂缓（16）')
    expect(w.find('[data-test="risk-industry-groups"]').exists()).toBe(false)
    expect(w.find('[data-test="risk-industry-meta"]').exists()).toBe(false)
    expect(w.get('[data-test="risk-concentration"]').text()).toContain('75.8621%')
  }finally{w.unmount()}
})

it('shows 08 two-valuation prechecks and splits price/quantity/cash flow separately while refusing classification attribution',async()=>{
 const w=mountPanel()
 try{
  await flushPromises()
  const check=w.get('[data-test="change-check-section"]')
  expect(check.text()).toContain('两次估值核对与变化拆分')
  expect(w.get('[data-check="currency"]').attributes('data-state')).toBe('ok')
  expect(w.get('[data-check="currency"]').text()).toContain('人民币元')
  // fixture 的估值记录缺 2026-09-09，日期核对如实标为未能核对，但服务端归因已对账仍展示拆分
  expect(w.get('[data-check="date"]').attributes('data-state')).toBe('warn')
  expect(w.get('[data-check="date"]').text()).toContain('缺少期末 2026-09-09')
  expect(w.get('[data-check="holdings"]').attributes('data-state')).toBe('ok')
  expect(w.get('[data-check="holdings"]').text()).toContain('对账差异 0 分')
  expect(w.get('[data-check="industry"]').attributes('data-state')).toBe('unavailable')
  expect(w.get('[data-check="industry"]').text()).toContain('2026-12-14')
  expect(w.get('[data-check="industry"]').text()).toContain('历史行业版本')
  expect(w.get('[data-split="price"]').text()).toContain('30.00')
  expect(w.get('[data-split="quantity"]').text()).toContain('-5.00')
  expect(w.get('[data-split="cashFlow"]').text()).toContain('0.00')
  expect(w.get('[data-split="cashFlow"]').text()).toContain('扣除外部现金流后收益 50.00 元')
  expect(w.get('[data-split="classification"]').text()).toContain('不归因')
  expect(w.get('[data-split="classification"]').text()).toContain('缺少历史行业分类版本')
  expect(w.find('[data-test="attribution-table"]').exists()).toBe(true)
  // 估值记录缺期末，不伪造数量变化表
  expect(w.find('[data-test="change-quantities"]').exists()).toBe(false)
  expect(w.get('[data-test="change-quantity-reason"]').text()).toContain('需要两次完整估值的保存记录')
 }finally{w.unmount()}
})

it('lists quantity changes from two complete saved valuations',async()=>{
 const end:api.PortfolioValuation={...completeValuation,valuationDate:'2026-09-09',cashFen:299500,marketValueFen:425000,equityFen:724500,positions:[{instrumentId:'SH600030',quantity:200,priceFen:1050,marketValueFen:210000},{instrumentId:'SZ000002',quantity:100,priceFen:2150,marketValueFen:215000}]}
 vi.mocked(api.portfolioValuations).mockResolvedValue({points:[completeValuation,incompleteValuation,end]})
 const w=mountPanel()
 try{
  await flushPromises()
  expect(w.get('[data-check="date"]').attributes('data-state')).toBe('ok')
  expect(w.get('[data-check="date"]').text()).toContain('两次均为完整估值')
  const rows=w.findAll('[data-test="change-quantities"] tbody tr')
  expect(rows).toHaveLength(2)
  expect(rows[0]!.text()).toContain('SH600030')
  expect(rows[0]!.text()).toContain('100')
  expect(rows[0]!.text()).toContain('200')
  expect(rows[0]!.text()).toContain('+100')
  expect(rows[1]!.text()).toContain('SZ000002')
  expect(rows[1]!.text()).toContain('+100')
  expect(w.find('[data-test="change-quantity-reason"]').exists()).toBe(false)
 }finally{w.unmount()}
})

it('refuses to output splits when attribution lacks basis and reports why',async()=>{
 vi.mocked(api.portfolioAnalytics).mockResolvedValue({...analysis,attribution:{...analysis.attribution!,state:'INSUFFICIENT',reason:'至少需要两个完整估值日才能计算收益归因',fromDate:null,toDate:null,priceImpactFen:null,tradeImpactFen:null,externalFlowFen:null,netGainFen:null,differenceFen:null,reconciled:null}})
 const w=mountPanel()
 try{
  await flushPromises()
  expect(w.get('[data-check="currency"]').attributes('data-state')).toBe('ok')
  expect(w.get('[data-check="date"]').attributes('data-state')).toBe('warn')
  expect(w.get('[data-check="holdings"]').attributes('data-state')).toBe('warn')
  expect(w.get('[data-check="industry"]').attributes('data-state')).toBe('unavailable')
  expect(w.find('[data-test="change-splits"]').exists()).toBe(false)
  expect(w.get('[data-test="change-unavailable"]').text()).toContain('缺少依据')
  expect(w.get('[data-test="change-unavailable"]').text()).toContain('至少需要两个完整估值日')
  expect(w.get('[data-test="attribution-unavailable"]').text()).toContain('至少需要两个完整估值日')
 }finally{w.unmount()}
})

it('withholds split numbers when the reconciliation difference is not zero',async()=>{
 vi.mocked(api.portfolioAnalytics).mockResolvedValue({...analysis,attribution:{...analysis.attribution!,differenceFen:1200,reconciled:false}})
 const w=mountPanel()
 try{
  await flushPromises()
  expect(w.find('[data-test="change-splits"]').exists()).toBe(false)
  expect(w.get('[data-test="change-unavailable"]').text()).toContain('对账差异 12.00 元')
  expect(w.get('[data-check="holdings"]').attributes('data-state')).toBe('warn')
  expect(w.get('[data-test="attribution-table"]').text()).toContain('未对账')
 }finally{w.unmount()}
})

it('shows valid date bounds, clears raw RAW wording, and collapses empty sections before first valuation',async()=>{
 vi.mocked(api.portfolioValuations).mockResolvedValue({points:[]})
 const w=mount(Panel,{props:{owner:'owner',active:true,revision:0,startDate:'2026-12-01'}})
 try{
  await flushPromises()
  const input=w.get('[data-test="valuation-date"]')
  expect(input.attributes('min')).toBe('2026-12-01')
  expect(input.attributes('max')).toMatch(/^\d{4}-\d{2}-\d{2}$/)
  expect(w.text()).toContain('未复权收盘价估值')
  expect(w.text()).not.toContain('RAW')
  expect(w.text()).toContain('可填范围：2026-12-01 至')
  expect(w.find('[data-test="curve-section"]').exists()).toBe(false)
  expect(w.get('[data-test="analytics-empty-guide"]').text()).toContain('累计 2 个交易日')
  await input.setValue('2026-12-23')
  await w.get('[data-test="valuation-clear-date"]').trigger('click')
  expect((input.element as HTMLInputElement).value).toBe('')
 }finally{w.unmount()}
})

it('启用日期晚于可估值上限时不显示倒置区间或提交按钮',async()=>{
 const w=mount(Panel,{props:{owner:'owner',active:true,revision:0,startDate:'2099-01-01'}})
 await flushPromises()
 expect(w.find('[data-test="valuation-save"]').exists()).toBe(false)
 expect(w.text()).toContain('首个可估值日')
 expect(w.text()).not.toContain('2099-01-01 至')
 w.unmount()
})
