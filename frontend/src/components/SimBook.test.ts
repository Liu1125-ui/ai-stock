import {afterEach,beforeEach,expect,it,vi} from 'vitest'
import {flushPromises,mount} from '@vue/test-utils'
import SimBook from './SimBook.vue'
import {ApiError} from '../api/auth'
import {getSimulationAccount,getSimulationTrades,addSimulationTrades,updateSimulationAccount,voidSimulationTrade,resetSimulationLedger,getSimulationArchives,getSimulationArchive,preflightSimulationImport,importSimulationTrades,getSimulationMarketHistory,getSimulationOrders,cancelSimulationOrder,convertSimulationOrderToIntraday} from '../api/simulation'
import type {SimulationAccount,SimulationArchiveSummary,SimulationImportPreview,SimulationMarketHistory,SimulationOrder} from '../api/simulation'
import {daily,summaries} from '../api/market'
import type {DailyResponse,Summary} from '../api/market'
import type {Trade} from './userTools'

vi.mock('../api/simulation',()=>({getSimulationAccount:vi.fn(),getSimulationTrades:vi.fn(),addSimulationTrades:vi.fn(),updateSimulationAccount:vi.fn(),voidSimulationTrade:vi.fn(),resetSimulationLedger:vi.fn(),getSimulationArchives:vi.fn(),getSimulationArchive:vi.fn(),preflightSimulationImport:vi.fn(),importSimulationTrades:vi.fn(),getSimulationImportOperation:vi.fn(),getSimulationMarketHistory:vi.fn(),getSimulationOrders:vi.fn(),submitSimulationOrder:vi.fn(),cancelSimulationOrder:vi.fn(),convertSimulationOrderToIntraday:vi.fn(),settleSimulationOrders:vi.fn()}))
vi.mock('../api/market',()=>({daily:vi.fn(),summaries:vi.fn()}))

const account=(over:Partial<SimulationAccount>={}):SimulationAccount=>({initialCashFen:null,revision:0,tradeCount:0,initialCashEditable:true,maxInitialCashFen:100000000000,frozenCashFen:0,openOrderCount:0,...over})
const order=(over:Partial<SimulationOrder>={}):SimulationOrder=>({orderId:'order-1',instrumentId:'SH600030',side:1,qty:100,limitPriceFen:1050,feeUpperFen:501,reserveCashFen:105501,status:'PENDING',reasonCode:'WAITING_CALENDAR',reason:'等待交易日历确认下一交易日',submittedDate:'2026-12-16',targetDate:null,filledTradeSeq:null,filledPriceFen:null,filledFeeFen:null,filledAt:null,createdAt:'2026-12-16T02:00:00Z',updatedAt:'2026-12-16T02:00:00Z',...over})
const quote=(over:Partial<Summary>={}):Summary=>({instrumentId:'SH600030',state:'AVAILABLE',versionId:'v1',provider:'test',priceBasis:'RAW',lastTradeDate:'2026-12-02',close:'11.00',freshness:'FRESH',lastUpdateError:null,...over} as Summary)
const trade:Trade={date:'2026-12-01',id:'SH600030',qty:100,price:1000,fee:500,note:'',seq:1,voided:false}
const archive=():SimulationArchiveSummary=>({archiveId:'archive-1',archivedAt:'2026-12-16T03:00:00Z',initialCashFen:100500,tradeCount:1,effectiveTradeCount:1})
const receipt=(requestId='request-1')=>({requestId,state:'IMPORTED',message:'CSV 回导已保存',expectedAccountRevision:1,accountRevision:1,initialCashFen:200000,expectedRows:0,rowsAfter:1,createdCount:1,createdAt:'2026-12-16T03:00:00Z'})
const settle=async()=>{await flushPromises();await flushPromises()}
async function fillForm(w:ReturnType<typeof mount>,values:{qty:string;price:string;fee?:string;date?:string;stock?:string;note?:string}){await w.get('[data-test="sim-date"]').setValue(values.date??'2026-12-16');await w.get('[data-test="sim-stock"]').setValue(values.stock??'SH600030');await w.get('[data-test="sim-qty"]').setValue(values.qty);await w.get('[data-test="sim-price"]').setValue(values.price);await w.get('[data-test="sim-fee"]').setValue(values.fee??'0');if(values.note!==undefined)await w.get('[data-test="simulation-note"]').setValue(values.note)}
function button(w:ReturnType<typeof mount>,label:string){const found=w.findAll('button').find(b=>b.text()===label);if(!found)throw Error('missing button '+label);return found}

beforeEach(()=>{
 vi.resetAllMocks()
 sessionStorage.clear()
 vi.mocked(getSimulationAccount).mockResolvedValue(account())
 vi.mocked(getSimulationTrades).mockResolvedValue([])
 vi.mocked(getSimulationArchives).mockResolvedValue([])
 vi.mocked(getSimulationOrders).mockResolvedValue([])
 vi.mocked(summaries).mockResolvedValue([])
})
afterEach(()=>vi.unstubAllGlobals())

it('shows an open beginner guide outside the collapsed simulation details',async()=>{
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  const guide=w.get('[data-test="simulation-guide"]')
  expect((guide.element as HTMLDetailsElement).open).toBe(true)
  expect(w.find('details.simulation [data-test="simulation-guide"]').exists()).toBe(false)
  expect((w.get('details.simulation').element as HTMLDetailsElement).open).toBe(false)
  expect(getSimulationAccount).toHaveBeenCalledTimes(1)
  expect(getSimulationTrades).toHaveBeenCalledTimes(1)
  expect(getSimulationArchives).toHaveBeenCalledTimes(1)
  expect(summaries).not.toHaveBeenCalled()
 }finally{w.unmount()}
})

