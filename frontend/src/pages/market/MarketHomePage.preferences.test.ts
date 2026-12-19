import {flushPromises,mount} from '@vue/test-utils'
import {createPinia,setActivePinia} from 'pinia'
import {createMemoryHistory,createRouter} from 'vue-router'
import ElementPlus from 'element-plus'
import {beforeEach,expect,it,vi} from 'vitest'
import MarketHomePage from './MarketHomePage.vue'
import {useAuthStore} from '../../stores/auth'
import type {PreferenceView} from '../../api/learning'

const mocks=vi.hoisted(()=>({
  getPreferences:vi.fn(),
  savePreferences:vi.fn(),
  skipPreferenceOnboarding:vi.fn(),
  resetPreferences:vi.fn(),
}))
vi.mock('../../api/learning',async importOriginal=>{
  const actual=await importOriginal<typeof import('../../api/learning')>()
  return {...actual,getPreferences:mocks.getPreferences,savePreferences:mocks.savePreferences,skipPreferenceOnboarding:mocks.skipPreferenceOnboarding,resetPreferences:mocks.resetPreferences}
})
vi.mock('../../api/market',()=>({searchInstruments:vi.fn(async()=>({items:[],page:1,size:20,total:0})),summaries:vi.fn(async()=>[])}))
vi.mock('../../api/watchlist',()=>({prepareViewedDaily:vi.fn()}))
vi.mock('../../api/predictions',()=>({publishedModels:vi.fn(async()=>({items:[]})),supportsFiveDayPrediction:vi.fn(()=>false)}))
vi.mock('../../stores/watchlist',()=>({useWatchlistStore:()=>({items:[],loading:false,load:vi.fn().mockResolvedValue(undefined),add:vi.fn(),remove:vi.fn()})}))

const prefs=(overrides:Partial<PreferenceView>={}):PreferenceView=>({
  homeMode:'BEGINNER',explanationStyle:'PLAIN',onboardingState:'SAVED',customized:false,revision:1,...overrides,
})

async function setup(preference:PreferenceView=prefs(),withProfile=true){
  mocks.getPreferences.mockResolvedValue(preference)
  const pinia=createPinia()
  setActivePinia(pinia)
  if(withProfile)useAuthStore().profile={userId:'user-a'} as never
  const router=createRouter({history:createMemoryHistory(),routes:[
    {path:'/',component:MarketHomePage},
    {path:'/learn',component:{template:'<div/>'}},
    {path:'/profile',component:{template:'<div/>'}},
    {path:'/watchlist',component:{template:'<div/>'}},
    {path:'/market/:id',component:{template:'<div/>'}},
  ]})
  await router.push('/')
  await router.isReady()
  const wrapper=mount(MarketHomePage,{global:{plugins:[router,ElementPlus,pinia],stubs:{
    MarketOverview:{template:'<section data-test="overview-stub"/>'},
    MarketBreadthPanel:{template:'<section data-test="breadth-stub"/>'},
    WatchlistCards:{template:'<div data-test="watchlist-stub"/>'},
    RecentPredictions:{template:'<section data-test="predictions-stub"/>'},
    RecentMessages:{template:'<section data-test="messages-stub"/>'},
    MarketScanner:true,StockScreen:true,
  }}})
  await flushPromises()
  return {wrapper,router}
}

function order(wrapper:{get(selector:string):{element:Element}},selector:string){
  return Number((wrapper.get(selector).element as HTMLElement).style.order)
}

beforeEach(()=>{
  vi.clearAllMocks()
})

