import {beforeEach,expect,it,vi} from 'vitest'
import {flushPromises,mount} from '@vue/test-utils'
import {ApiError} from '../../api/auth'
import * as api from '../../api/portfolioLedger'
import Panel from './PortfolioLedgerPanel.vue'
import {todayShanghai} from './portfolioLedgerView'

vi.mock('../../api/portfolioLedger',()=>({
  portfolioLedger:vi.fn(),portfolioTransactions:vi.fn(),openPortfolioLedger:vi.fn(),appendPortfolioTransaction:vi.fn()
}))

const inactive:api.PortfolioLedgerState={active:false,startDate:null,revision:0,cashFen:0,openingPositions:[],positions:[],transactionCount:0,openedAt:null}
const activeState:api.PortfolioLedgerState={
  active:true,startDate:'2026-09-01',revision:2,cashFen:435200,
  openingPositions:[{instrumentId:'SH600030',quantity:100,averageCost:'10.000000'}],
  positions:[{instrumentId:'SH600030',quantity:60,averageCost:'10.000000'},{instrumentId:'SZ000002',quantity:100,averageCost:'20.050000'}],
  transactionCount:2,openedAt:'2026-09-01T01:00:00Z'
}
const rows:api.LedgerTransaction[]=[
  {seq:1,txId:'11111111-1111-1111-1111-111111111111',type:'BUY',instrumentId:'SZ000002',tradeDate:'2026-09-02',quantity:100,priceFen:2000,feeFen:500,amountFen:-200500,note:'建仓',createdAt:'2026-09-02T01:00:00Z'},
  {seq:2,txId:'22222222-2222-2222-2222-222222222222',type:'SELL',instrumentId:'SH600030',tradeDate:'2026-09-03',quantity:40,priceFen:1050,feeFen:200,amountFen:41800,note:'',createdAt:'2026-09-03T01:00:00Z'}
]
const mountPanel=(owner='owner')=>mount(Panel,{props:{owner}})

beforeEach(()=>{
  vi.resetAllMocks()
  vi.mocked(api.portfolioLedger).mockResolvedValue(inactive)
  vi.mocked(api.portfolioTransactions).mockResolvedValue({items:[]})
})

it('explains the ledger, defaults start date to Shanghai today and opens with confirmation',async()=>{
  const w=mountPanel()
  try{
    await flushPromises()
    expect(w.text()).toContain('仅作个人记录与复盘，不构成投资建议')
    expect(w.text()).toContain('启用后手工持仓的新增、编辑、移除和 CSV 导入将被锁定')
    const input=w.get('[data-test="ledger-start-date"]').element as HTMLInputElement
    expect(input.value).toBe(todayShanghai())
    vi.mocked(api.openPortfolioLedger).mockResolvedValue(activeState)
    await w.get('[data-test="ledger-start-date"]').setValue('2026-09-01')
    await w.get('[data-test="ledger-open"]').trigger('click')
    await flushPromises()
    expect(api.openPortfolioLedger).toHaveBeenCalledWith('2026-09-01')
    expect(w.emitted('change')?.at(-1)?.[0]).toEqual(activeState)
    expect(w.text()).toContain('组合账本已启用')
    expect(w.get('[data-test="ledger-cash"]').text()).toBe('4352.00')
  }finally{w.unmount()}
})

it('shows opening snapshot, derived holdings, quantity reconciliation and transactions',async()=>{
  vi.mocked(api.portfolioLedger).mockResolvedValue(activeState)
  vi.mocked(api.portfolioTransactions).mockResolvedValue({items:rows})
  const w=mountPanel()
  try{
    await flushPromises()
    expect(w.get('[data-test="ledger-opening"]').text()).toContain('SH600030')
    expect(w.get('[data-test="ledger-positions"]').text()).toContain('20.050000')
    const reconcile=w.get('[data-test="ledger-reconcile"]').text()
    expect(reconcile).toContain('SH600030')
    expect(reconcile).toContain('SZ000002')
    const table=w.get('[data-test="ledger-transactions"]').text()
    expect(table).toContain('买入')
    expect(table).toContain('20.00')
    expect(table).toContain('5.00')
    expect(table).toContain('-2005.00')
    expect(table).toContain('建仓')
    expect(w.get('[data-test="ledger-count"]').text()).toBe('2 / 1000')
  }finally{w.unmount()}
})

it('switches dynamic fields by transaction type',async()=>{
  vi.mocked(api.portfolioLedger).mockResolvedValue(activeState)
  const w=mountPanel()
  try{
    await flushPromises()
    expect(w.find('[data-test="tx-instrument"]').exists()).toBe(true)
    expect(w.find('[data-test="tx-quantity"]').exists()).toBe(true)
    expect(w.find('[data-test="tx-price"]').exists()).toBe(true)
    expect(w.find('[data-test="tx-fee"]').exists()).toBe(true)
    expect(w.find('[data-test="tx-amount"]').exists()).toBe(false)
    await w.get('[data-test="tx-type"]').setValue('DEPOSIT')
    expect(w.find('[data-test="tx-instrument"]').exists()).toBe(false)
    expect(w.find('[data-test="tx-quantity"]').exists()).toBe(false)
    expect(w.find('[data-test="tx-price"]').exists()).toBe(false)
    expect(w.find('[data-test="tx-amount"]').exists()).toBe(true)
    await w.get('[data-test="tx-type"]').setValue('CORRECTION')
    expect(w.find('[data-test="tx-instrument"]').exists()).toBe(true)
    expect(w.find('[data-test="tx-quantity"]').exists()).toBe(true)
    expect(w.find('[data-test="tx-amount"]').exists()).toBe(true)
    // 更正必须填写备注，客户端校验不调用接口。
    await w.get('[data-test="tx-quantity"]').setValue('10')
    await w.get('[data-test="tx-instrument"]').setValue('SZ000002')
    await w.get('[data-test="tx-submit"]').trigger('submit')
    expect(api.appendPortfolioTransaction).not.toHaveBeenCalled()
    expect(w.get('[data-test="ledger-error"]').text()).toContain('更正流水必须填写备注')
  }finally{w.unmount()}
})

