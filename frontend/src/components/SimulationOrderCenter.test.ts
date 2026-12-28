import {afterEach,beforeEach,expect,it,vi} from 'vitest'
import {flushPromises,mount} from '@vue/test-utils'
import SimulationOrderCenter from './SimulationOrderCenter.vue'
import {ApiError} from '../api/auth'
import {searchInstruments,summaries} from '../api/market'
import type {SimulationOverview} from './simulationReview'
import {cancelSimulationOrder,getSimulationOrders,settleSimulationOrders,submitSimulationOrder} from '../api/simulation'
import type {SimulationAccount,SimulationOrder} from '../api/simulation'

vi.mock('../api/simulation',()=>({getSimulationOrders:vi.fn(),submitSimulationOrder:vi.fn(),cancelSimulationOrder:vi.fn(),settleSimulationOrders:vi.fn()}))
vi.mock('../api/market',()=>({searchInstruments:vi.fn(),summaries:vi.fn()}))

const account=(over:Partial<SimulationAccount>={}):SimulationAccount=>({initialCashFen:10000000,revision:1,tradeCount:0,initialCashEditable:true,maxInitialCashFen:100000000000,frozenCashFen:0,openOrderCount:0,...over})
const order=(over:Partial<SimulationOrder>={}):SimulationOrder=>({orderId:'order-1',instrumentId:'SH600030',side:1,qty:100,limitPriceFen:1050,feeUpperFen:501,reserveCashFen:105501,status:'PENDING',reasonCode:'WAITING_CALENDAR',reason:'等待交易日历确认下一交易日',submittedDate:'2026-12-16',targetDate:null,filledTradeSeq:null,filledPriceFen:null,filledFeeFen:null,filledAt:null,createdAt:'2026-12-16T02:00:00Z',updatedAt:'2026-12-16T02:00:00Z',...over})
const overview=(over:Partial<SimulationOverview>={}):SimulationOverview=>({initialCashFen:1000000,frozenCashFen:0,cashFen:1000000,marketValueFen:null,totalAssetsFen:1000000,realizedFen:0,floatingFen:null,totalPnlFen:null,totalReturnPercent:null,totalFeesFen:0,totalBuyFen:0,totalSellFen:0,netInvestedFen:0,holdings:[],closed:[],valuationComplete:true,hasHoldings:false,...over})
const settle=async()=>{await flushPromises();await flushPromises()}
function mountCenter(owner='owner',acc:SimulationAccount|null=account(),view?:SimulationOverview){return mount(SimulationOrderCenter,{props:{owner,account:acc,overview:view}})}
async function fill(w:ReturnType<typeof mount>,values:{stock?:string;side?:number;qty:string;limit:string}){
 await w.get('[data-test="order-stock"]').setValue(values.stock??'SH600030')
 await w.get((values.side??1)===1?'[data-test="order-side-buy"]':'[data-test="order-side-sell"]').trigger('click')
 await w.get('[data-test="order-qty"]').setValue(values.qty)
 await w.get('[data-test="order-limit"]').setValue(values.limit)
}

beforeEach(()=>{vi.resetAllMocks();vi.mocked(getSimulationOrders).mockResolvedValue([]);vi.mocked(searchInstruments).mockResolvedValue({items:[],page:1,size:8,total:0});vi.mocked(summaries).mockResolvedValue([])})
afterEach(()=>vi.unstubAllGlobals())

