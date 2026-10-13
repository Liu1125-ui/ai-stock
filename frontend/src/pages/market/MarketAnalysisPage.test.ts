import {expect,it,vi} from 'vitest'
import {mount,flushPromises} from '@vue/test-utils'
import {createRouter,createMemoryHistory} from 'vue-router'
import ElementPlus from 'element-plus'
import MarketAnalysisPage from './MarketAnalysisPage.vue'
import * as api from '../../api/market'
vi.mock('../../api/market',()=>({instrument:vi.fn(),daily:vi.fn()}))
vi.mock('../../stores/watchlist',()=>({useWatchlistStore:()=>({items:[],load:vi.fn().mockResolvedValue(undefined),add:vi.fn(),remove:vi.fn()})}))
it('does not show the prior stock name when a new route fails',async()=>{
 const summary={instrumentId:'SH600030',state:'NO_DATA' as const,versionId:null,provider:null,priceBasis:'RAW' as const,lastTradeDate:null,close:null,freshness:'UNKNOWN' as const,lastUpdateError:null}
 vi.mocked(api.instrument).mockImplementation(async id=>{
  if(id==='SH600030')return {instrumentId:id,ticker:id,displayName:'旧股票名称',displayNameVerified:true,listingStatus:'ACTIVE',forecastCapability:'UNAVAILABLE',forecastReason:'未接通',summary}
  throw new Error('行情暂不可用')
 })
 vi.mocked(api.daily).mockResolvedValue({instrumentId:'SH600030',state:'EMPTY',versionId:null,provider:null,priceBasis:'RAW',lastTradeDate:null,fetchedAt:null,checkedThrough:null,requestedRange:{from:'2026-07-01',to:'2026-09-30'},actualRange:null,quality:'UNKNOWN',freshness:'UNKNOWN',lastUpdateError:null,formulaVersion:'tech-v1',missingTradingDates:[],explanation:'无日线',bars:[]})
 const router=createRouter({history:createMemoryHistory(),routes:[{path:'/',component:{template:'<div/>'}},{path:'/market/:id',component:MarketAnalysisPage}]})
 await router.push('/market/SH600030');await router.isReady()
 const wrapper=mount(MarketAnalysisPage,{global:{plugins:[router,ElementPlus],stubs:{MarketChart:true,StockAiAnalysisPanel:true}}})
 try{
  await flushPromises();expect(wrapper.find('h1').text()).toBe('旧股票名称');expect(wrapper.find('a[href*=comparisons]').attributes('href')).toContain('SH600030')
  await router.push('/market/SZ000002');await flushPromises()
  expect(wrapper.find('h1').text()).toBe('SZ000002')
  expect(wrapper.text()).not.toContain('旧股票名称')
 }finally{wrapper.unmount()}
})
