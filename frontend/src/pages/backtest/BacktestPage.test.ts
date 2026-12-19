import {flushPromises,mount} from '@vue/test-utils'
import {createPinia} from 'pinia'
import {beforeEach,expect,it,vi} from 'vitest'
import {ApiError} from '../../api/auth'
import * as api from '../../api/backtest'
import {useAuthStore} from '../../stores/auth'
import BacktestPage from './BacktestPage.vue'

vi.mock('../../api/backtest',()=>({
  backtestStrategies:vi.fn(),createBacktestStrategy:vi.fn(),runBacktest:vi.fn(),
  backtestRuns:vi.fn(),backtestRun:vi.fn(),compareBacktests:vi.fn(),
}))

const strategyId='11111111-1111-1111-1111-111111111111'
const runId='22222222-2222-2222-2222-222222222222'
const otherRunId='33333333-3333-3333-3333-333333333333'
const strategy={
  strategyId,name:'双均线',kind:'DUAL_MA' as const,instrumentId:'SH600030',
  startDate:'2026-01-05',endDate:'2026-01-09',initialCapitalFen:1_000_000,
  fees:{commissionPpm:250,minCommissionFen:500,stampPpm:5000,transferPpm:10,slippagePpm:200},
  parameters:{shortWindow:2,longWindow:3},createdAt:'2026-01-10T00:00:00Z',
}
const summary={
  runId,strategyId,name:'双均线',kind:'DUAL_MA' as const,instrumentId:'SH600030',
  startDate:'2026-01-05',endDate:'2026-01-09',initialCapitalFen:1_000_000,finalEquityFen:1_080_000,
  totalReturnPercent:'8.0000',maxDrawdownPercent:'16.5138',totalFeesFen:0,tradeCount:2,winRatePercent:null,
  createdAt:'2026-01-10T00:00:00Z',
}
const result={
  runId,strategy,
  metrics:{
    initialCapitalFen:1_000_000,finalEquityFen:1_080_000,finalCashFen:1_080_000,finalPositionQty:0,
    finalPositionValueFen:0,totalReturnPercent:'8.0000',finalNav:'1.080000',maxDrawdownPercent:'16.5138',
    totalFeesFen:0,tradeCount:2,closedTradeCount:1,winCount:1,lossCount:0,flatCount:0,winRatePercent:'100.0000',
  },
  trades:[
    {executedDate:'2026-01-08',side:'BUY' as const,quantity:1000,priceFen:1000,amountFen:1_000_000,
      commissionFen:0,stampFen:0,transferFen:0,feeFen:0,cashAfterFen:0,positionAfter:1000,realizedPnlFen:null,reason:'金叉'},
    {executedDate:'2026-01-09',side:'SELL' as const,quantity:1000,priceFen:1080,amountFen:1_080_000,
      commissionFen:0,stampFen:0,transferFen:0,feeFen:0,cashAfterFen:1_080_000,positionAfter:0,realizedPnlFen:80_000,reason:'死叉'},
  ],
  equityCurve:[
    {date:'2026-01-05',cashFen:1_000_000,positionQty:0,closeFen:1000,equityFen:1_000_000,nav:'1.000000',drawdownPercent:'0.0000'},
    {date:'2026-01-08',cashFen:0,positionQty:1000,closeFen:1080,equityFen:1_080_000,nav:'1.080000',drawdownPercent:'0.0000'},
  ],
  signals:[
    {date:'2026-01-07',action:'BUY' as const,reason:'金叉',executedDate:'2026-01-08',status:'EXECUTED' as const},
    {date:'2026-01-09',action:'SELL' as const,reason:'死叉',executedDate:'2026-01-09',status:'EXECUTED' as const},
  ],
  recalculation:{checkedTrades:2,passed:true},
  warnings:['区间内行情不足长期均线窗口时，前几日不产生信号。'],
  dataVersionId:'v-test-1',dataHash:'a'.repeat(64),executionRuleVersion:'next-open-lot100-t1-v1',
  coverage:{
    instrumentId:'SH600030',listingStatus:'ACTIVE',market:'SH',securityType:'STOCK',
    ipoDate:'2010-01-04',outDate:null,inDelistedCatalog:false,catalogListDate:null,catalogDelistDate:null,
    dataVersionId:'v-test-1',versionCoverageStart:'2024-01-02',versionCoverageEnd:'2026-12-16',
    versionCoversRequestedStart:true,versionCoversRequestedEnd:true,
    normalBarCount:3,suspendedBarCount:1,firstBarDate:'2026-01-05',lastBarDate:'2026-01-09',
    industryName:'货币金融服务',industryCode:'J66',industryStandard:'证监会行业分类',industrySnapshotDate:'2026-12-14',
    historicalIndustryAvailable:false,marketStockCount:5226,ipoDateCoveredCount:5223,delistedCatalogCount:371,
    industryCurrentMemberCount:5223,industryHistoryRowCount:12944,industryHistorySymbolCount:5946,
    disclosures:['偏差披露：本次为单标的路径回测，存在幸存者偏差；结果不代表全市场无偏表现，也不构成投资建议。'],
  },
  createdAt:'2026-01-10T00:00:00Z',
}