it('loads the order list and shows status, freeze, reason and filled details without automatic trading',async()=>{
 const filled=order({orderId:'order-2',status:'FILLED',reasonCode:null,reason:'开盘价 10.40 元不高于限价 10.50 元，已按开盘价成交',targetDate:'2026-12-17',filledTradeSeq:3,filledPriceFen:1040,filledFeeFen:501,filledAt:'2026-12-17T01:30:00Z'})
 vi.mocked(getSimulationOrders).mockResolvedValue([order(),filled,order({orderId:'order-3',status:'NEEDS_REVIEW',reasonCode:'MARKET_UNAVAILABLE',reason:'行情暂不可用，待核对',targetDate:'2026-12-17'}),order({orderId:'order-4',status:'EXPIRED',reasonCode:'LIMIT_NOT_MET',reason:'开盘价高于限价，未成交',targetDate:'2026-12-17'})])
 const w=mountCenter('owner',account(),overview({cashFen:500000,holdings:[{id:'SH600030',qty:200,cost:200000,realized:0,closeFen:1050,quoteDate:'2026-12-16',quoteFreshness:'FRESH',marketValueFen:210000,floatingFen:10000,allocationPercent:100}]}))
 try{
  await settle()
  const items=w.findAll('[data-test="order-item"]')
  expect(items).toHaveLength(4)
  expect(items[0]!.text()).toContain('待处理')
  expect(items[0]!.text()).toContain('冻结 1055.01 元')
  expect(items[0]!.text()).toContain('目标交易日 待交易日历确认')
  expect(items[0]!.text()).toContain('等待交易日历确认下一交易日')
  expect(items[1]!.text()).toContain('已成交')
  expect(items[1]!.text()).toContain('成交流水 #3')
  expect(items[1]!.text()).toContain('成交价 10.40 元')
  expect(items[1]!.text()).toContain('费用 5.01 元')
  expect(items[1]!.text()).toContain('买入冻结已释放')
  expect(items[2]!.text()).toContain('待核对')
  expect(items[3]!.text()).toContain('已失效')
  expect(items[0]!.find('[data-test="order-cancel"]').exists()).toBe(true)
  expect(items[2]!.find('[data-test="order-cancel"]').exists()).toBe(true)
  expect(items[1]!.find('[data-test="order-cancel"]').exists()).toBe(false)
  expect(items[3]!.find('[data-test="order-cancel"]').exists()).toBe(false)
  expect(w.findAll('button').map(b=>b.text())).not.toContain('自动交易')
  expect(w.emitted('orders')?.[0]?.[0]).toHaveLength(4)
 }finally{w.unmount()}
})

it('recovers from a failed order list load with a retry action',async()=>{
 vi.mocked(getSimulationOrders).mockRejectedValueOnce(new Error('网络中断')).mockResolvedValueOnce([])
 const w=mountCenter('owner',account(),overview({cashFen:500000,holdings:[{id:'SH600030',qty:200,cost:200000,realized:0,closeFen:1050,quoteDate:'2026-12-16',quoteFreshness:'FRESH',marketValueFen:210000,floatingFen:10000,allocationPercent:100}]}))
 try{
  await settle()
  expect(w.get('[data-test="order-error"]').text()).toContain('委托列表读取失败')
  await w.get('[data-test="order-retry"]').trigger('click')
  await settle()
  expect(getSimulationOrders).toHaveBeenCalledTimes(2)
  expect(w.find('[data-test="order-error"]').exists()).toBe(false)
  expect(w.get('[data-test="order-empty"]').text()).toContain('还没有模拟委托')
 }finally{w.unmount()}
})

it('shows the cancel deadline and disables cancel after the cutoff while keeping server rejection',async()=>{
 const past=order({orderId:'past',targetDate:'2026-12-17',cancelDeadline:'2020-01-01T01:30:00Z'})
 const future=order({orderId:'future',targetDate:'2026-12-17',cancelDeadline:'2099-01-01T01:30:00Z'})
 vi.mocked(getSimulationOrders).mockResolvedValue([past,future])
 const w=mountCenter('owner',account(),overview({cashFen:500000,holdings:[{id:'SH600030',qty:200,cost:200000,realized:0,closeFen:1050,quoteDate:'2026-12-16',quoteFreshness:'FRESH',marketValueFen:210000,floatingFen:10000,allocationPercent:100}]}))
 try{
  await settle()
  const items=w.findAll('[data-test="order-item"]')
  expect(items[0]!.get('[data-test="order-deadline"]').text()).toContain('撤单截止')
  expect(items[0]!.get('[data-test="order-deadline"]').text()).toContain('已过开盘截止')
  expect(items[0]!.find('[data-test="order-cancel"]').exists()).toBe(false)
  expect(items[0]!.get('[data-test="order-cutoff-note"]').text()).toContain('等待结算')
  expect(items[1]!.find('[data-test="order-cancel"]').exists()).toBe(true)
  expect(items[1]!.get('[data-test="order-deadline"]').text()).toContain('开盘截止前可撤销')
 }finally{w.unmount()}
})

it('validates the order form before sending and shows a buy funding hint when initial cash is missing',async()=>{
 const w=mountCenter('owner',account({initialCashFen:null,initialCashEditable:true}))
 try{
  await settle()
  expect(w.get('[data-test="order-cash-hint"]').text()).toContain('需先设置初始资金')
  await w.get('[data-test="order-side-sell"]').trigger('click')
  expect(w.get('[data-test="order-no-holdings"]').text()).toContain('当前没有可卖模拟持仓')
  expect(w.find('[data-test="order-cash-hint"]').exists()).toBe(false)
  await w.get('[data-test="order-side-buy"]').trigger('click')
  await fill(w,{stock:'600030',qty:'100',limit:'10.50'})
  await w.get('[data-test="order-form"]').trigger('submit')
  await settle()
  expect(w.get('[data-test="order-message"]').text()).toContain('沪深股票代码')
  await fill(w,{stock:'sh600030',qty:'150',limit:'10.50'})
  await w.get('[data-test="order-form"]').trigger('submit')
  await settle()
  expect(w.get('[data-test="order-message"]').text()).toContain('100 股整数倍')
  await fill(w,{stock:'sh600030',qty:'100',limit:'0'})
  await w.get('[data-test="order-form"]').trigger('submit')
  await settle()
  expect(w.get('[data-test="order-message"]').text()).toContain('限价须为正数')
  expect(submitSimulationOrder).not.toHaveBeenCalled()
 }finally{w.unmount()}
})