it('opens the ledger on demand for the independent simulation page',async()=>{
 const w=mount(SimBook,{props:{owner:'owner',initialOpen:true}})
 try{
  await settle()
  expect((w.get('details.simulation').element as HTMLDetailsElement).open).toBe(true)
  expect((w.get('[data-test="simulation-guide"]').element as HTMLDetailsElement).open).toBe(true)
 }finally{w.unmount()}
})

it('explains account funding, void/reset/import boundaries and both profit measures with a worked example',async()=>{
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  const text=w.get('[data-test="simulation-guide"]').text()
  expect(text).toContain('模拟账本新手引导')
  expect(text).toContain('真实持仓记录')
  expect(text).toContain('虚拟买卖流水')
  expect(text).toContain('不会向券商下单，也不会修改实际持仓')
  expect(text).toContain('盘中昨仓卖出按有效买一报价和限价撮合')
  expect(text).toContain('手工流水按最终填写的费用记账')
  expect(text).toContain('不调用 AI 或券商')
  expect(text).toContain('模拟盈亏不代表真实收益')
  expect(text).toContain('初始资金按账号保存')
  expect(text).toContain('只能在空账本时设置或修改')
  expect(text).toContain('已有流水后锁定')
  expect(text).toContain('初始资金不是真实资金，也不是收益基准')
  expect(text).toContain('未设置初始资金时仍可继续记账')
  expect(text).not.toContain('初始模拟预算')
  expect(text).not.toContain('只在当前页面有效')
  expect(text).toContain('可选备注（最多 200 字）')
  expect(text).toContain('日期不能早于上一条有效流水')
  expect(text).toContain('最多 300 条')
  expect(text).toContain('旧标签页的本地流水不会自动上传')
  expect(text).toContain('只有空账本时由本人主动导入')
  expect(text).toContain('买入成本增加 股数 × 成交价 + 费用')
  expect(text).toContain('卖出所得 = 股数 × 成交价 − 费用')
  expect(text).toContain('按移动平均成本')
 expect(text).toContain('模拟现金 = 可用现金 = 初始资金')
 expect(text).toContain('总资产 = 模拟现金（可用）+ 冻结资金 + 持仓市值')
 expect(text).toContain('冻结资金不重复计入')
 expect(text).toContain('总收益率 = (总资产 − 初始资金) ÷ 初始资金')
  expect(text).toContain('已实现盈亏')
  expect(text).toContain('浮动盈亏')
  expect(text).toContain('待获取报价')
  expect(text).toContain('不是实时行情')
  expect(text).toContain('1005.00')
  expect(text).toContain('1095.00')
  expect(text).toContain('90.00')
  expect(text).toContain('只能作废当前最后一笔有效流水')
  expect(text).toContain('归档并重置')
  expect(text).toContain('CSV 导入只允许空账本')
  expect(text).toContain('导出当前流水只包含有效流水')
  expect(text).toContain('T+1：当日买入的股份不能当日卖出')
  expect(text).toContain('买入数量须为 100 股整数倍')
  expect(text).toContain('成交价须在当日最低价和最高价之间')
  expect(text).toContain('费用辅助可折叠')
  expect(text).toContain('填入下一交易日与开盘价')
  expect(text).toContain('不会自动提交或下单')
  expect(text).toContain('胜率按有效卖出事件统计')
  expect(text).toContain('最大回撤')
  expect(text).toContain('加载/刷新复盘分析')
  expect(text).toContain('沪深300')
  expect(text).toContain('同股票等权买入持有')
 expect(text).toContain('不补前值')
 expect(text).toContain('真实持仓复制')
 expect(text).toContain('模拟委托与订单中心')
 expect(text).toContain('提交日之后的第一个交易日')
 expect(text).toContain('按目标日已发布 RAW 开盘价判定')
 expect(text).toContain('买入开盘价不高于限价')
 expect(text).toContain('停牌失效')
 expect(text).toContain('不会使用旧价格')
 expect(text).toContain('待核对')
 expect(text).toContain('冻结 限价金额 + 费用上限')
 expect(text).toContain('复用原委托号')
 expect(text).toContain('不能手工作废')
 expect(text).toContain('存在未完成委托')
 expect(text).toContain('撤销与结算并发时只有一个生效')
 }finally{w.unmount()}
})

it('adds no automatic trading controls and keeps the manual simulation entry',async()=>{
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  const labels=w.findAll('button').map(b=>b.text())
  expect(labels).toContain('添加模拟流水')
  expect(labels).toContain('重新读取模拟账本')
  expect(labels).toContain('保存初始资金')
  expect(labels.some(label=>/自动|下单|一键/.test(label))).toBe(false)
  await w.get('[data-test="sim-tab-trade"]').trigger('click')
  expect(w.findAll('button').map(b=>b.text())).toContain('确认买入')
  await w.get('[data-test="sim-tab-active-orders"]').trigger('click')
  expect(w.findAll('button').map(b=>b.text())).toContain('检查到期委托')
  expect(w.findAll('button').map(b=>b.text())).toContain('刷新委托列表')
  expect(w.get('details.simulation summary').text()).toContain('模拟买卖与盈亏复盘')
  expect(w.get('[data-test="simulation-guide"]').findAll('button').length).toBe(0)
 }finally{w.unmount()}
})

