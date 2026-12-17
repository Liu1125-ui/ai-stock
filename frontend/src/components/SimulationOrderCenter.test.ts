import {afterEach,beforeEach,expect,it,vi} from 'vitest'
import {flushPromises,mount} from '@vue/test-utils'
import SimulationOrderCenter from './SimulationOrderCenter.vue'
import {ApiError} from '../api/auth'
import {cancelSimulationOrder,getSimulationOrders,settleSimulationOrders,submitSimulationOrder} from '../api/simulation'
import type {SimulationAccount,SimulationOrder} from '../api/simulation'

vi.mock('../api/simulation',()=>({getSimulationOrders:vi.fn(),submitSimulationOrder:vi.fn(),cancelSimulationOrder:vi.fn(),settleSimulationOrders:vi.fn()}))

const account=(over:Partial<SimulationAccount>={}):SimulationAccount=>({initialCashFen:10000000,revision:1,tradeCount:0,initialCashEditable:true,maxInitialCashFen:100000000000,frozenCashFen:0,openOrderCount:0,...over})
const order=(over:Partial<SimulationOrder>={}):SimulationOrder=>({orderId:'order-1',instrumentId:'SH600030',side:1,qty:100,limitPriceFen:1050,feeUpperFen:501,reserveCashFen:105501,status:'PENDING',reasonCode:'WAITING_CALENDAR',reason:'等待交易日历确认下一交易日',submittedDate:'2026-12-16',targetDate:null,filledTradeSeq:null,filledPriceFen:null,filledFeeFen:null,filledAt:null,createdAt:'2026-12-16T02:00:00Z',updatedAt:'2026-12-16T02:00:00Z',...over})
const settle=async()=>{await flushPromises();await flushPromises()}
function mountCenter(owner='owner',acc:SimulationAccount|null=account()){return mount(SimulationOrderCenter,{props:{owner,account:acc}})}
async function fill(w:ReturnType<typeof mount>,values:{stock?:string;side?:number;qty:string;limit:string}){
 await w.get('[data-test="order-stock"]').setValue(values.stock??'SH600030')
 await w.get('[data-test="order-side"]').setValue(String(values.side??1))
 await w.get('[data-test="order-qty"]').setValue(values.qty)
 await w.get('[data-test="order-limit"]').setValue(values.limit)
}

beforeEach(()=>{vi.resetAllMocks();vi.mocked(getSimulationOrders).mockResolvedValue([])})
afterEach(()=>vi.unstubAllGlobals())

it('loads the order list and shows status, freeze, reason and filled details without automatic trading',async()=>{
 const filled=order({orderId:'order-2',status:'FILLED',reasonCode:null,reason:'开盘价 10.40 元不高于限价 10.50 元，已按开盘价成交',targetDate:'2026-12-17',filledTradeSeq:3,filledPriceFen:1040,filledFeeFen:501,filledAt:'2026-12-17T01:30:00Z'})
 vi.mocked(getSimulationOrders).mockResolvedValue([order(),filled,order({orderId:'order-3',status:'NEEDS_REVIEW',reasonCode:'MARKET_UNAVAILABLE',reason:'行情暂不可用，待核对',targetDate:'2026-12-17'}),order({orderId:'order-4',status:'EXPIRED',reasonCode:'LIMIT_NOT_MET',reason:'开盘价高于限价，未成交',targetDate:'2026-12-17'})])
 const w=mountCenter()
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
 const w=mountCenter()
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
 const w=mountCenter()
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
  await w.get('[data-test="order-side"]').setValue('-1')
  expect(w.find('[data-test="order-cash-hint"]').exists()).toBe(false)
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
 const w=mountCenter()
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

it('allows odd-lot sells with an estimated fee hint',async()=>{
 const pending=order({orderId:'order-sell',side:-1,qty:150,limitPriceFen:1050,feeUpperFen:0,reserveCashFen:0})
 vi.mocked(getSimulationOrders).mockResolvedValueOnce([]).mockResolvedValue([pending])
 vi.mocked(submitSimulationOrder).mockResolvedValue(pending)
 const w=mountCenter()
 try{
  await settle()
  await fill(w,{stock:'sh600030',side:-1,qty:'150',limit:'10.50'})
  expect(w.get('[data-test="order-estimate"]').text()).toContain('预计成交费用 5.81 元')
  await w.get('[data-test="order-form"]').trigger('submit')
  await settle()
  expect(submitSimulationOrder).toHaveBeenCalledWith(expect.objectContaining({side:-1,qty:150,limitPriceFen:1050}))
  expect(w.get('[data-test="order-item"]').text()).toContain('冻结 150 股可卖股份')
 }finally{w.unmount()}
})

it('reuses the same order id on an unknown submission result and starts fresh after success',async()=>{
 const pending=order({orderId:'order-retry'})
 vi.mocked(getSimulationOrders).mockResolvedValue([])
 vi.mocked(submitSimulationOrder).mockRejectedValueOnce(new Error('网络断开')).mockResolvedValueOnce(pending).mockResolvedValueOnce(pending)
 const w=mountCenter()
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
 const w=mountCenter()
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
 const w=mountCenter()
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
 const w=mountCenter()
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
 const w=mountCenter()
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
 const w=mountCenter()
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