it('submits a normalized buy order, shows the estimated freeze and clears the form',async()=>{
 const pending=order({orderId:'order-9'})
 vi.mocked(getSimulationOrders).mockResolvedValueOnce([]).mockResolvedValue([pending])
 vi.mocked(submitSimulationOrder).mockResolvedValue(pending)
 const w=mountCenter('owner',account(),overview({cashFen:500000,holdings:[{id:'SH600030',qty:200,cost:200000,realized:0,closeFen:1050,quoteDate:'2026-12-16',quoteFreshness:'FRESH',marketValueFen:210000,floatingFen:10000,allocationPercent:100}]}))
 try{
  await settle()
  await fill(w,{stock:'sh600030',qty:'100',limit:'10.50'})
  expect(w.get('[data-test="order-estimate"]').text()).toContain('预计冻结 1055.01 元')
  expect(w.get('[data-test="order-estimate"]').text()).toContain('费用上限 5.01 元')
  await w.get('[data-test="order-form"]').trigger('submit')
  await settle()
  expect(submitSimulationOrder).toHaveBeenCalledTimes(1)
  const payload=vi.mocked(submitSimulationOrder).mock.calls[0]![0]
  expect(payload).toMatchObject({instrumentId:'SH600030',side:1,qty:100,limitPriceFen:1050})
  expect(payload.orderId).toMatch(/^[0-9a-f-]{36}$/i)
  expect(w.get('[data-test="order-message"]').text()).toContain('模拟委托已提交（待处理）')
  expect((w.get('[data-test="order-qty"]').element as HTMLInputElement).value).toBe('')
  expect((w.get('[data-test="order-limit"]').element as HTMLInputElement).value).toBe('')
  expect(w.emitted('changed')).toHaveLength(1)
  expect(w.get('[data-test="order-item"]').text()).toContain('order-9')
 }finally{w.unmount()}
})

it('blocks fully reserved sells, exposes only matching orders and restores availability after cancellation',async()=>{
 const pending=order({orderId:'sell-200',side:-1,qty:200,reserveCashFen:0})
 vi.mocked(getSimulationOrders).mockResolvedValueOnce([pending,order({instrumentId:'SZ300921',side:-1})]).mockResolvedValue([])
 vi.mocked(cancelSimulationOrder).mockResolvedValue({...pending,status:'CANCELLED'})
 const w=mountCenter('owner',account(),overview({holdings:[{id:'SH600030',qty:200,cost:200000,realized:0,closeFen:1050,quoteDate:'2026-12-16',quoteFreshness:'FRESH',marketValueFen:210000,floatingFen:10000,allocationPercent:100}]}))
 try{
  await settle()
  await fill(w,{side:-1,qty:'200',limit:'10.50'})
  expect(w.get('[data-test="order-submit"]').attributes('disabled')).toBeDefined()
  await w.get('[data-test="order-pick-holding-SH600030"]').trigger('click')
  expect(w.find('[data-test="order-draft-hint"]').exists()).toBe(false)
  await w.get('[data-test="order-qty"]').setValue('200')
  expect(w.get('[data-test="order-draft-hint"]').text()).toContain('清空草稿不会撤销原委托')
  const notice=w.get('[data-test="pending-sells"]')
  expect(notice.text()).toContain('sell-200')
  expect(notice.text()).not.toContain('SZ300921')
  expect(w.find('[data-test="order-preview-card"]').exists()).toBe(false)
  await w.get('form').trigger('submit')
  expect(submitSimulationOrder).not.toHaveBeenCalled()
  vi.spyOn(window,'confirm').mockReturnValue(true)
  await notice.get('button').trigger('click')
  await settle()
  expect(w.find('[data-test="pending-sells"]').exists()).toBe(false)
  expect(w.get('[data-test="order-submit"]').attributes('disabled')).toBeUndefined()
 }finally{vi.restoreAllMocks();w.unmount()}
})

