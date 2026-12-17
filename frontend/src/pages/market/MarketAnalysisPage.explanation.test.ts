import {flushPromises,mount} from '@vue/test-utils'
import {createPinia,setActivePinia} from 'pinia'
import {createMemoryHistory,createRouter} from 'vue-router'
import ElementPlus from 'element-plus'
import {afterEach,beforeEach,expect,it,vi} from 'vitest'
import MarketAnalysisPage from './MarketAnalysisPage.vue'
import * as market from '../../api/market'
import * as learning from '../../api/learning'
import {useAuthStore} from '../../stores/auth'
import type {DailyResponse,Instrument} from '../../api/market'
import type {PreferenceView} from '../../api/learning'

vi.mock('../../api/watchlist',()=>({prepareViewedDaily:vi.fn()}))
vi.mock('../../api/market',()=>({instrument:vi.fn(),daily:vi.fn()}))
vi.mock('../../api/learning',()=>({
  getPreferences:vi.fn(),savePreferences:vi.fn(),skipPreferenceOnboarding:vi.fn(),resetPreferences:vi.fn(),
}))
vi.mock('../../stores/watchlist',()=>({useWatchlistStore:()=>({items:[],load:vi.fn().mockResolvedValue(undefined),add:vi.fn(),remove:vi.fn()})}))

const instrumentId='SH600030'
const date='2026-09-30'
const versionId='11111111-1111-1111-1111-111111111111'
const prefs=(overrides:Partial<PreferenceView>={}):PreferenceView=>({
  homeMode:'BEGINNER',explanationStyle:'PLAIN',onboardingState:'SAVED',customized:false,revision:0,...overrides,
})
const instrument:Instrument={
  instrumentId,ticker:instrumentId,displayName:'中信证券',displayNameVerified:true,listingStatus:'ACTIVE',
  forecastCapability:'NOT_EVALUATED',forecastReason:'',
  summary:{instrumentId,state:'AVAILABLE',versionId,provider:'Baostock',priceBasis:'RAW',lastTradeDate:date,close:'20.00',freshness:'STALE',lastUpdateError:null},
}
const daily:(overrides?:Partial<DailyResponse>)=>DailyResponse=(overrides={})=>({
  instrumentId,versionId,state:'AVAILABLE',provider:'Baostock',priceBasis:'RAW',lastTradeDate:date,fetchedAt:null,
  checkedThrough:null,requestedRange:{from:'2026-07-01',to:date},actualRange:{from:date,to:date},quality:'COMPLETE',
  freshness:'STALE',lastUpdateError:null,formulaVersion:'tech-v1',missingTradingDates:[],explanation:'已保留最新发布数据',
  bars:[{
    date,open:'20',high:'20.5',low:'19',close:'20',volumeShares:null,amountYuan:null,tradeStatus:1,
    ma5:'20.1234',ma10:null,ma20:null,dif:null,dea:null,macd:'-0.5000',rsi14:'56.78',
  }],
  ...overrides,
})

async function setup(profile:null|{userId:string}={userId:'user-a'}){
  const pinia=createPinia()
  setActivePinia(pinia)
  const auth=useAuthStore()
  if(profile)auth.profile={userId:profile.userId} as never
  const router=createRouter({history:createMemoryHistory(),routes:[
    {path:'/',component:{template:'<div/>'}},
    {path:'/learn',component:{template:'<div/>'}},
    {path:'/market/:id',component:MarketAnalysisPage},
  ]})
  await router.push('/market/'+instrumentId)
  await router.isReady()
  const wrapper=mount(MarketAnalysisPage,{global:{plugins:[router,ElementPlus,pinia],stubs:{MarketChart:true,StockAiAnalysisPanel:true,StockValuationPanel:true,StockContext:true}}})
  await flushPromises()
  return {wrapper,router}
}

beforeEach(()=>{
  vi.mocked(market.instrument).mockResolvedValue(instrument)
  vi.mocked(market.daily).mockResolvedValue(daily())
  vi.mocked(learning.getPreferences).mockResolvedValue(prefs())
})

afterEach(()=>vi.unstubAllGlobals())

