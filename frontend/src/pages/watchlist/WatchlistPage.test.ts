import {expect,it,vi} from 'vitest'
import {mount,flushPromises} from '@vue/test-utils'
import {reactive} from 'vue'
import {createPinia} from 'pinia'
import {createRouter,createMemoryHistory} from 'vue-router'
import ElementPlus,{ElPagination} from 'element-plus'
import WatchlistPage from './WatchlistPage.vue'
import {summaries,type Summary} from '../../api/market'
import {useWatchlistStore} from '../../stores/watchlist'
vi.mock('../../api/predictions',async importOriginal=>({...await importOriginal<typeof import('../../api/predictions')>(),publishedModels:vi.fn(async()=>({items:[],headRevision:0}))}))
vi.mock('../../api/market',()=>({summaries:vi.fn()}))
vi.mock('../../stores/watchlist',()=>({useWatchlistStore:vi.fn()}))
it('keeps the newer page quotes when an older quote request finishes later',async()=>{
 const a='SH600030',b='SZ000002'
 const store=reactive({items:[] as {instrumentId:string;createdAt:string}[],total:21,page:1,
  load:vi.fn(async(page=1)=>{store.page=page;store.items=[{instrumentId:page===1?a:b,createdAt:'2026-09-24T00:00:00Z'}]}),
  remove:vi.fn()})
 vi.mocked(useWatchlistStore).mockReturnValue(store as unknown as ReturnType<typeof useWatchlistStore>)
 let resolveOld!:(value:Summary[])=>void
 const old=new Promise<Summary[]>(resolve=>{resolveOld=resolve})
 const make=(instrumentId:string,close:string):Summary=>({instrumentId,state:'AVAILABLE',versionId:'v',provider:'baostock',priceBasis:'RAW',lastTradeDate:'2026-09-24',close,freshness:'UNKNOWN',lastUpdateError:null})
 vi.mocked(summaries).mockReturnValueOnce(old).mockResolvedValueOnce([make(b,'22.000000')])
 const router=createRouter({history:createMemoryHistory(),routes:[{path:'/',component:{template:'<div/>'}},{path:'/watchlist',component:WatchlistPage},{path:'/market/:id',component:{template:'<div/>'}}]})
 await router.push('/watchlist');await router.isReady()
 const wrapper=mount(WatchlistPage,{global:{plugins:[router,ElementPlus,createPinia()]}})
 try{
  await flushPromises()
  expect(wrapper.find('a[href*=comparisons]').attributes('href')).toContain('SH600030')
  wrapper.findComponent(ElPagination).vm.$emit('current-change',2)
  await flushPromises()
  resolveOld([make(a,'11.000000')]);await flushPromises()
  expect(wrapper.text()).toContain('22.00')
  expect(wrapper.text()).not.toContain('11.00')
 }finally{wrapper.unmount()}
})