it('allows odd-lot sells with an estimated fee hint',async()=>{
 const pending=order({orderId:'order-sell',side:-1,qty:150,limitPriceFen:1050,feeUpperFen:0,reserveCashFen:0})
 vi.mocked(getSimulationOrders).mockResolvedValueOnce([]).mockResolvedValue([pending])
 vi.mocked(submitSimulationOrder).mockResolvedValue(pending)
 const w=mountCenter('owner',account(),overview({cashFen:500000,holdings:[{id:'SH600030',qty:200,cost:200000,realized:0,closeFen:1050,quoteDate:'2026-12-16',quoteFreshness:'FRESH',marketValueFen:210000,floatingFen:10000,allocationPercent:100}]}))
 try{
  await settle()
  await fill(w,{stock:'sh600030',side:-1,qty:'150',limit:'10.50'})
  expect(w.get('[data-test="order-estimate"]').text()).toContain('预计成交费用 5.81 元')
  expect(w.get('[data-test="order-preview-card"]').text()).toContain('预计卖出明细')
  expect(w.get('[data-test="order-preview-card"]').text()).toContain('以上按委托价格估算，实际结果以模拟成交为准')
  await w.get('[data-test="order-form"]').trigger('submit')
  await settle()
  expect(submitSimulationOrder).toHaveBeenCalledWith(expect.objectContaining({side:-1,qty:150,limitPriceFen:1050}))
  expect(w.get('[data-test="order-item"]').text()).toContain('冻结 150 股可卖股份')
  expect(w.emitted('submitted')).toHaveLength(1)
  expect(w.find('[data-test="order-draft-hint"]').exists()).toBe(false)
  expect(w.get('[data-test="pending-sells"]').text()).toContain('150 股')
  expect(w.get('[data-test="order-submit"]').attributes('disabled')).toBeUndefined()

 }finally{w.unmount()}
})

it('reuses the same order id on an unknown submission result and starts fresh after success',async()=>{
 const pending=order({orderId:'order-retry'})
 vi.mocked(getSimulationOrders).mockResolvedValue([])
 vi.mocked(submitSimulationOrder).mockRejectedValueOnce(new Error('网络断开')).mockResolvedValueOnce(pending).mockResolvedValueOnce(pending)
 const w=mountCenter('owner',account(),overview({cashFen:500000,holdings:[{id:'SH600030',qty:200,cost:200000,realized:0,closeFen:1050,quoteDate:'2026-12-16',quoteFreshness:'FRESH',marketValueFen:210000,floatingFen:10000,allocationPercent:100}]}))
 try{
  await settle()
  await fill(w,{qty:'100',limit:'10.50'})
  await w.get('[data-test="order-form"]').trigger('submit')
  await settle()
  expect(w.get('[data-test="order-message"]').text()).toContain('结果未知')
  expect(w.get('[data-test="order-message"]').text()).toContain('复用原委托号')
  await w.get('[data-test="order-form"]').trigger('submit')
  await settle()
  const first=vi.mocked(submitSimulationOrder).mock.calls[0]![0]
  const second=vi.mocked(submitSimulationOrder).mock.calls[1]![0]
  expect(second.orderId).toBe(first.orderId)
  expect((w.get('[data-test="order-qty"]').element as HTMLInputElement).value).toBe('')
  await fill(w,{qty:'100',limit:'10.50'})
  await w.get('[data-test="order-form"]').trigger('submit')
  await settle()
  const third=vi.mocked(submitSimulationOrder).mock.calls[2]![0]
  expect(third.orderId).not.toBe(first.orderId)
 }finally{w.unmount()}
})

it('clears the retry order id after a definite rejection such as insufficient cash',async()=>{
 vi.mocked(getSimulationOrders).mockResolvedValue([])
 vi.mocked(submitSimulationOrder).mockRejectedValueOnce(new ApiError('SIMULATION_ORDER_CASH_INSUFFICIENT','可用现金不足，无法冻结',422)).mockResolvedValueOnce(order({orderId:'order-new'}))
 const w=mountCenter('owner',account(),overview({cashFen:500000,holdings:[{id:'SH600030',qty:200,cost:200000,realized:0,closeFen:1050,quoteDate:'2026-12-16',quoteFreshness:'FRESH',marketValueFen:210000,floatingFen:10000,allocationPercent:100}]}))
 try{
  await settle()
  await fill(w,{qty:'100',limit:'10.50'})
  await w.get('[data-test="order-form"]').trigger('submit')
  await settle()
  expect(w.get('[data-test="order-message"]').text()).toContain('可用现金不足')
  await w.get('[data-test="order-form"]').trigger('submit')
  await settle()
  const first=vi.mocked(submitSimulationOrder).mock.calls[0]![0]
  const second=vi.mocked(submitSimulationOrder).mock.calls[1]![0]
  expect(second.orderId).not.toBe(first.orderId)
  expect(w.get('[data-test="order-message"]').text()).toContain('模拟委托已提交')
 }finally{w.unmount()}
})