it('saves initial cash while the ledger is empty and shows cash/assets/return from it',async()=>{
 vi.mocked(updateSimulationAccount).mockResolvedValue(account({initialCashFen:10_000_000,revision:1}))
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  expect(w.get('[data-test="metric-initial-cash"]').text()).toBe('未设置')
  expect(w.get('[data-test="metric-cash"]').text()).toBe('—')
  await w.get('[data-test="simulation-initial-cash"]').setValue('100000')
  await w.get('[data-test="save-initial-cash"]').trigger('click')
  await settle()
  expect(updateSimulationAccount).toHaveBeenCalledWith({initialCashFen:10_000_000,expectedRevision:0})
  expect(w.get('[data-test="metric-initial-cash"]').text()).toBe('100000.00 元')
  expect(w.get('[data-test="metric-cash"]').text()).toBe('100000.00 元')
  expect(w.get('[data-test="metric-total-assets"]').text()).toBe('100,000.00 元')
  expect(w.get('[data-test="metric-total-return"]').text()).toBe('0.00%')
  expect(summaries).not.toHaveBeenCalled()
 }finally{w.unmount()}
})

it('locks initial cash after a trade and renders holdings, cash, fees, return and quote status',async()=>{
 vi.mocked(getSimulationAccount).mockResolvedValue(account({initialCashFen:100_500,revision:1,tradeCount:1,initialCashEditable:false}))
 vi.mocked(getSimulationTrades).mockResolvedValue([trade])
 vi.mocked(summaries).mockResolvedValue([quote({freshness:'UNKNOWN'})])
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  expect(summaries).toHaveBeenCalledWith(['SH600030'])
  expect(w.find('[data-test="simulation-initial-cash"]').exists()).toBe(false)
  expect(w.get('[data-test="simulation-account"]').text()).toContain('已锁定')
  expect(w.get('[data-test="metric-initial-cash"]').text()).toBe('1005.00 元')
  expect(w.get('[data-test="metric-cash"]').text()).toBe('0.00 元')
  expect(w.get('[data-test="metric-market-value"]').text()).toBe('1100.00 元')
  expect(w.get('[data-test="metric-total-assets"]').text()).toBe('1,100.00 元')
  expect(w.get('[data-test="metric-total-pnl"]').text()).toBe('95.00 元')
  expect(w.get('[data-test="metric-total-return"]').text()).toBe('9.45%')
  expect(w.get('[data-test="metric-realized"]').text()).toBe('0.00 元')
  expect(w.get('[data-test="metric-floating"]').text()).toBe('95.00 元')
  expect(w.get('[data-test="metric-fees"]').text()).toBe('5.00 元')
  expect(w.get('[data-test="metric-net-invested"]').text()).toBe('1005.00 元')
  const holdings=w.get('[data-test="simulation-holdings"]').text()
  expect(holdings).toContain('SH600030')
  expect(holdings).not.toContain('UNKNOWN')
  expect(holdings).toContain('待核')
  expect(holdings).toContain('11.00')
  expect(holdings).toContain('2026-12-02')
  expect(holdings).toContain('1100.00')
  expect(holdings).toContain('95.00')
  expect(holdings).toContain('100.00%')
  expect(w.get('[data-test="simulation-valuation-status"]').text()).toContain('行情参考日期：2026-12-02')
 }finally{w.unmount()}
})

it('shows incomplete valuation instead of zero when a holding has no quote',async()=>{
 vi.mocked(getSimulationAccount).mockResolvedValue(account({initialCashFen:100_500,revision:1,tradeCount:1,initialCashEditable:false}))
 vi.mocked(getSimulationTrades).mockResolvedValue([trade])
 vi.mocked(summaries).mockResolvedValue([])
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  expect(w.get('[data-test="metric-cash"]').text()).toBe('0.00 元')
  expect(w.get('[data-test="metric-market-value"]').text()).toBe('待获取报价')
  expect(w.get('[data-test="metric-total-assets"]').text()).toBe('—')
  expect(w.get('[data-test="metric-floating"]').text()).toBe('—')
  expect(w.get('[data-test="metric-total-pnl"]').text()).toBe('—')
  expect(w.get('[data-test="metric-realized"]').text()).toBe('0.00 元')
  expect(w.get('[data-test="simulation-valuation-status"]').text()).toContain('估值不完整')
  expect(w.get('[data-test="simulation-holdings"]').text()).toContain('待获取')
 }finally{w.unmount()}
})

it('keeps P&L visible but cash/assets/return unavailable without initial cash',async()=>{
 vi.mocked(getSimulationAccount).mockResolvedValue(account({initialCashFen:null,revision:0,tradeCount:1,initialCashEditable:false}))
 vi.mocked(getSimulationTrades).mockResolvedValue([trade])
 vi.mocked(summaries).mockResolvedValue([quote()])
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  expect(w.get('[data-test="simulation-account"]').text()).toContain('未设置')
  expect(w.get('[data-test="simulation-account"]').text()).toContain('未设置初始资金时仍可记录流水')
  expect(w.get('[data-test="metric-initial-cash"]').text()).toBe('未设置')
  expect(w.get('[data-test="metric-cash"]').text()).toBe('—')
  expect(w.get('[data-test="metric-total-assets"]').text()).toBe('—')
  expect(w.get('[data-test="metric-total-return"]').text()).toBe('—')
  expect(w.get('[data-test="metric-total-pnl"]').text()).toBe('95.00 元')
 }finally{w.unmount()}
})

it('blocks an overdrawn trade before sending it and keeps the form',async()=>{
 vi.mocked(getSimulationAccount).mockResolvedValue(account({initialCashFen:100_000}))
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  await fillForm(w,{qty:'100',price:'20.00',fee:'0'})
  await w.get('[data-test="simulation-trade-form"]').trigger('submit')
  await settle()
  expect(w.get('[data-test="simulation-message"]').text()).toContain('模拟现金不足')
  expect(addSimulationTrades).not.toHaveBeenCalled()
  expect((w.get('[data-test="sim-qty"]').element as HTMLInputElement).value).toBe('100')
  expect(w.find('[data-test="simulation-account"]').exists()).toBe(true)
 }finally{w.unmount()}
})

