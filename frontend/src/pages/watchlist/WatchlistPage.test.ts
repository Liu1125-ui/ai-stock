import {beforeEach,expect,it,vi} from 'vitest'
import {mount,flushPromises,type VueWrapper} from '@vue/test-utils'
import {nextTick,reactive} from 'vue'
import {createPinia} from 'pinia'
import {useAuthStore} from '../../stores/auth'
import {createRouter,createMemoryHistory} from 'vue-router'
import ElementPlus,{ElPagination} from 'element-plus'
import WatchlistPage from './WatchlistPage.vue'
import {summaries,type Summary} from '../../api/market'
import {useWatchlistStore} from '../../stores/watchlist'
import {watchlistGroups,updateWatchlistGroup,deleteWatchlistGroup,updateWatchlistPins,watchlistNotes,addWatchlistNote,type WatchlistGroupState} from '../../api/watchlist'
vi.mock('../../api/predictions',async importOriginal=>({...await importOriginal<typeof import('../../api/predictions')>(),publishedModels:vi.fn(async()=>({items:[],headRevision:0}))}))
vi.mock('../../api/market',()=>({summaries:vi.fn()}))
vi.mock('../../stores/watchlist',()=>({useWatchlistStore:vi.fn()}))
vi.mock('../../api/watchlist',async importOriginal=>{
 const actual=await importOriginal<typeof import('../../api/watchlist')>()
 return {...actual,
  watchlistGroups:vi.fn(async()=>({groups:[],labels:[]})),
  updateWatchlistGroup:vi.fn(),
  deleteWatchlistGroup:vi.fn(),
  updateWatchlistPins:vi.fn(),
  watchlistNotes:vi.fn(async()=>[]),
  addWatchlistNote:vi.fn(),
 }
})
beforeEach(()=>{
 vi.clearAllMocks()
 localStorage.clear()
 vi.mocked(watchlistGroups).mockReset().mockResolvedValue({groups:[],labels:[]})
 vi.mocked(updateWatchlistGroup).mockReset()
 vi.mocked(deleteWatchlistGroup).mockReset()
 vi.mocked(updateWatchlistPins).mockReset()
 vi.mocked(watchlistNotes).mockReset().mockResolvedValue([])
 vi.mocked(addWatchlistNote).mockReset()
})
async function mountPage(options:{profile?:string;stocks?:string[];page?:number}={}){
 const stocks=options.stocks||[]
 const store=reactive({items:stocks.map(id=>({instrumentId:id,createdAt:'2026-09-24T00:00:00Z'})),total:stocks.length,page:options.page||1,loading:false,
  load:vi.fn(async(page=1)=>{store.page=page}),remove:vi.fn()})
 vi.mocked(useWatchlistStore).mockReturnValue(store as unknown as ReturnType<typeof useWatchlistStore>)
 vi.mocked(summaries).mockResolvedValue([])
 const pinia=createPinia()
 const auth=useAuthStore(pinia)
 if(options.profile)auth.profile={userId:options.profile,nickname:'测试'} as typeof auth.profile
 const router=createRouter({history:createMemoryHistory(),routes:[
  {path:'/',component:{template:'<div/>'}},{path:'/watchlist',component:WatchlistPage},
  {path:'/market/:id',component:{template:'<div/>'}},{path:'/comparisons',component:{template:'<div/>'}},
  {path:'/predictions',component:{template:'<div/>'}},
 ]})
 await router.push(options.page&&options.page>1?`/watchlist?page=${options.page}`:'/watchlist')
 await router.isReady()
 const wrapper=mount(WatchlistPage,{global:{plugins:[router,ElementPlus,pinia]}})
 await flushPromises()
 return {wrapper,store,auth,router}
}
const findButton=(w:VueWrapper,text:string)=>w.findAll('button').find(b=>b.text()===text)!
const checkbox=(w:VueWrapper,id:string)=>w.findAll('.organize input[type="checkbox"]').find(b=>(b.element as HTMLInputElement).value===id)!
const labels=(w:VueWrapper)=>w.findAll('.organize label').map(x=>x.text())
const groupState=(groups:string[],members:Record<string,string[]>,pinned:Record<string,boolean>={}):WatchlistGroupState=>({
 groups:groups.map(name=>({name,count:Object.values(members).filter(list=>list.includes(name)).length})),
 labels:Object.keys(members).map(id=>({id,groups:members[id],pinned:!!pinned[id]})),
})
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
  expect(wrapper.find('a[href*=comparisons]').attributes('href')).toBe('/comparisons?source=watchlist')
  wrapper.findComponent(ElPagination).vm.$emit('current-change',2)
  await flushPromises()
  resolveOld([make(a,'11.000000')]);await flushPromises()
  expect(wrapper.text()).toContain('22.00')
  expect(wrapper.text()).not.toContain('11.00')
 }finally{wrapper.unmount()}
})