it('cancels a pending order only after confirmation, refreshes the list and reports conflicts',async()=>{
 vi.stubGlobal('confirm',vi.fn(()=>false))
 const pending=order({orderId:'order-1'})
 const cancelled=order({orderId:'order-1',status:'CANCELLED',reasonCode:'USER_CANCELLED',reason:'用户撤销，冻结金额或股份已释放'})
 vi.mocked(getSimulationOrders).mockResolvedValueOnce([pending]).mockResolvedValue([cancelled])
 vi.mocked(cancelSimulationOrder).mockResolvedValue(cancelled)
 const w=mountCenter('owner',account(),overview({cashFen:500000,holdings:[{id:'SH600030',qty:200,cost:200000,realized:0,closeFen:1050,quoteDate:'2026-12-16',quoteFreshness:'FRESH',marketValueFen:210000,floatingFen:10000,allocationPercent:100}]}))
 try{
  await settle()
  await w.get('[data-test="order-cancel"]').trigger('click')
  await settle()
  expect(cancelSimulationOrder).not.toHaveBeenCalled()
  vi.stubGlobal('confirm',vi.fn(()=>true))
  await w.get('[data-test="order-cancel"]').trigger('click')
  await settle();await settle()
  expect(cancelSimulationOrder).toHaveBeenCalledWith('order-1')
  expect(w.get('[data-test="order-item"]').text()).toContain('已撤销')
  expect(w.find('[data-test="order-cancel"]').exists()).toBe(false)
  expect(w.get('[data-test="order-message"]').text()).toContain('冻结已释放')
  expect(w.emitted('changed')).toHaveLength(1)
 }finally{w.unmount()}
})

it('reports a cancel conflict and reloads the latest order state',async()=>{
 vi.stubGlobal('confirm',vi.fn(()=>true))
 vi.mocked(getSimulationOrders).mockResolvedValueOnce([order({status:'NEEDS_REVIEW',reasonCode:'MARKET_UNAVAILABLE',reason:'行情暂不可用，待核对'})]).mockResolvedValueOnce([order({status:'FILLED',reasonCode:null,reason:'已按开盘价成交',targetDate:'2026-12-17',filledTradeSeq:1,filledPriceFen:1040,filledFeeFen:501,filledAt:'2026-12-17T01:30:00Z'})])
 vi.mocked(cancelSimulationOrder).mockRejectedValue(new ApiError('SIMULATION_ORDER_NOT_CANCELLABLE','委托已成交，不能撤销',409))
 const w=mountCenter('owner',account(),overview({cashFen:500000,holdings:[{id:'SH600030',qty:200,cost:200000,realized:0,closeFen:1050,quoteDate:'2026-12-16',quoteFreshness:'FRESH',marketValueFen:210000,floatingFen:10000,allocationPercent:100}]}))
 try{
  await settle()
  await w.get('[data-test="order-cancel"]').trigger('click')
  await settle();await settle()
  expect(w.get('[data-test="order-message"]').text()).toContain('不能撤销')
  expect(w.get('[data-test="order-item"]').text()).toContain('已成交')
  expect(w.emitted('changed')).toHaveLength(1)
 }finally{w.unmount()}
})

it('checks due orders on demand and appends settled orders to the list',async()=>{
 const filled=order({orderId:'order-1',status:'FILLED',reasonCode:null,reason:'已按开盘价成交',targetDate:'2026-12-17',filledTradeSeq:2,filledPriceFen:1040,filledFeeFen:501,filledAt:'2026-12-17T01:30:00Z'})
 vi.mocked(getSimulationOrders).mockResolvedValueOnce([order()]).mockResolvedValue([order(),filled])
 vi.mocked(settleSimulationOrders).mockResolvedValue([order(),filled])
 const w=mountCenter('owner',account(),overview({cashFen:500000,holdings:[{id:'SH600030',qty:200,cost:200000,realized:0,closeFen:1050,quoteDate:'2026-12-16',quoteFreshness:'FRESH',marketValueFen:210000,floatingFen:10000,allocationPercent:100}]}))
 try{
  await settle()
  await w.get('[data-test="order-settle"]').trigger('click')
  await settle()
  expect(settleSimulationOrders).toHaveBeenCalledTimes(1)
  expect(w.get('[data-test="order-message"]').text()).toContain('已检查到期委托')
  expect(w.findAll('[data-test="order-item"]')).toHaveLength(2)
  expect(w.emitted('changed')).toHaveLength(1)
 }finally{w.unmount()}
})