it.each([
  {mode:'BEGINNER' as const,label:'新手优先学习',main:['learning','overview','breadth','search'],activity:['watchlist','predictions','messages']},
  {mode:'PRO' as const,label:'专业优先筛选',main:['search','overview','breadth'],activity:['watchlist','predictions','messages']},
  {mode:'HOLDINGS' as const,label:'持仓优先资产',main:['overview','breadth','search'],activity:['watchlist','predictions','messages']},
  {mode:'RESEARCH' as const,label:'研究优先核验',main:['overview','breadth','search'],activity:['predictions','watchlist','messages']},
])('reorders the home sections for $mode while keeping search available',async({mode,label,main,activity})=>{
  const {wrapper}=await setup(prefs({homeMode:mode,onboardingState:'SAVED',customized:mode!=='BEGINNER'}))
  try{
    expect(wrapper.get('[data-test="home-mode-hint"]').text()).toContain(label)
    expect(wrapper.get('[data-test="home-mode-hint"] a').attributes('href')).toBe('/profile')
    expect(wrapper.get('.market-layout').attributes('data-home-mode')).toBe(mode)
    expect(wrapper.find('#stock-query').exists()).toBe(true)
    expect(wrapper.find('[data-test="home-learning-entry"]').exists()).toBe(mode==='BEGINNER')
    const selectors:Record<string,string>={
      learning:'[data-test="home-learning-entry"]',overview:'[data-test="overview-stub"]',
      breadth:'[data-test="breadth-stub"]',search:'section[aria-labelledby="home-search-heading"]',
      watchlist:'section[aria-labelledby="home-watchlist-heading"]',predictions:'[data-test="predictions-stub"]',messages:'[data-test="messages-stub"]',
    }
    for(const [index,section] of main.entries()){
      expect(order(wrapper,selectors[section]!)).toBe(index)
    }
    for(const [index,section] of activity.entries()){
      expect(order(wrapper,selectors[section]!)).toBe(index)
    }
    expect(mocks.getPreferences).toHaveBeenCalledTimes(1)
  }finally{wrapper.unmount()}
})

it('keeps watchlist before recent predictions in DOM and default visual order with collapsed notes',async()=>{
  const {wrapper}=await setup(prefs())
  try{
    const activity=wrapper.get('div[aria-label="近期动态"]')
    const sections=activity.findAll(':scope > section')
    expect(sections.map(section=>section.attributes('aria-labelledby')||section.attributes('data-test'))).toEqual([
      'home-watchlist-heading','predictions-stub','messages-stub',
    ])
    expect(order(wrapper,'section[aria-labelledby="home-watchlist-heading"]')).toBeLessThan(order(wrapper,'[data-test="predictions-stub"]'))
    const notes=wrapper.get('details.guide')
    expect(notes.attributes('open')).toBeUndefined()
    expect(notes.get('summary').text()).toBe('行情数据说明')
  }finally{wrapper.unmount()}
})

it('falls back to beginner home order when preference loading fails',async()=>{
  mocks.getPreferences.mockRejectedValue(new Error('偏好服务暂不可用'))
  const pinia=createPinia()
  setActivePinia(pinia)
  useAuthStore().profile={userId:'user-a'} as never
  const router=createRouter({history:createMemoryHistory(),routes:[{path:'/',component:MarketHomePage}]})
  await router.push('/')
  await router.isReady()
  const wrapper=mount(MarketHomePage,{global:{plugins:[router,ElementPlus,pinia],stubs:{
    MarketOverview:{template:'<section data-test="overview-stub"/>'},MarketBreadthPanel:{template:'<section data-test="breadth-stub"/>'},
    WatchlistCards:true,RecentPredictions:true,RecentMessages:true,MarketScanner:true,StockScreen:true,
  }}})
  try{
    await flushPromises()
    expect(wrapper.get('.market-layout').attributes('data-home-mode')).toBe('BEGINNER')
    expect(wrapper.find('[data-test="home-learning-entry"]').exists()).toBe(true)
    expect(wrapper.find('#stock-query').exists()).toBe(true)
    expect(wrapper.find('[data-test="home-mode-hint"]').exists()).toBe(false)
  }finally{wrapper.unmount()}
})

it('shows the onboarding guide for a pending first-use state and removes it after skipping',async()=>{
  const {wrapper}=await setup(prefs({onboardingState:'PENDING',revision:0}))
  try{
    expect(wrapper.find('[data-test="preference-onboarding"]').exists()).toBe(true)
    mocks.skipPreferenceOnboarding.mockResolvedValue(prefs({onboardingState:'SKIPPED',revision:1}))
    await wrapper.get('[data-test="onboarding-skip"]').trigger('click')
    await flushPromises()
    expect(mocks.skipPreferenceOnboarding).toHaveBeenCalledTimes(1)
    expect(wrapper.find('[data-test="preference-onboarding"]').exists()).toBe(false)
    expect(wrapper.get('[data-test="home-mode-hint"]').text()).toContain('新手优先学习')
  }finally{wrapper.unmount()}
})