it('keeps the ledger and form when the server rejects cash insufficient, instead of reloading',async()=>{
 vi.mocked(getSimulationAccount).mockResolvedValue(account())
 vi.mocked(addSimulationTrades).mockRejectedValue(new ApiError('SIMULATION_CASH_INSUFFICIENT','模拟现金不足：请调整交易或初始资金',422))
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  await fillForm(w,{qty:'100',price:'10.00',fee:'0'})
  await w.get('[data-test="simulation-trade-form"]').trigger('submit')
  await settle()
  expect(addSimulationTrades).toHaveBeenCalledTimes(1)
  expect(w.get('[data-test="simulation-message"]').text()).toContain('模拟现金不足')
  expect(w.find('[data-test="simulation-account"]').exists()).toBe(true)
  expect((w.get('[data-test="sim-qty"]').element as HTMLInputElement).value).toBe('100')
 }finally{w.unmount()}
})

it('refreshes the account and quote after a successful append with a note',async()=>{
 const noted={...trade,note:'复盘：突破',seq:1}
 vi.mocked(getSimulationAccount).mockResolvedValue(account({initialCashFen:200_000}))
 vi.mocked(addSimulationTrades).mockResolvedValue([noted])
 vi.mocked(summaries).mockResolvedValue([quote()])
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  await fillForm(w,{qty:'100',price:'10.00',fee:'5.00',note:'复盘：突破'})
  await w.get('[data-test="simulation-trade-form"]').trigger('submit')
  await settle()
  expect(addSimulationTrades).toHaveBeenCalledWith(expect.objectContaining({expected:0,rows:[{date:'2026-12-16',id:'SH600030',qty:100,price:1000,fee:500,note:'复盘：突破'}]}))
  expect(w.get('[data-test="simulation-message"]').text()).toContain('模拟流水已保存至本人账号')
  expect(w.find('[data-test="simulation-initial-cash"]').exists()).toBe(false)
  expect(w.get('[data-test="simulation-account"]').text()).toContain('已锁定')
  expect(w.get('[data-test="metric-cash"]').text()).toBe('995.00 元')
  expect(w.get('[data-test="metric-total-return"]').text()).toBe('4.75%')
  expect(w.get('[data-test="simulation-holdings"]').text()).toContain('SH600030')
  expect(w.get('[data-test="simulation-trades"]').text()).toContain('备注：复盘：突破')
  expect((w.get('[data-test="simulation-note"]').element as HTMLInputElement).value).toBe('')
 }finally{w.unmount()}
})

it('does not show an empty ledger when loading fails',async()=>{
 vi.mocked(getSimulationAccount).mockRejectedValue(new Error('network'))
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  expect(w.get('[data-test="simulation-message"]').text()).toContain('未能读取模拟账户与流水')
  expect(w.find('[data-test="simulation-empty"]').exists()).toBe(false)
  expect(w.find('[data-test="simulation-account"]').exists()).toBe(false)
  expect(w.find('[data-test="simulation-overview"]').exists()).toBe(false)
 }finally{w.unmount()}
})

it('clears initial cash only after confirmation and keeps the ledger',async()=>{
 vi.stubGlobal('confirm',vi.fn(()=>true))
 vi.mocked(getSimulationAccount).mockResolvedValue(account({initialCashFen:10_000_000,revision:1}))
 vi.mocked(updateSimulationAccount).mockResolvedValue(account({initialCashFen:null,revision:2}))
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  await w.get('[data-test="clear-initial-cash"]').trigger('click')
  await settle()
  expect(updateSimulationAccount).toHaveBeenCalledWith({initialCashFen:null,expectedRevision:1})
  expect(w.get('[data-test="metric-initial-cash"]').text()).toBe('未设置')
  expect(w.get('[data-test="metric-cash"]').text()).toBe('—')
  expect((w.get('[data-test="simulation-initial-cash"]').element as HTMLInputElement).value).toBe('')
 }finally{w.unmount()}
})

it('voids only the last effective trade after confirmation, keeps the row and updates totals',async()=>{
 vi.stubGlobal('confirm',vi.fn(()=>true))
 const first={...trade,note:'第一笔',seq:1}
 const second={...trade,date:'2026-12-02',id:'SH600004',price:500,fee:0,note:'第二笔',seq:2}
 vi.mocked(getSimulationAccount).mockResolvedValue(account({initialCashFen:200_000,revision:1,tradeCount:2,initialCashEditable:false}))
 vi.mocked(getSimulationTrades).mockResolvedValue([first,second])
 vi.mocked(summaries).mockResolvedValue([quote()])
 vi.mocked(voidSimulationTrade).mockResolvedValue([first,{...second,voided:true}])
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  expect(w.findAll('[data-test="simulation-trade"]')).toHaveLength(2)
  expect(w.findAll('[data-test="void-trade"]')).toHaveLength(1)
  await w.get('[data-test="void-trade"]').trigger('click')
  await settle()
  expect(voidSimulationTrade).toHaveBeenCalledWith(expect.any(String),2)
  const rowsText=w.get('[data-test="simulation-trades"]').text()
  expect(rowsText).toContain('【已作废】')
  expect(rowsText).toContain('备注：第一笔')
  expect(rowsText).toContain('备注：第二笔')
  expect(w.findAll('[data-test="simulation-trade"]')).toHaveLength(2)
  expect(w.findAll('[data-test="void-trade"]')).toHaveLength(1)
  expect(w.get('[data-test="metric-cash"]').text()).toBe('995.00 元')
  expect(w.get('[data-test="simulation-holdings"]').text()).not.toContain('SH600004')
 }finally{w.unmount()}
})