it('shows latest values and switches plain/professional explanations locally without any network request',async()=>{
  const fetchSpy=vi.fn()
  vi.stubGlobal('fetch',fetchSpy)
  const {wrapper,router}=await setup(null)
  try{
    expect(wrapper.get('[data-test="indicator-date"]').text()).toContain(date)
    expect(wrapper.get('[data-test="indicator-value-ma"]').text()).toBe('20.1234')
    expect(wrapper.get('[data-test="indicator-value-macd"]').text()).toBe('-0.5000')
    expect(wrapper.get('[data-test="indicator-value-rsi"]').text()).toBe('56.78')
    expect(wrapper.get('[data-test="indicator-style-plain"]').attributes('aria-pressed')).toBe('true')
    expect(wrapper.get('[data-test="indicator-style-pro"]').attributes('aria-pressed')).toBe('false')
    expect(wrapper.get('[data-test="indicator-guide-ma"]').text()).toContain('平均分')
    expect(wrapper.get('[data-test="indicator-guide-ma"]').text()).not.toContain('简单移动平均')
    expect(wrapper.text()).toContain('基础释义来自本地固定说明，不调用模型、不计费')
    const fetchesBefore=fetchSpy.mock.calls.length

    const dateBefore=wrapper.get('[data-test="indicator-date"]').text()
    const valuesBefore=wrapper.get('[data-test="indicator-values"]').text()
    await wrapper.get('[data-test="indicator-style-pro"]').trigger('click')
    expect(wrapper.get('[data-test="indicator-style-pro"]').attributes('aria-pressed')).toBe('true')
    expect(wrapper.get('[data-test="indicator-style-plain"]').attributes('aria-pressed')).toBe('false')
    expect(wrapper.get('[data-test="indicator-guide-ma"]').text()).toContain('简单移动平均')
    expect(wrapper.get('[data-test="indicator-guide-ma"]').text()).not.toContain('平均分')
    expect(wrapper.get('[data-test="indicator-date"]').text()).toBe(dateBefore)
    expect(wrapper.get('[data-test="indicator-values"]').text()).toBe(valuesBefore)

    await wrapper.get('[data-test="indicator-style-plain"]').trigger('click')
    expect(wrapper.get('[data-test="indicator-guide-macd"]').text()).toContain('赛跑')
    expect(fetchSpy.mock.calls.length).toBe(fetchesBefore)
    expect(learning.getPreferences).not.toHaveBeenCalled()

    const link=wrapper.get('[data-test="indicator-guide-ma"] a')
    const href=decodeURIComponent(link.attributes('href') || '')
    expect(href).toContain('/learn?article=indicator-ma')
    expect(href).toContain('from=/market/SH600030#indicator-guide')
    expect(router.currentRoute.value.path).toBe('/market/SH600030')
  }finally{wrapper.unmount()}
})

it('starts with the account explanation style without overriding it locally',async()=>{
  vi.mocked(learning.getPreferences).mockResolvedValue(prefs({explanationStyle:'PRO',customized:true,revision:2}))
  const fetchSpy=vi.fn()
  vi.stubGlobal('fetch',fetchSpy)
  const {wrapper}=await setup()
  try{
    expect(learning.getPreferences).toHaveBeenCalledTimes(1)
    expect(wrapper.get('[data-test="indicator-style-pro"]').attributes('aria-pressed')).toBe('true')
    expect(wrapper.get('[data-test="indicator-guide-ma"]').text()).toContain('简单移动平均')
    const fetchesBefore=fetchSpy.mock.calls.length
    const values=wrapper.get('[data-test="indicator-values"]').text()
    await wrapper.get('[data-test="indicator-style-plain"]').trigger('click')
    expect(wrapper.get('[data-test="indicator-style-plain"]').attributes('aria-pressed')).toBe('true')
    expect(wrapper.get('[data-test="indicator-values"]').text()).toBe(values)
    expect(learning.getPreferences).toHaveBeenCalledTimes(1)
    expect(learning.savePreferences).not.toHaveBeenCalled()
    expect(fetchSpy.mock.calls.length).toBe(fetchesBefore)
  }finally{wrapper.unmount()}
})

it('shows an unavailable reason and empty values instead of fabricating indicators when there are no bars',async()=>{
  vi.mocked(market.daily).mockResolvedValue(daily({state:'NO_DATA',versionId:null,lastTradeDate:null,actualRange:null,quality:'UNKNOWN',freshness:'UNKNOWN',bars:[],explanation:'无日线'}))
  vi.mocked(market.instrument).mockResolvedValue({...instrument,summary:{...instrument.summary,state:'NO_DATA',versionId:null,lastTradeDate:null,close:null}})
  const {wrapper}=await setup(null)
  try{
    expect(wrapper.get('[data-test="indicator-date"]').text()).toContain('暂无已发布日线')
    expect(wrapper.get('[data-test="indicator-value-ma"]').text()).toBe('—')
    expect(wrapper.get('[data-test="indicator-value-macd"]').text()).toBe('—')
    expect(wrapper.get('[data-test="indicator-value-rsi"]').text()).toBe('—')
    expect(wrapper.get('[data-test="indicator-guide-ma"]').text()).toContain('平均分')
    expect(wrapper.text()).toContain('不调用模型、不计费')
  }finally{wrapper.unmount()}
})