it('submits BUY with client UUID and exact string amounts, then reloads transactions',async()=>{
  vi.mocked(api.portfolioLedger).mockResolvedValue(activeState)
  vi.mocked(api.portfolioTransactions).mockResolvedValueOnce({items:rows}).mockResolvedValueOnce({items:rows})
  vi.mocked(api.appendPortfolioTransaction).mockResolvedValue({
    transaction:{...rows[0]!,seq:3,txId:'33333333-3333-3333-3333-333333333333'},
    ledger:{...activeState,revision:3,cashFen:234700,transactionCount:3}
  })
  const w=mountPanel()
  try{
    await flushPromises()
    await w.get('[data-test="tx-instrument"]').setValue('sz000002')
    await w.get('[data-test="tx-date"]').setValue('2026-09-04')
    await w.get('[data-test="tx-quantity"]').setValue('100')
    await w.get('[data-test="tx-price"]').setValue('20.00')
    await w.get('[data-test="tx-fee"]').setValue('5.00')
    await w.get('[data-test="tx-note"]').setValue(' 建仓 ')
    await w.get('[data-test="tx-submit"]').trigger('submit')
    await flushPromises()
    const payload=vi.mocked(api.appendPortfolioTransaction).mock.calls[0]![0]
    expect(payload.txId).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i)
    expect(payload).toMatchObject({type:'BUY',instrumentId:'SZ000002',tradeDate:'2026-09-04',quantity:100,price:'20.00',fee:'5.00',note:'建仓'})
    expect(w.emitted('change')?.at(-1)?.[0]).toMatchObject({revision:3,cashFen:234700})
    expect(w.get('[data-test="ledger-notice"]').text()).toContain('已记录第 3 笔流水')
    expect((w.get('[data-test="tx-quantity"]').element as HTMLInputElement).value).toBe('')
    expect(api.portfolioTransactions).toHaveBeenCalledTimes(2)
  }finally{w.unmount()}
})

it('reuses the original txId after a network failure and surfaces 422 errors',async()=>{
  vi.mocked(api.portfolioLedger).mockResolvedValue(activeState)
  vi.mocked(api.portfolioTransactions).mockResolvedValueOnce({items:rows}).mockResolvedValue({items:rows})
  vi.mocked(api.appendPortfolioTransaction).mockRejectedValueOnce(new ApiError('NETWORK_UNAVAILABLE','连接失败，请稍后重试',0))
    .mockResolvedValueOnce({transaction:{...rows[0]!,seq:3},ledger:{...activeState,revision:3}})
  const w=mountPanel()
  try{
    await flushPromises()
    await w.get('[data-test="tx-type"]').setValue('DEPOSIT')
    await w.get('[data-test="tx-date"]').setValue('2026-09-04')
    await w.get('[data-test="tx-amount"]').setValue('1000.00')
    await w.get('[data-test="tx-submit"]').trigger('submit')
    await flushPromises()
    expect(w.get('[data-test="ledger-error"]').text()).toContain('结果尚未确认')
    expect(w.find('[data-test="tx-retry"]').exists()).toBe(true)
    const firstTxId=vi.mocked(api.appendPortfolioTransaction).mock.calls[0]![0].txId
    await w.get('[data-test="tx-retry"]').trigger('click')
    await flushPromises()
    expect(api.appendPortfolioTransaction).toHaveBeenCalledTimes(2)
    expect(vi.mocked(api.appendPortfolioTransaction).mock.calls[1]![0].txId).toBe(firstTxId)
    expect(vi.mocked(api.appendPortfolioTransaction).mock.calls[1]![0]).toEqual(vi.mocked(api.appendPortfolioTransaction).mock.calls[0]![0])
    expect(w.find('[data-test="tx-retry"]').exists()).toBe(false)
    expect(w.get('[data-test="ledger-notice"]').text()).toContain('已记录第 3 笔流水')

    vi.mocked(api.appendPortfolioTransaction).mockRejectedValueOnce(new ApiError('PORTFOLIO_LEDGER_INVALID_BALANCE','现金余额不足',422))
    await w.get('[data-test="tx-amount"]').setValue('9999.00')
    await w.get('[data-test="tx-submit"]').trigger('submit')
    await flushPromises()
    expect(w.get('[data-test="ledger-error"]').text()).toContain('现金余额不足')
    expect(w.find('[data-test="tx-retry"]').exists()).toBe(false)
    expect((w.get('[data-test="tx-amount"]').element as HTMLInputElement).value).toBe('9999.00')
  }finally{w.unmount()}
})

it('ignores late responses after switching accounts',async()=>{
  let resolveLedger!:(value:api.PortfolioLedgerState)=>void
  vi.mocked(api.portfolioLedger).mockReturnValueOnce(new Promise(done=>{resolveLedger=done})).mockResolvedValueOnce(inactive)
  vi.mocked(api.portfolioTransactions).mockResolvedValue({items:[]})
  const w=mountPanel('owner')
  await flushPromises()
  await w.setProps({owner:'other'})
  await flushPromises()
  resolveLedger(activeState)
  await flushPromises()
  expect(w.text()).not.toContain('4352.00')
  expect(w.find('[data-test="ledger-open"]').exists()).toBe(true)
  w.unmount()
})