it('archives and resets the active ledger after confirmation and reloads empty state and archives',async()=>{
 vi.stubGlobal('confirm',vi.fn(()=>true))
 vi.mocked(getSimulationAccount).mockResolvedValueOnce(account({initialCashFen:100_500,revision:1,tradeCount:1,initialCashEditable:false})).mockResolvedValueOnce(account({initialCashFen:null,revision:2,tradeCount:0,initialCashEditable:true}))
 vi.mocked(getSimulationTrades).mockResolvedValueOnce([trade]).mockResolvedValueOnce([])
 vi.mocked(getSimulationArchives).mockResolvedValueOnce([]).mockResolvedValue([archive()])
 vi.mocked(resetSimulationLedger).mockResolvedValue(archive())
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  await w.get('[data-test="simulation-reset"]').trigger('click')
  await settle()
  expect(resetSimulationLedger).toHaveBeenCalledWith({requestId:expect.any(String),expectedRows:1,expectedAccountRevision:1})
  expect(w.get('[data-test="simulation-message"]').text()).toContain('已归档并重置模拟账本')
  expect(w.find('[data-test="simulation-empty"]').exists()).toBe(true)
  expect(w.find('[data-test="simulation-initial-cash"]').exists()).toBe(true)
  expect(w.get('[data-test="metric-initial-cash"]').text()).toBe('未设置')
  expect(w.get('[data-test="simulation-archives"]').text()).toContain('归档账本')
  expect(w.get('[data-test="simulation-archives"]').text()).toContain('流水 1 条')
 }finally{w.unmount()}
})

it('preflights a CSV file and confirms import only after a valid preview',async()=>{
 const imported={...trade,note:'导入备注',seq:1}
 const preview:SimulationImportPreview={valid:true,errors:[],rowCount:1,expectedRows:0,expectedAccountRevision:1,initialCashFen:200_000,rows:[imported]}
 vi.mocked(getSimulationAccount).mockResolvedValueOnce(account({initialCashFen:200_000,revision:1})).mockResolvedValue(account({initialCashFen:200_000,revision:1,tradeCount:1,initialCashEditable:false}))
 vi.mocked(getSimulationTrades).mockResolvedValueOnce([]).mockResolvedValue([imported])
 vi.mocked(preflightSimulationImport).mockResolvedValue(preview)
 vi.mocked(importSimulationTrades).mockResolvedValue(receipt())
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  const input=w.get('[data-test="simulation-import-file"]')
  const file=new File(['日期,股票,股数(负数为卖出),成交价(元),费用(元),备注\n2026-12-01,SH600030,100,10.00,5.00,导入备注'],'sim.csv',{type:'text/csv'})
  Object.defineProperty(input.element,'files',{value:[file],configurable:true})
  await input.trigger('change')
  await settle()
  expect(preflightSimulationImport).toHaveBeenCalledWith(expect.stringContaining('日期,股票'))
  expect(w.get('[data-test="simulation-import-preview"]').text()).toContain('可以导入')
  await w.get('[data-test="simulation-import-confirm"]').trigger('click')
  await settle()
  expect(importSimulationTrades).toHaveBeenCalledWith(expect.objectContaining({expectedRows:0,expectedAccountRevision:1}))
  expect(w.get('[data-test="simulation-message"]').text()).toContain('CSV 回导已保存')
  expect(w.get('[data-test="simulation-holdings"]').text()).toContain('SH600030')
  expect(w.find('[data-test="simulation-import"]').exists()).toBe(false)
 }finally{w.unmount()}
})

it('opens an archive detail with voided rows and notes',async()=>{
 vi.mocked(getSimulationArchives).mockResolvedValue([archive()])
 vi.mocked(getSimulationArchive).mockResolvedValue({archiveId:'archive-1',archivedAt:'2026-12-16T03:00:00Z',initialCashFen:100500,trades:[{...trade,note:'归档备注',seq:1},{...trade,seq:2,voided:true,note:'作废行'}]})
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  await button(w,'查看归档').trigger('click')
  await settle()
  const detail=w.get('[data-test="simulation-archive-detail"]').text()
  expect(detail).toContain('归档备注')
  expect(detail).toContain('【已作废】')
  expect(detail).toContain('作废行')
  expect(w.find('[data-test="simulation-archive-export"]').exists()).toBe(true)
 }finally{w.unmount()}
})

it('blocks an odd-lot buy before sending and keeps the form',async()=>{
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  await fillForm(w,{qty:'150',price:'10.00',fee:'0'})
  await w.get('[data-test="simulation-trade-form"]').trigger('submit')
  await settle()
  expect(w.get('[data-test="simulation-message"]').text()).toContain('100 股整数倍')
  expect(addSimulationTrades).not.toHaveBeenCalled()
  expect((w.get('[data-test="sim-qty"]').element as HTMLInputElement).value).toBe('150')
  expect(w.find('[data-test="simulation-account"]').exists()).toBe(true)
 }finally{w.unmount()}
})

