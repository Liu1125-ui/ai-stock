import {beforeEach,describe,expect,it,vi} from 'vitest'
import {flushPromises,mount} from '@vue/test-utils'
import {reactive} from 'vue'
import QuickAlertDrawer from './QuickAlertDrawer.vue'
import QuickOrderDrawer from './QuickOrderDrawer.vue'
import {openQuickAlert,openQuickOrder} from './quickActions'

const auth=reactive({profile:{userId:'u1',nickname:'测试用户'} as any})
const createAlert=vi.fn()
const getSimulationAccount=vi.fn()
const getSimulationTrades=vi.fn()
const getSimulationOrders=vi.fn()
const submitSimulationOrder=vi.fn()

vi.mock('../stores/auth',()=>({useAuthStore:()=>auth}))
vi.mock('vue-router',()=>({useRouter:()=>({push:vi.fn()})}))
vi.mock('../api/alerts',()=>({createAlert:(...a:any[])=>createAlert(...a)}))
vi.mock('../api/simulation',()=>({
  getSimulationAccount:(...a:any[])=>getSimulationAccount(...a),
  getSimulationTrades:(...a:any[])=>getSimulationTrades(...a),
  getSimulationOrders:(...a:any[])=>getSimulationOrders(...a),
  submitSimulationOrder:(...a:any[])=>submitSimulationOrder(...a),
}))

beforeEach(()=>{
  vi.clearAllMocks()
  auth.profile={userId:'u1',nickname:'测试用户'}
  createAlert.mockResolvedValue({id:'a1',instrumentId:'SH600030',condition:'PRICE_BELOW',threshold:'23.75',effectiveAfterTradeDate:'2026-12-18',evaluationAvailability:'ENABLED'})
  getSimulationAccount.mockResolvedValue({initialCashFen:10000000,revision:1,tradeCount:0,initialCashEditable:true,maxInitialCashFen:100000000,frozenCashFen:0,openOrderCount:0})
  getSimulationTrades.mockResolvedValue([])
  getSimulationOrders.mockResolvedValue([])
  submitSimulationOrder.mockResolvedValue({orderId:'o1',instrumentId:'SH600030',side:1,qty:100,limitPriceFen:2500,reserveCashFen:250625,status:'PENDING'})
})

describe('QuickAlertDrawer & QuickOrderDrawer',()=>{
  it('opens QuickAlertDrawer with BigInt presets and submits alert rule',async()=>{
    const w=mount(QuickAlertDrawer,{global:{stubs:{Teleport:true}}})
    try{
      openQuickAlert({instrumentId:'SH600030',name:'中信证券',close:'25.00',ma20:'24.80'})
      await flushPromises()
      expect(w.text()).toContain('收盘 -5%（23.75）')
      expect(w.text()).toContain('跌破 MA20（24.80）')
      await w.get('form').trigger('submit')
      await flushPromises()
      expect(createAlert).toHaveBeenCalledTimes(1)
      expect(createAlert.mock.calls[0][0]).toMatchObject({instrumentId:'SH600030',condition:'PRICE_BELOW',threshold:'23.75'})
      expect(w.text()).toContain('已创建预警规则')
    }finally{w.unmount()}
  })

  it('opens QuickOrderDrawer, calculates quick ratio & fee preview, and submits order',async()=>{
    const w=mount(QuickOrderDrawer,{global:{stubs:{Teleport:true}}})
    try{
      openQuickOrder({instrumentId:'SH600030',name:'中信证券',close:'25.150000'})
      await flushPromises()
      expect(w.text()).toContain('绝不连接券商')
      expect(w.text()).toContain('100,000.00 元')
      expect((w.get('input[inputmode="decimal"]').element as HTMLInputElement).value).toBe('25.15')
      await w.get('input[inputmode="numeric"]').setValue('100')
      await flushPromises()
      expect(w.text()).toContain('预计费用上限')
      await w.get('form').trigger('submit')
      await flushPromises()
      expect(submitSimulationOrder).toHaveBeenCalledTimes(1)
      expect(submitSimulationOrder.mock.calls[0][0]).toMatchObject({instrumentId:'SH600030',side:1,qty:100,limitPriceFen:2515})
      expect(w.text()).toContain('已提交模拟委托')
    }finally{w.unmount()}
  })

  it('uses STAR board minimum lot and ratio step when buying SH688 stocks',async()=>{
    const w=mount(QuickOrderDrawer,{global:{stubs:{Teleport:true}}})
    try{
      openQuickOrder({instrumentId:'SH688651',name:'盛邦安全',close:'33.18',side:1})
      await flushPromises()
      expect(w.text()).toContain('200 股起步，按 1 股递增')
      expect((w.get('input[inputmode="numeric"]').element as HTMLInputElement).placeholder).toBe('例如 200')
      const buttons=w.findAll('.ratio-row button')
      expect((buttons[0].element as HTMLButtonElement).disabled).toBe(false)
      await buttons[0].trigger('click')
      await flushPromises()
      expect(Number((w.get('input[inputmode="numeric"]').element as HTMLInputElement).value)).toBeGreaterThanOrEqual(200)
    }finally{w.unmount()}
  })
})