it('returns to the same watchlist page and restores scroll after the list loads',async()=>{
 const id='SH600030'
 const store=reactive({items:[{instrumentId:id,createdAt:'2026-09-24T00:00:00Z'}],total:60,page:1,
  load:vi.fn(async(page=1)=>{store.page=page}),remove:vi.fn()})
 vi.mocked(useWatchlistStore).mockReturnValue(store as unknown as ReturnType<typeof useWatchlistStore>)
 vi.mocked(summaries).mockResolvedValue([])
 const pinia=createPinia()
 const auth=useAuthStore(pinia)
 auth.profile={userId:'return-test',nickname:'测试'} as typeof auth.profile
 const router=createRouter({history:createMemoryHistory(),routes:[
  {path:'/watchlist',component:WatchlistPage},{path:'/market/:id',component:{template:'<div>分析</div>'}},
  {path:'/',component:{template:'<div/>'}},{path:'/alerts',component:{template:'<div/>'}}
 ]})
 await router.push('/watchlist?page=3')
 await router.isReady()
 const scroll=vi.spyOn(window,'scrollTo').mockImplementation(()=>{})
 vi.stubGlobal('scrollY',240)
 const wrapper=mount({template:'<router-view/>'},{global:{plugins:[router,pinia,ElementPlus]}})
 try{
  await flushPromises()
  const analysis=wrapper.findAll('a').find(link=>link.text()==='查看分析')!
  await analysis.trigger('click')
  await flushPromises()
  expect(router.currentRoute.value.query.from).toBe('/watchlist?page=3')
  await router.push(String(router.currentRoute.value.query.from))
  await flushPromises()
  expect(store.load).toHaveBeenLastCalledWith(3)
  expect(scroll).toHaveBeenLastCalledWith(0,240)
 }finally{wrapper.unmount();scroll.mockRestore();vi.unstubAllGlobals()}
})

it('shows multi-group labels and filters stocks by each group they belong to',async()=>{
 vi.mocked(watchlistGroups).mockResolvedValue(groupState(['核心','观察'],{
  SH600030:['核心','观察'],SZ000002:['核心'],SH600519:['观察'],
 },{SH600030:true}))
 const {wrapper}=await mountPage({profile:'owner-a',stocks:['SH600030','SZ000002','SH600519']})
 try{
  expect(labels(wrapper).join('|')).toContain('★ SH600030 核心 / 观察')
  expect(labels(wrapper)).toHaveLength(3)
  await wrapper.get('select[aria-label="筛选分组"]').setValue('核心')
  expect(labels(wrapper)).toHaveLength(2)
  expect(labels(wrapper).join('|')).toContain('SH600030')
  expect(labels(wrapper).join('|')).toContain('SZ000002')
  expect(labels(wrapper).join('|')).not.toContain('SH600519')
  await wrapper.get('select[aria-label="筛选分组"]').setValue('观察')
  expect(labels(wrapper)).toHaveLength(2)
  expect(labels(wrapper).join('|')).toContain('SH600030')
  expect(labels(wrapper).join('|')).toContain('SH600519')
  expect(labels(wrapper).join('|')).not.toContain('SZ000002')
  await wrapper.get('select[aria-label="筛选分组"]').setValue('')
  expect(labels(wrapper)).toHaveLength(3)
 }finally{wrapper.unmount()}
})