it('blocks a same-day sell under T+1 before sending',async()=>{
 vi.mocked(getSimulationAccount).mockResolvedValue(account({initialCashFen:200_000,revision:1,tradeCount:1,initialCashEditable:false}))
 vi.mocked(getSimulationTrades).mockResolvedValue([trade])
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  await w.get('[data-test="sim-side"]').setValue('-1')
  await fillForm(w,{qty:'100',price:'11.00',fee:'0',date:'2026-12-01'})
  await w.get('[data-test="simulation-trade-form"]').trigger('submit')
  await settle()
  expect(w.get('[data-test="simulation-message"]').text()).toContain('T+1')
  expect(addSimulationTrades).not.toHaveBeenCalled()
  expect(w.find('[data-test="simulation-account"]').exists()).toBe(true)
 }finally{w.unmount()}
})

it('keeps the ledger and form when the market service is unavailable',async()=>{
 vi.mocked(addSimulationTrades).mockRejectedValue(new ApiError('MARKET_SERVICE_UNAVAILABLE','行情校验暂不可用，模拟流水未保存，请稍后重试',503))
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  await fillForm(w,{qty:'100',price:'10.00',fee:'0'})
  await w.get('[data-test="simulation-trade-form"]').trigger('submit')
  await settle()
  expect(addSimulationTrades).toHaveBeenCalledTimes(1)
  expect(w.get('[data-test="simulation-message"]').text()).toContain('行情校验暂不可用')
  expect(w.find('[data-test="simulation-account"]').exists()).toBe(true)
  expect((w.get('[data-test="sim-qty"]').element as HTMLInputElement).value).toBe('100')
 }finally{w.unmount()}
})

it('previews and fills the next trading day date and open without submitting',async()=>{
 const data={instrumentId:'SH600030',state:'AVAILABLE',priceBasis:'RAW',missingTradingDates:[],bars:[
  {date:'2026-12-01',tradeStatus:1,open:'10.00',high:'11.00',low:'9.00'},
  {date:'2026-12-02',tradeStatus:1,open:'10.50',high:'11.00',low:'10.00'},
 ]} as unknown as DailyResponse
 vi.mocked(daily).mockResolvedValue(data)
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  await fillForm(w,{qty:'100',price:'10.00',fee:'0',date:'2026-12-01'})
  await button(w,'以所填日期为信号日，查看下一成交日开盘价').trigger('click')
  await settle()
  expect(w.get('[data-test="simulation-fill-reference"]').text()).toContain('2026-12-02')
  await w.get('[data-test="simulation-fill-reference"]').trigger('click')
  await settle()
  expect((w.get('[data-test="sim-date"]').element as HTMLInputElement).value).toBe('2026-12-02')
  expect((w.get('[data-test="sim-price"]').element as HTMLInputElement).value).toBe('10.50')
  expect(addSimulationTrades).not.toHaveBeenCalled()
 }finally{w.unmount()}
})

it('calculates and fills fee components, keeping the final fee editable',async()=>{
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  await fillForm(w,{qty:'100',price:'10.00',fee:'0'})
  await w.get('[data-test="simulation-apply-fee"]').trigger('click')
  await settle()
  expect((w.get('[data-test="sim-fee"]').element as HTMLInputElement).value).toBe('5.01')
  expect(w.get('[data-test="simulation-fee-hint"]').text()).toContain('佣金 5.00 元')
  expect(w.get('[data-test="simulation-fee-hint"]').text()).toContain('过户费 0.01 元')
  await w.get('[data-test="sim-side"]').setValue('-1')
  await w.get('[data-test="simulation-apply-fee"]').trigger('click')
  await settle()
  expect((w.get('[data-test="sim-fee"]').element as HTMLInputElement).value).toBe('5.51')
  expect(w.get('[data-test="simulation-fee-hint"]').text()).toContain('印花税 0.50 元')
  expect(addSimulationTrades).not.toHaveBeenCalled()
 }finally{w.unmount()}
})

it('shows trade statistics immediately and loads equity, drawdown and CSI300 benchmark on demand',async()=>{
 const buy0={...trade,date:'2026-12-01',fee:0,seq:1}
 const sell={...buy0,date:'2026-12-02',qty:-100,price:1100,seq:2}
 const data:SimulationMarketHistory={
  from:'2026-12-01',to:'2026-12-02',
  stocks:{SH600030:{state:'AVAILABLE',points:[
   {date:'2026-12-01',close:'10.00',tradeStatus:1},
   {date:'2026-12-02',close:'11.00',tradeStatus:1},
  ]}},
  benchmark:{indexId:'CSI_300',state:'AVAILABLE',source:'expanded_daily+index_snapshot',points:[
   {date:'2026-12-01',close:'4000'},{date:'2026-12-02',close:'4400'},
  ]},
  warnings:[],
 }
 vi.mocked(getSimulationAccount).mockResolvedValueOnce(account({initialCashFen:200_000,revision:1,tradeCount:2,initialCashEditable:false}))
 vi.mocked(getSimulationTrades).mockResolvedValue([buy0,sell])
 vi.mocked(getSimulationMarketHistory).mockResolvedValue(data)
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  expect(w.get('[data-test="metric-sell-events"]').text()).toBe('1')
  expect(w.get('[data-test="metric-win-rate"]').text()).toBe('100.00%')
  expect(w.get('[data-test="metric-holding-days"]').text()).toBe('1.0')
  expect(getSimulationMarketHistory).not.toHaveBeenCalled()
  expect(w.find('[data-test="metric-max-drawdown"]').exists()).toBe(false)
  await w.get('[data-test="simulation-load-analytics"]').trigger('click')
  await settle()
  expect(getSimulationMarketHistory).toHaveBeenCalledTimes(1)
  expect(w.get('[data-test="metric-max-drawdown"]').text()).toBe('0.00%')
  expect(w.get('[data-test="metric-period-return"]').text()).toBe('5.00%')
  expect(w.get('[data-test="metric-benchmark-source"]').text()).toBe('沪深300')
  expect(w.get('[data-test="metric-benchmark-return"]').text()).toBe('10.00%')
  expect(w.get('[data-test="metric-excess-return"]').text()).toBe('-5.00%')
  expect(w.get('[data-test="simulation-analytics-status"]').text()).toContain('权益评价区间：2026-12-01 至 2026-12-02')
  expect(w.find('[data-test="simulation-analytics"] svg').exists()).toBe(true)
 }finally{w.unmount()}
})