function page(){
  const pinia=createPinia()
  const auth=useAuthStore(pinia)
  auth.profile={userId:'owner',email:'test@example.com',nickname:'测试',role:'USER',status:'ENABLED',emailVerified:true,experimentAllowed:false,revision:0}
  return {wrapper:mount(BacktestPage,{global:{plugins:[pinia]}}),auth}
}

beforeEach(()=>{
  vi.resetAllMocks()
  vi.mocked(api.backtestStrategies).mockResolvedValue({items:[strategy]})
  vi.mocked(api.backtestRuns).mockResolvedValue({items:[summary]})
})

it('lists strategies and history and shows analysis after running a backtest',async()=>{
  vi.mocked(api.runBacktest).mockResolvedValue(result)
  const {wrapper}=page()
  try {
    await flushPromises()
    expect(wrapper.text()).toContain('双均线')
    expect(wrapper.text()).toContain('SH600030')
    await wrapper.get('.item-actions button:last-child').trigger('click')
    await flushPromises()
    expect(api.runBacktest).toHaveBeenCalledTimes(1)
    expect(vi.mocked(api.runBacktest).mock.calls[0]?.[1]).toBe(strategyId)
    expect(wrapper.text()).toContain('8.0000%')
    expect(wrapper.text()).toContain('16.5138%')
    expect(wrapper.text()).toContain('通过（核对 2 笔）')
    expect(wrapper.text()).toContain('100.0000%')
    expect(wrapper.text()).toContain('金叉')
    expect(wrapper.find('svg[role="img"]').exists()).toBe(true)
  } finally {wrapper.unmount()}
})

it('shows coverage disclosure and handles legacy runs without coverage',async()=>{
  vi.mocked(api.runBacktest).mockResolvedValue(result)
  const {wrapper}=page()
  try {
    await flushPromises()
    await wrapper.get('.item-actions button:last-child').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('覆盖范围与偏差披露')
    expect(wrapper.text()).toContain('存续（ACTIVE）')
    expect(wrapper.text()).toContain('正常交易日 3 天 · 停牌日 1 天')
    expect(wrapper.text()).toContain('不可还原（仅当前单期快照，不按回测日还原行业成员）')
    expect(wrapper.text()).toContain('上市日期 5223/5226 只沪深股票')
    expect(wrapper.text()).toContain('幸存者偏差')
  } finally {wrapper.unmount()}

  vi.mocked(api.backtestRun).mockResolvedValue({...result,coverage:null})
  const legacy=page()
  try {
    await flushPromises()
    await legacy.wrapper.get('tbody button').trigger('click')
    await flushPromises()
    expect(legacy.wrapper.text()).toContain('该历史记录未保存覆盖披露信息，请重新运行回测获取覆盖说明。')
  } finally {legacy.wrapper.unmount()}
})

it('shows 暂无数据 for the win rate of a run without closed trades',async()=>{
  vi.mocked(api.backtestRun).mockResolvedValue({...result,metrics:{...result.metrics,closedTradeCount:0,winRatePercent:null}})
  const {wrapper}=page()
  try {
    await flushPromises()
    await wrapper.get('tbody button').trigger('click')
    await flushPromises()
    expect(api.backtestRun).toHaveBeenCalledWith(runId)
    expect(wrapper.findAll('dd').some(cell=>cell.text()==='暂无数据')).toBe(true)
  } finally {wrapper.unmount()}
})

it('blocks an invalid strategy form without calling the server',async()=>{
  const {wrapper}=page()
  try {
    await flushPromises()
    await wrapper.get('#bt-name').setValue('双均线')
    await wrapper.get('#bt-instrument').setValue('600030')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(api.createBacktestStrategy).not.toHaveBeenCalled()
    expect(wrapper.get('[role="alert"]').text()).toContain('标的须为沪深股票代码')
  } finally {wrapper.unmount()}
})

it('submits integer amounts and ppm rates when the form is valid',async()=>{
  vi.mocked(api.createBacktestStrategy).mockResolvedValue(strategy)
  const {wrapper}=page()
  try {
    await flushPromises()
    await wrapper.get('#bt-name').setValue('买入持有')
    await wrapper.get('#bt-kind').setValue('BUY_HOLD')
    await wrapper.get('#bt-instrument').setValue('sh600030')
    await wrapper.get('#bt-start').setValue('2026-01-05')
    await wrapper.get('#bt-end').setValue('2026-01-09')
    await wrapper.get('#bt-capital').setValue('10000.00')
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    const body=vi.mocked(api.createBacktestStrategy).mock.calls[0]?.[0]
    expect(body?.initialCapitalFen).toBe(1_000_000)
    expect(body?.instrumentId).toBe('SH600030')
    expect(body?.fees).toEqual({commissionPpm:250,minCommissionFen:500,stampPpm:5000,transferPpm:10,slippagePpm:200})
    expect(body?.parameters).toEqual({shortWindow:null,longWindow:null})
  } finally {wrapper.unmount()}
})