it('supports batch group changes, pins, compare link limits and comparison jump',async()=>{
 const initial=groupState(['核心','观察'],{
  SH600030:['核心','观察'],SZ000002:['核心'],SH600519:['观察'],SZ000001:[],
 },{SH600030:true})
 const added=groupState(['核心','观察','波段'],{
  SH600030:['核心','观察','波段'],SZ000002:['核心','波段'],SH600519:['观察'],SZ000001:[],
 },{SH600030:true})
 vi.mocked(watchlistGroups).mockResolvedValue(initial)
 vi.mocked(updateWatchlistGroup).mockResolvedValue(added)
 const {wrapper,router}=await mountPage({profile:'owner-a',stocks:['SH600030','SZ000002','SH600519','SZ000001']})
 try{
  for(const id of ['SH600030','SZ000002','SH600519','SZ000001'])await checkbox(wrapper,id).setValue(true)
  await flushPromises()
  expect(wrapper.text()).toContain('对比功能最多选择 3 只')
  expect(wrapper.find('a.compare-link').exists()).toBe(false)
  for(const id of ['SH600519','SZ000001'])await checkbox(wrapper,id).setValue(false)
  await flushPromises()
  const link=wrapper.get('a.compare-link')
  expect(decodeURIComponent(link.attributes('href')!)).toBe('/comparisons?source=watchlist&ids=SH600030,SZ000002')
  await wrapper.get('input[aria-label="分组名称"]').setValue('波段')
  await findButton(wrapper,'加入分组').trigger('click')
  await flushPromises()
  expect(updateWatchlistGroup).toHaveBeenCalledWith({ids:['SH600030','SZ000002'],group:'波段',add:true})
  expect(wrapper.text()).toContain('已将 2 只加入分组「波段」')
  expect(wrapper.findAll('select[aria-label="筛选分组"] option').map(o=>o.text()).join('|')).toContain('波段')
  await findButton(wrapper,'移出分组').trigger('click')
  await flushPromises()
  expect(updateWatchlistGroup).toHaveBeenLastCalledWith({ids:['SH600030','SZ000002'],group:'波段',add:false})
  vi.mocked(watchlistGroups).mockResolvedValue({...added,labels:added.labels.map(l=>l.id==='SH600030'?{...l,pinned:true}:l)})
  await findButton(wrapper,'置顶').trigger('click')
  await flushPromises()
  expect(updateWatchlistPins).toHaveBeenCalledWith([{id:'SH600030',pin:true},{id:'SZ000002',pin:true}])
  await findButton(wrapper,'取消置顶').trigger('click')
  await flushPromises()
  expect(updateWatchlistPins).toHaveBeenLastCalledWith([{id:'SH600030',pin:false},{id:'SZ000002',pin:false}])
  await link.trigger('click')
  await flushPromises()
  expect(router.currentRoute.value.path).toBe('/comparisons')
  expect(router.currentRoute.value.query).toEqual({source:'watchlist',ids:'SH600030,SZ000002'})
 }finally{wrapper.unmount()}
})