it('shows frozen buy cash separately and includes it once in total assets',async()=>{
 vi.mocked(getSimulationAccount).mockResolvedValue(account({initialCashFen:200_000,frozenCashFen:100_500,openOrderCount:1,tradeCount:0,initialCashEditable:false}))
 vi.mocked(getSimulationOrders).mockResolvedValue([order()])
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  expect(w.get('[data-test="metric-frozen-cash"]').text()).toBe('1005.00 元')
  expect(w.get('[data-test="metric-cash"]').text()).toBe('995.00 元')
  expect(w.get('[data-test="metric-total-assets"]').text()).toBe('2,000.00 元')
  expect(w.get('[data-test="metric-total-return"]').text()).toBe('0.00%')
  expect(w.get('[data-test="simulation-frozen-hint"]').text()).toContain('未完成买入委托冻结 1005.00 元')
  expect(w.get('[data-test="simulation-account"]').text()).toContain('存在未完成模拟委托，已锁定')
  await w.get('[data-test="sim-tab-active-orders"]').trigger('click')
  expect(w.get('[data-test="order-list"]').text()).toContain('待处理')
 }finally{w.unmount()}
})

it('blocks a manual buy that would dip below frozen order cash before sending',async()=>{
 vi.mocked(getSimulationAccount).mockResolvedValue(account({initialCashFen:200_000,frozenCashFen:199_000,openOrderCount:1,tradeCount:0,initialCashEditable:false}))
 vi.mocked(getSimulationOrders).mockResolvedValue([order({limitPriceFen:198_000,feeUpperFen:1_000,reserveCashFen:199_000})])
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle()
  await fillForm(w,{qty:'100',price:'10.00',fee:'0'})
  await w.get('[data-test="simulation-trade-form"]').trigger('submit')
  await settle()
  expect(w.get('[data-test="simulation-message"]').text()).toContain('未完成买入委托已冻结 1990.00 元')
  expect(addSimulationTrades).not.toHaveBeenCalled()
  expect((w.get('[data-test="sim-qty"]').element as HTMLInputElement).value).toBe('100')
 }finally{w.unmount()}
})

it('blocks a manual sell exceeding shares left after pending sell order freeze',async()=>{
 vi.mocked(getSimulationAccount).mockResolvedValue(account({initialCashFen:200_000,revision:1,tradeCount:1,initialCashEditable:false,openOrderCount:1}))
 vi.mocked(getSimulationTrades).mockResolvedValue([trade])
 vi.mocked(getSimulationOrders).mockResolvedValue([order({side:-1,qty:100,limitPriceFen:1100,feeUpperFen:0,reserveCashFen:0,status:'PENDING',reasonCode:'WAITING_TARGET',reason:'待目标交易日 2026-12-17 开盘'})])
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle();await settle()
  await w.get('[data-test="sim-side"]').setValue('-1')
  await fillForm(w,{qty:'100',price:'11.00',fee:'0',date:'2026-12-16'})
  await w.get('[data-test="simulation-trade-form"]').trigger('submit')
  await settle()
  expect(w.get('[data-test="simulation-message"]').text()).toContain('卖出超过未冻结可卖数量')
  expect(w.get('[data-test="simulation-message"]').text()).toContain('已冻结 100 股')
  expect(addSimulationTrades).not.toHaveBeenCalled()
 }finally{w.unmount()}
})

it('shows order lifecycle in the order center and reloads the account after cancel',async()=>{
 vi.stubGlobal('confirm',vi.fn(()=>true))
 const cancelled=order({status:'CANCELLED',reasonCode:'USER_CANCELLED',reason:'用户撤销，冻结金额或股份已释放',updatedAt:'2026-12-16T02:05:00Z'})
 vi.mocked(getSimulationAccount).mockResolvedValueOnce(account({initialCashFen:200_000,frozenCashFen:105_501,openOrderCount:1,initialCashEditable:false})).mockResolvedValue(account({initialCashFen:200_000,frozenCashFen:0,openOrderCount:0,initialCashEditable:true}))
 vi.mocked(getSimulationOrders).mockResolvedValueOnce([order()]).mockResolvedValue([cancelled])
 vi.mocked(cancelSimulationOrder).mockResolvedValue(cancelled)
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle();await settle()
  expect(getSimulationOrders).toHaveBeenCalledTimes(1)
  await w.get('[data-test="sim-tab-active-orders"]').trigger('click')
  expect(w.get('[data-test="order-item"]').text()).toContain('待处理')
  expect(w.get('[data-test="order-item"]').text()).toContain('冻结 1055.01 元')
  expect(w.get('[data-test="metric-frozen-cash"]').text()).toBe('1055.01 元')
  await w.get('[data-test="order-cancel"]').trigger('click')
  await settle();await settle()
  expect(cancelSimulationOrder).toHaveBeenCalledWith('order-1')
  await w.get('[data-test="sim-tab-history-orders"]').trigger('click')
  expect(w.get('[data-test="order-item"]').text()).toContain('已撤销')
  expect(w.get('[data-test="metric-frozen-cash"]').text()).toBe('0.00 元')
  expect(getSimulationAccount).toHaveBeenCalledTimes(2)
  expect(getSimulationTrades).toHaveBeenCalledTimes(2)
 }finally{w.unmount()}
})