it('reuses the original run number after an interrupted response',async()=>{
  const run=vi.mocked(api.runBacktest)
  run.mockRejectedValueOnce(new Error('连接中断')).mockResolvedValueOnce(result)
  const {wrapper}=page()
  try {
    await flushPromises()
    await wrapper.get('.item-actions button:last-child').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('用原编号重试')
    expect(wrapper.get('[role="alert"]').text()).toContain('连接中断')
    await wrapper.get('.item-actions button:last-child').trigger('click')
    await flushPromises()
    expect(run).toHaveBeenCalledTimes(2)
    expect(run.mock.calls[0]?.[0]).toBe(run.mock.calls[1]?.[0])
  } finally {wrapper.unmount()}
})

it('drops the pending run number when the server rejects the request',async()=>{
  vi.mocked(api.runBacktest).mockRejectedValue(new ApiError('BACKTEST_DATA_INSUFFICIENT','行情不足',422))
  const {wrapper}=page()
  try {
    await flushPromises()
    await wrapper.get('.item-actions button:last-child').trigger('click')
    await flushPromises()
    expect(wrapper.text()).not.toContain('用原编号重试')
    expect(wrapper.get('[role="alert"]').text()).toContain('行情不足')
  } finally {wrapper.unmount()}
})

it('compares two runs and refuses to rank when the rules differ',async()=>{
  vi.mocked(api.compareBacktests).mockResolvedValue({
    comparable:false,
    differences:[{field:'initialCapitalFen',label:'初始资金（分）',values:{[runId]:'1000000',[otherRunId]:'2000000'}}],
    rows:[
      {rank:null,runId,name:'双均线',kind:'DUAL_MA',instrumentId:'SH600030',startDate:'2026-01-05',endDate:'2026-01-09',
        initialCapitalFen:1_000_000,finalEquityFen:1_080_000,totalReturnPercent:'8.0000',maxDrawdownPercent:'16.5138',
        totalFeesFen:0,tradeCount:2,winRatePercent:null},
      {rank:null,runId:otherRunId,name:'买入持有',kind:'BUY_HOLD',instrumentId:'SH600030',startDate:'2026-01-05',endDate:'2026-01-09',
        initialCapitalFen:2_000_000,finalEquityFen:2_160_000,totalReturnPercent:'8.0000',maxDrawdownPercent:'0.0000',
        totalFeesFen:0,tradeCount:1,winRatePercent:null},
    ],
    ranking:null,
    notice:'口径不一致，不进行排名；请查看差异项后再比较。',
    ruleVersion:'backtest-compare-v1',
  })
  vi.mocked(api.backtestRuns).mockResolvedValue({items:[summary,{...summary,runId:otherRunId,name:'买入持有',kind:'BUY_HOLD',finalEquityFen:2_160_000}]})
  const {wrapper}=page()
  try {
    await flushPromises()
    const boxes=wrapper.findAll('input[type="checkbox"]')
    expect(boxes).toHaveLength(2)
    await boxes[0]!.setValue(true)
    await boxes[1]!.setValue(true)
    await wrapper.get('.compare-bar button').trigger('click')
    await flushPromises()
    expect(api.compareBacktests).toHaveBeenCalledWith([runId,otherRunId])
    expect(wrapper.text()).toContain('口径不一致')
    expect(wrapper.text()).toContain('初始资金（分）')
    expect(wrapper.text()).toContain('不排名')
  } finally {wrapper.unmount()}
})

it('clears state when the account changes',async()=>{
  vi.mocked(api.runBacktest).mockResolvedValue(result)
  const {wrapper,auth}=page()
  try {
    await flushPromises()
    await wrapper.get('.item-actions button:last-child').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('8.0000%')
    auth.profile={...auth.profile!,userId:'other'}
    await flushPromises()
    // 结果分析已清空（历史列表会按新账号重新加载，仍含收益率列）。
    expect(wrapper.text()).not.toContain('通过（核对 2 笔）')
    expect(wrapper.text()).not.toContain('金叉')
    expect(wrapper.find('svg[role="img"]').exists()).toBe(false)
    // 初始加载、运行成功后刷新、账号切换后重新加载，共三次。
    expect(api.backtestStrategies).toHaveBeenCalledTimes(3)
  } finally {wrapper.unmount()}
})
