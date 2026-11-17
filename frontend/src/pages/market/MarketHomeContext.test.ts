import {flushPromises,mount} from '@vue/test-utils'
import {createPinia} from 'pinia'
import {createMemoryHistory,createRouter,useRoute} from 'vue-router'
import ElementPlus from 'element-plus'
import {expect,it,vi} from 'vitest'
import {searchInstruments,type Instrument} from '../../api/market'
import {listReturn} from '../../router/listContext'
import MarketHomePage from './MarketHomePage.vue'

vi.mock('../../api/market',()=>({searchInstruments:vi.fn(),summaries:vi.fn(async()=>[])}))
vi.mock('../../api/predictions',()=>({publishedModels:vi.fn(async()=>({items:[]})),supportsFiveDayPrediction:vi.fn(()=>false)}))
vi.mock('../../stores/watchlist',()=>({useWatchlistStore:()=>({items:[],load:vi.fn(async()=>{})})}))

it('uses the applied search query for the return link and loads it again',async()=>{
 const id='SH600030'
 vi.mocked(searchInstruments).mockResolvedValue({items:[{instrumentId:id,ticker:id,displayName:'中信证券',
  summary:{state:'NO_DATA'}} as Instrument],page:1,size:20,total:1})
 const analysis={setup(){const r=useRoute();return {back:listReturn(r.query.from)}},template:'<router-link :to="back">返回搜索</router-link>'}
 const router=createRouter({history:createMemoryHistory(),routes:[
  {path:'/',component:MarketHomePage},{path:'/market/:id',component:analysis},{path:'/watchlist',component:{template:'<div/>'}},
  {path:'/diagnostics',component:{template:'<div/>'}},
 ]})
 await router.push('/');await router.isReady()
 const wrapper=mount({template:'<router-view/>'},{global:{plugins:[router,createPinia(),ElementPlus],stubs:{
  MarketOverview:true,WatchlistCards:true,RecentPredictions:true,RecentMessages:true,
 }}})
 try{
  await flushPromises()
  expect(wrapper.get('section[aria-labelledby="home-watchlist-heading"] a[href="#stock-query"]').text()).toBe('去搜索股票')
  expect(wrapper.get('div[aria-label="近期动态"]').find('recent-predictions-stub').exists()).toBe(true)
  expect(wrapper.get('div[aria-label="近期动态"]').find('recent-messages-stub').exists()).toBe(true)
  const input=wrapper.get('input#stock-query')
  await input.setValue('中信')
  await input.trigger('keyup.enter')
  await flushPromises()
  expect(router.currentRoute.value.query.q).toBe('中信')
  await wrapper.findAll('a').find(a=>a.text()==='查看分析')!.trigger('click')
  await flushPromises()
  await wrapper.findAll('a').find(a=>a.text()==='返回搜索')!.trigger('click')
  await flushPromises()
  expect((wrapper.get('input#stock-query').element as HTMLInputElement).value).toBe('中信')
  expect(searchInstruments).toHaveBeenLastCalledWith('中信')
 }finally{wrapper.unmount()}
})