it('supports holdings quick buy/sell prefill, sorting, trade filters and closed cycle table',async()=>{
 const t1:Trade={date:'2026-12-01',id:'SZ300921',qty:200,price:1573,fee:503,note:'',seq:1,voided:false}
 const t2:Trade={date:'2026-12-05',id:'SH600030',qty:100,price:2000,fee:500,note:'',seq:2,voided:false}
 const t3:Trade={date:'2026-12-08',id:'SH600030',qty:-100,price:2200,fee:600,note:'',seq:3,voided:false}
 vi.mocked(getSimulationAccount).mockResolvedValue(account({initialCashFen:1000000,revision:1,tradeCount:3,initialCashEditable:false}))
 vi.mocked(getSimulationTrades).mockResolvedValue([t1,t2,t3])
 vi.mocked(summaries).mockResolvedValue([quote({instrumentId:'SZ300921',displayName:'南网科技',displayNameVerified:true,close:'17.12',lastTradeDate:'2026-12-10'})])
 const w=mount(SimBook,{props:{owner:'owner',initialOpen:true}})
 try{
  await settle();await settle()
  await w.get('[data-test="sim-tab-holdings"]').trigger('click')
  expect(w.get('[data-test="simulation-holdings"]').text()).toContain('南网科技')
  await w.get('[data-test="holding-sell-SZ300921"]').trigger('click')
  await settle()
  expect(w.get('[data-test="sim-tab-trade"]').attributes('aria-selected')).toBe('true')
  expect((w.get('[data-test="order-stock"]').element as HTMLInputElement).value).toBe('SZ300921')
  expect(w.get('[data-test="order-submit"]').text()).toBe('确认卖出')
  await w.get('[data-test="sim-tab-trades"]').trigger('click')
  await w.get('[data-test="trade-filter-pnl"]').setValue('win')
  expect(w.findAll('[data-test="simulation-trade"]')).toHaveLength(1)
  expect(w.get('[data-test="simulation-trade"]').text()).toContain('SH600030')
  await w.get('[data-test="sim-tab-analytics"]').trigger('click')
  expect(w.get('[data-test="simulation-closed-cycles"]').text()).toContain('3 天')
  expect(w.get('[data-test="simulation-closed-cycles"]').text()).toContain('+189.00')
 }finally{w.unmount()}
})

it('opens a confirmation dialog for converting an eligible post-cutoff order to intraday and displays conversion metadata',async()=>{
 vi.useFakeTimers()
 vi.setSystemTime(new Date('2026-12-29T05:15:00Z')) // 13:15 CST continuous session
 const waiting=order({orderId:'ord-sell-29',instrumentId:'SZ300921',side:-1,qty:200,limitPriceFen:1696,feeUpperFen:0,reserveCashFen:0,status:'PENDING',reasonCode:'WAITING_DATA',reason:'目标日（2026-12-29）行情尚未发布，冻结保留，等待行情更新',submittedDate:'2026-12-28',targetDate:'2026-12-29',cancelDeadline:'2026-12-29T01:30:00Z',intradayOrder:false})
 const past=order({orderId:'ord-past',instrumentId:'SH600030',side:1,qty:100,limitPriceFen:1000,status:'PENDING',reasonCode:'DATA_MISSING',reason:'缺行情',submittedDate:'2026-12-20',targetDate:'2026-12-21',cancelDeadline:'2026-12-21T01:30:00Z',intradayOrder:false})
 const converted=order({...waiting,intradayOrder:true,convertedFromMode:'NEXT_OPEN',convertedToIntradayAt:'2026-12-29T05:15:00Z',reasonCode:'INTRADAY_WAITING_QUOTE',reason:'等待转换后的新鲜买一报价，预占继续冻结',cancelDeadline:'2026-12-29T07:00:00Z'})
 vi.mocked(getSimulationOrders).mockResolvedValueOnce([waiting,past]).mockResolvedValue([converted,past])
 vi.mocked(convertSimulationOrderToIntraday).mockResolvedValue(converted)
 const w=mount(SimBook,{props:{owner:'owner'}})
 try{
  await settle();await settle()
  await w.get('[data-test="sim-tab-active-orders"]').trigger('click')
  const items=w.findAll('[data-test="order-item"]')
  expect(items).toHaveLength(2)
  expect(items[0].find('[data-test="order-convert-intraday"]').exists()).toBe(true)
  expect(items[1].find('[data-test="order-convert-intraday"]').exists()).toBe(false)
  expect(items[1].get('[data-test="order-convert-reason"]').text()).toContain('目标交易日已过去')
  await items[0].get('[data-test="order-convert-intraday"]').trigger('click')
  const dialog=w.get('[data-test="convert-dialog"]')
  expect(dialog.text()).toContain('ord-sell-29')
  expect(dialog.text()).toContain('200 股')
  expect(dialog.text()).toContain('16.96 元')
  expect(dialog.text()).toContain('买一价')
  await dialog.get('[data-test="convert-confirm"]').trigger('click')
  await settle();await settle()
  expect(convertSimulationOrderToIntraday).toHaveBeenCalledWith('ord-sell-29')
  expect(w.get('[data-test="order-converted-tag"]').text()).toContain('由次日开盘委托转为盘中卖出')
  expect(w.find('[data-test="convert-dialog"]').exists()).toBe(false)
 }finally{w.unmount();vi.useRealTimers()}
})