it('shows a clear error when checking due orders fails, and resets on owner change',async()=>{
 vi.mocked(getSimulationOrders).mockResolvedValueOnce([order()]).mockResolvedValue([])
 vi.mocked(settleSimulationOrders).mockRejectedValue(new ApiError('SIMULATION_ORDER_DISABLED','模拟委托结算暂不可用',503))
 const w=mountCenter('owner',account(),overview({cashFen:500000,holdings:[{id:'SH600030',qty:200,cost:200000,realized:0,closeFen:1050,quoteDate:'2026-12-16',quoteFreshness:'FRESH',marketValueFen:210000,floatingFen:10000,allocationPercent:100}]}))
 try{
  await settle()
  await w.get('[data-test="order-settle"]').trigger('click')
  await settle()
  expect(w.get('[data-test="order-message"]').text()).toContain('模拟委托结算暂不可用')
  await w.setProps({owner:'other'})
  await settle()
  expect(getSimulationOrders).toHaveBeenCalledTimes(2)
  expect(w.find('[data-test="order-item"]').exists()).toBe(false)
  expect(w.find('[data-test="order-message"]').exists()).toBe(false)
 }finally{w.unmount()}
})

it('searches stocks by name, picks a suggestion with the keyboard and never submits on selection',async()=>{
 vi.mocked(searchInstruments).mockResolvedValue({items:[{instrumentId:'SH600030',ticker:'600030',displayName:'中信证券',displayNameVerified:true,listingStatus:'ACTIVE',forecastCapability:'NOT_EVALUATED',forecastReason:'',summary:{instrumentId:'SH600030',state:'AVAILABLE',versionId:null,provider:null,priceBasis:'RAW',lastTradeDate:null,close:null,freshness:'UNKNOWN',lastUpdateError:null}}],page:1,size:8,total:1})
 const w=mountCenter('owner',account(),overview({cashFen:500000,holdings:[{id:'SH600030',qty:200,cost:200000,realized:0,closeFen:1050,quoteDate:'2026-12-16',quoteFreshness:'FRESH',marketValueFen:210000,floatingFen:10000,allocationPercent:100}]}))
 try{
  await settle()
  const input=w.get('[data-test="order-stock"]')
  await input.setValue('中信')
  await new Promise(resolve=>setTimeout(resolve,280))
  await settle()
  expect(searchInstruments).toHaveBeenCalledWith('中信',1,8)
  expect(w.find('[data-test="order-stock-suggestions"]').exists()).toBe(true)
  await input.trigger('keydown',{key:'ArrowDown'})
  await input.trigger('keydown',{key:'Enter'})
  expect((w.get('[data-test="order-stock"]').element as HTMLInputElement).value).toBe('SH600030')
  expect(w.get('[data-test="order-stock-name"]').text()).toContain('中信证券')
  expect(w.find('[data-test="order-stock-suggestions"]').exists()).toBe(false)
  expect(submitSimulationOrder).not.toHaveBeenCalled()
 }finally{w.unmount()}
})

const suggestionPage = (code: string, name: string) => ({
 items:[{instrumentId:code,ticker:code.slice(2),displayName:name,displayNameVerified:true,listingStatus:'ACTIVE' as const,forecastCapability:'NOT_EVALUATED' as const,forecastReason:'',summary:{instrumentId:code,state:'AVAILABLE' as const,versionId:null,provider:null,priceBasis:'RAW' as const,lastTradeDate:null,close:null,freshness:'UNKNOWN' as const,lastUpdateError:null}}],
 page:1,size:8,total:1,
})
function deferredSearch(){
 let resolve!:(page:Awaited<ReturnType<typeof searchInstruments>>)=>void
 let reject!:(reason:Error)=>void
 const result=new Promise<Awaited<ReturnType<typeof searchInstruments>>>((ok,fail)=>{resolve=ok;reject=fail})
 return {result,resolve,reject}
}

it.each(['SZ000001',''])('ignores an old stock search after replacing the input with %j',async(value)=>{
 vi.useFakeTimers()
 const pending=deferredSearch()
 vi.mocked(searchInstruments).mockReturnValueOnce(pending.result)
 const w=mountCenter('owner',account(),overview({cashFen:500000,holdings:[{id:'SH600030',qty:200,cost:200000,realized:0,closeFen:1050,quoteDate:'2026-12-16',quoteFreshness:'FRESH',marketValueFen:210000,floatingFen:10000,allocationPercent:100}]}))
 try{
  const input=w.get('[data-test="order-stock"]')
  await input.setValue('旧股票')
  await vi.advanceTimersByTimeAsync(220)
  expect(searchInstruments).toHaveBeenCalledTimes(1)
  await input.setValue(value)
  pending.resolve(suggestionPage('SH600030','旧股票'))
  await settle()
  expect(w.find('[data-test="order-stock-suggestions"]').exists()).toBe(false)
  expect((input.element as HTMLInputElement).value).toBe(value)
  expect(submitSimulationOrder).not.toHaveBeenCalled()
 }finally{w.unmount();vi.useRealTimers()}
})