it('confirms deleting a group while keeping watchlist, alerts and history',async()=>{
 const initial=groupState(['核心','观察'],{SH600030:['核心','观察'],SZ000002:['核心']})
 const remaining=groupState(['观察'],{SH600030:['观察'],SZ000002:[]})
 vi.mocked(watchlistGroups).mockResolvedValue(initial)
 vi.mocked(deleteWatchlistGroup).mockResolvedValue(remaining)
 const {wrapper}=await mountPage({profile:'owner-a',stocks:['SH600030','SZ000002']})
 try{
  await wrapper.get('input[aria-label="要删除的分组名"]').setValue('核心')
  await findButton(wrapper,'删除分组').trigger('click')
  expect(deleteWatchlistGroup).not.toHaveBeenCalled()
  expect(wrapper.text()).toContain('不会删除自选股、预警规则与提醒、笔记或历史，也不会取消置顶')
  await findButton(wrapper,'取消').trigger('click')
  expect(wrapper.find('[role="alertdialog"]').exists()).toBe(false)
  expect(deleteWatchlistGroup).not.toHaveBeenCalled()
  await findButton(wrapper,'删除分组').trigger('click')
  await findButton(wrapper,'确认删除').trigger('click')
  await flushPromises()
  expect(deleteWatchlistGroup).toHaveBeenCalledWith('核心')
  expect(wrapper.text()).toContain('已删除分组「核心」，保留自选股、预警与历史')
  expect(wrapper.findAll('select[aria-label="筛选分组"] option').map(o=>o.text()).join('|')).not.toContain('核心')
 }finally{wrapper.unmount()}
})

it('resets organization state when the account changes and ignores stale responses',async()=>{
 const a=groupState(['核心'],{SH600030:['核心']},{SH600030:true})
 const b=groupState(['新组'],{SH600030:['新组']})
 let resolveB!:(state:WatchlistGroupState)=>void
 vi.mocked(watchlistGroups).mockReset()
  .mockResolvedValueOnce(a)
  .mockImplementationOnce(()=>new Promise(resolve=>{resolveB=resolve}))
  .mockResolvedValue(b)
 const {wrapper,auth}=await mountPage({profile:'owner-a',stocks:['SH600030']})
 try{
  expect(labels(wrapper).join('|')).toContain('★ SH600030 核心')
  await checkbox(wrapper,'SH600030').setValue(true)
  expect(wrapper.find('a.compare-link').exists()).toBe(false)
  auth.profile={userId:'owner-b',nickname:'测试'} as typeof auth.profile
  await nextTick();await flushPromises()
  expect(wrapper.findAll('select[aria-label="筛选分组"] option').map(o=>o.text()).join('|')).not.toContain('核心')
  expect(labels(wrapper).join('|')).not.toContain('★')
  expect((checkbox(wrapper,'SH600030').element as HTMLInputElement).checked).toBe(false)
  resolveB(b);await flushPromises()
  expect(wrapper.findAll('select[aria-label="筛选分组"] option').map(o=>o.text()).join('|')).toContain('新组')
  expect(labels(wrapper).join('|')).toContain('SH600030 新组')
 }finally{wrapper.unmount()}
})

it('imports legacy local groups and pins into account groups',async()=>{
 localStorage.setItem('stock:tags:owner-a',JSON.stringify({SH600030:{group:'旧组',pin:true}}))
 const migrated=groupState(['旧组'],{SH600030:['旧组']},{SH600030:true})
 vi.mocked(watchlistGroups).mockReset()
  .mockResolvedValueOnce({groups:[],labels:[]})
  .mockResolvedValue(migrated)
 vi.mocked(updateWatchlistGroup).mockResolvedValue(groupState(['旧组'],{SH600030:['旧组']}))
 vi.mocked(updateWatchlistPins).mockResolvedValue(undefined)
 const {wrapper}=await mountPage({profile:'owner-a',stocks:['SH600030']})
 try{
  const importButton=wrapper.findAll('button').find(b=>b.text().startsWith('导入本机旧分组与置顶'))!
  expect(importButton.text()).toContain('（1 只）')
  await importButton.trigger('click')
  await flushPromises()
  expect(updateWatchlistGroup).toHaveBeenCalledWith({ids:['SH600030'],group:'旧组',add:true})
  expect(updateWatchlistPins).toHaveBeenCalledWith([{id:'SH600030',pin:true}])
  expect(wrapper.text()).toContain('已把本机旧分组与置顶导入当前账号')
 }finally{wrapper.unmount();localStorage.clear()}
})
