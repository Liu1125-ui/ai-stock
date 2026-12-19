import {beforeEach,describe,expect,it,vi} from 'vitest'
import {flushPromises,mount} from '@vue/test-utils'
import {reactive} from 'vue'
import PostCloseReviewPage from './PostCloseReviewPage.vue'

const auth=reactive({profile:{userId:'u1',nickname:'测试账号'}})
const watchlist=reactive({items:[{instrumentId:'SH600030'}],load:vi.fn().mockResolvedValue(undefined)})
const marketOverview=vi.fn()
const marketSentiment=vi.fn()
const marketRanking=vi.fn()
const summaries=vi.fn()
const listPositions=vi.fn()
const predictionHistory=vi.fn()
const verificationHistory=vi.fn()
const getSimulationOrders=vi.fn()
const listAlerts=vi.fn()

vi.mock('../../stores/auth',()=>({useAuthStore:()=>auth}))
vi.mock('../../stores/watchlist',()=>({useWatchlistStore:()=>watchlist}))
vi.mock('../../api/market',()=>({
  marketOverview:()=>marketOverview(),
  marketSentiment:()=>marketSentiment(),
  marketRanking:(...a:any[])=>marketRanking(...a),
  summaries:(...a:any[])=>summaries(...a),
}))
vi.mock('../../api/positions',()=>({listPositions:()=>listPositions()}))
vi.mock('../../api/predictions',()=>({predictionHistory:(...a:any[])=>predictionHistory(...a)}))
vi.mock('../../api/verifications',()=>({verificationHistory:(...a:any[])=>verificationHistory(...a)}))
vi.mock('../../api/simulation',()=>({getSimulationOrders:()=>getSimulationOrders()}))
vi.mock('../../api/alerts',()=>({listAlerts:(...a:any[])=>listAlerts(...a)}))

beforeEach(()=>{
  vi.clearAllMocks()
  localStorage.clear()
  marketOverview.mockResolvedValue({freshness:'FRESH',expectedTradeDate:'2026-12-18',snapshot:{version:1,provider:'baostock',fetchedAt:'',indices:[{indexId:'SSE_COMPOSITE',sourceCode:'sh.000001',date:'2026-12-18',close:'3619.74',previousDate:'2026-12-17',previousClose:'3616.04',changePercent:'0.1023'}]}})
  marketSentiment.mockResolvedValue({state:'DONE',tradeDate:'2026-12-18',directoryTotal:5223,participated:5218,up:1585,down:3423,flat:210,excluded:5,excludedReasons:null,finished:null})
  marketRanking.mockResolvedValue({state:'DONE',items:[{rank:1,instrumentId:'SH600519',name:'贵州茅台',date:'2026-12-18',close:'1516.44',changePercent:'0.29',amountYuan:'5123000000',return5:null,return20:null}]})
  listPositions.mockResolvedValue({bookRevision:'1',items:[{instrumentId:'SH600030',quantity:'100',averageCost:'25.00'}]})
  summaries.mockResolvedValue([{instrumentId:'SH600030',state:'AVAILABLE',close:'26.00',dailyChangePercent:'4.00',lastTradeDate:'2026-12-18',displayName:'中信证券',displayNameVerified:true}])
  predictionHistory.mockRejectedValue(new Error('offline'))
  getSimulationOrders.mockResolvedValue([{orderId:'o1',status:'PENDING'}])
  listAlerts.mockResolvedValue({items:[{id:'a1',enabled:true},{id:'a2',enabled:false}]})
})

describe('PostCloseReviewPage',()=>{
  it('isolates section failures, marks big movers >=3%, and persists local review note',async()=>{
    const w=mount(PostCloseReviewPage,{global:{stubs:{RouterLink:{props:['to'],template:'<a :href="typeof to===\'string\'?to:to.path"><slot/></a>'}}}})
    try{
      await flushPromises()
      expect(w.text()).toContain('3619.74')
      expect(w.text()).toContain('51.23 亿')
      expect(w.text()).toContain('异动 ≥3%')
      expect(w.text()).toContain('预测核验摘要暂不可用')
      expect(w.text()).toContain('1 笔')
      expect(w.text()).toContain('1 条')
      expect(w.text()).toContain('绝不自动调用付费大模型')

      await w.get('#review-note').setValue('明天关注 25.00 支撑位')
      await w.get('.note-foot button').trigger('click')
      expect(w.text()).toContain('已保存至当前浏览器')
    }finally{w.unmount()}
  })
})