it('hides stale matches during debounce and preserves newer matches after an old request rejects',async()=>{
 vi.useFakeTimers()
 const first=deferredSearch(),second=deferredSearch()
 vi.mocked(searchInstruments).mockReturnValueOnce(first.result).mockReturnValueOnce(second.result)
 const w=mountCenter('owner',account(),overview({cashFen:500000,holdings:[{id:'SH600030',qty:200,cost:200000,realized:0,closeFen:1050,quoteDate:'2026-12-16',quoteFreshness:'FRESH',marketValueFen:210000,floatingFen:10000,allocationPercent:100}]}))
 try{
  const input=w.get('[data-test="order-stock"]')
  await input.setValue('第一只')
  await vi.advanceTimersByTimeAsync(220)
  await input.setValue('第二只')
  await vi.advanceTimersByTimeAsync(220)
  await input.setValue('第三只')
  first.resolve(suggestionPage('SH600030','第一只'))
  await settle()
  expect(w.find('[data-test="order-stock-suggestions"]').exists()).toBe(false)
  vi.mocked(searchInstruments).mockResolvedValueOnce(suggestionPage('SZ000001','第三只'))
  await vi.advanceTimersByTimeAsync(220)
  await settle()
  expect(w.get('[data-test="order-stock-suggestions"]').text()).toContain('第三只')
  second.reject(new Error('obsolete search failed'))
  await settle()
  expect(w.get('[data-test="order-stock-suggestions"]').text()).toContain('第三只')
 }finally{w.unmount();vi.useRealTimers()}
})

it('does not reopen suggestions on a late response after the input is blurred',async()=>{
 vi.useFakeTimers()
 const pending=deferredSearch()
 vi.mocked(searchInstruments).mockReturnValueOnce(pending.result)
 const w=mountCenter('owner',account(),overview({cashFen:500000,holdings:[{id:'SH600030',qty:200,cost:200000,realized:0,closeFen:1050,quoteDate:'2026-12-16',quoteFreshness:'FRESH',marketValueFen:210000,floatingFen:10000,allocationPercent:100}]}))
 try{
  const input=w.get('[data-test="order-stock"]')
  await input.setValue('中信')
  await vi.advanceTimersByTimeAsync(220)
  await input.trigger('blur')
  pending.resolve(suggestionPage('SH600030','中信证券'))
  await settle()
  expect(w.find('[data-test="order-stock-suggestions"]').exists()).toBe(false)
  await input.trigger('focus')
  expect(w.get('[data-test="order-stock-suggestions"]').text()).toContain('中信证券')
 }finally{w.unmount();vi.useRealTimers()}
})


it('fills buy quick ratios from available cash, frozen and the fee cap without submitting',async()=>{
 const w=mountCenter('owner',account(),overview({cashFen:1000000,frozenCashFen:0}))
 try{
  await settle()
  await fill(w,{stock:'SH600030',qty:'',limit:'10.00'})
  expect(w.get('[data-test="order-available"]').text()).toContain('可用资金 10000.00 元')
  expect(w.get('[data-test="order-available"]').text()).toContain('已扣除未完成买入委托冻结 0.00 元')
  expect(w.get('[data-test="order-ratio-max"]').text()).toContain('最多可买 900 股')
  await w.get('[data-test="order-ratio-quarter"]').trigger('click')
  expect((w.get('[data-test="order-qty"]').element as HTMLInputElement).value).toBe('200')
  await w.get('[data-test="order-ratio-third"]').trigger('click')
  expect((w.get('[data-test="order-qty"]').element as HTMLInputElement).value).toBe('300')
  await w.get('[data-test="order-ratio-half"]').trigger('click')
  expect((w.get('[data-test="order-qty"]').element as HTMLInputElement).value).toBe('400')
  expect(w.get('[data-test="order-ratio-note"]').text()).toContain('只填数量，未提交委托')
  await w.get('[data-test="order-ratio-all"]').trigger('click')
  expect((w.get('[data-test="order-qty"]').element as HTMLInputElement).value).toBe('900')
  expect(w.get('[data-test="order-estimate"]').text()).toContain('预计冻结')
  expect(submitSimulationOrder).not.toHaveBeenCalled()
 }finally{w.unmount()}
})

it('shows sell available quantity net of frozen sell orders and fills sell ratios from it',async()=>{
 vi.mocked(getSimulationOrders).mockResolvedValue([order({orderId:'s1',side:-1,qty:200,status:'PENDING'})])
 const w=mountCenter('owner',account(),overview({cashFen:500000,holdings:[{id:'SH600030',qty:500}] as SimulationOverview['holdings']}))
 try{
  await settle()
  await fill(w,{stock:'SH600030',side:-1,qty:'',limit:'10.50'})
  expect(w.get('[data-test="order-available"]').text()).toContain('可用数量 300 股')
  expect(w.get('[data-test="order-available"]').text()).toContain('未完成卖出委托冻结 200 股')
  expect(w.get('[data-test="order-ratio-max"]').text()).toContain('最多可卖 300 股')
  await w.get('[data-test="order-ratio-half"]').trigger('click')
  expect((w.get('[data-test="order-qty"]').element as HTMLInputElement).value).toBe('150')
  await w.get('[data-test="order-ratio-quarter"]').trigger('click')
  expect((w.get('[data-test="order-qty"]').element as HTMLInputElement).value).toBe('75')
  await w.get('[data-test="order-ratio-all"]').trigger('click')
  expect((w.get('[data-test="order-qty"]').element as HTMLInputElement).value).toBe('300')
  expect(submitSimulationOrder).not.toHaveBeenCalled()
 }finally{w.unmount()}
})

it('warns about an unsaved draft before unload and clears it on demand',async()=>{
 const w=mountCenter('owner',account(),overview({cashFen:500000,holdings:[{id:'SH600030',qty:200,cost:200000,realized:0,closeFen:1050,quoteDate:'2026-12-16',quoteFreshness:'FRESH',marketValueFen:210000,floatingFen:10000,allocationPercent:100}]}))
 try{
  await settle()
  expect(w.find('[data-test="order-draft-hint"]').exists()).toBe(false)
  await w.get('[data-test="order-qty"]').setValue('100')
  expect(w.get('[data-test="order-draft-hint"]').text()).toContain('尚未提交')
  const event=new Event('beforeunload',{cancelable:true})
  window.dispatchEvent(event)
  expect(event.defaultPrevented).toBe(true)
  await w.get('[data-test="order-clear-draft"]').trigger('click')
  expect((w.get('[data-test="order-qty"]').element as HTMLInputElement).value).toBe('')
  expect(w.find('[data-test="order-draft-hint"]').exists()).toBe(false)
  const after=new Event('beforeunload',{cancelable:true})
  window.dispatchEvent(after)
  expect(after.defaultPrevented).toBe(false)
 }finally{w.unmount()}
})

it('renders holding picker in sell mode, supports price steppers, and warns on stale quotes',async()=>{
 vi.mocked(summaries).mockResolvedValue([{instrumentId:'SZ300921',displayName:'南网科技',displayNameVerified:true,state:'AVAILABLE',versionId:'v1',provider:'test',priceBasis:'RAW',lastTradeDate:'2026-12-10',close:'17.12',freshness:'STALE',lastUpdateError:null} as any])
 const w=mountCenter('owner',account(),overview({cashFen:500000,holdings:[{id:'SZ300921',qty:200,cost:315103,realized:0,closeFen:1712,quoteDate:'2026-12-10',quoteFreshness:'STALE',marketValueFen:342400,floatingFen:27297,allocationPercent:100}]}))
 try{
  await settle()
  await w.get('[data-test="order-side-sell"]').trigger('click')
  expect(w.get('[data-test="order-submit"]').text()).toBe('确认卖出')
  await w.get('[data-test="order-pick-holding-SZ300921"]').trigger('click')
  await settle()
  expect((w.get('[data-test="order-stock"]').element as HTMLInputElement).value).toBe('SZ300921')
  expect((w.get('[data-test="order-limit"]').element as HTMLInputElement).value).toBe('17.12')
  expect(w.get('[data-test="order-quote-warning"]').text()).toContain('近期日线有缺失')
  await w.get('[data-test="order-limit-inc"]').trigger('click')
  expect((w.get('[data-test="order-limit"]').element as HTMLInputElement).value).toBe('17.13')
  await w.get('[data-test="order-limit-dec"]').trigger('click')
  expect((w.get('[data-test="order-limit"]').element as HTMLInputElement).value).toBe('17.12')
  await w.get('[data-test="order-ratio-all"]').trigger('click')
  const card=w.get('[data-test="order-preview-card"]').text()
  expect(card).toContain('3,424.00 元')
  expect(card).toContain('3,151.03 元')
  expect(card).toContain('6.74 元')
  expect(card).toContain('+266.23 元')
  expect(card).toContain('+8.45%')
  expect(submitSimulationOrder).not.toHaveBeenCalled()
 }finally{w.unmount()}
})
