import {flushPromises,mount} from '@vue/test-utils'
import {createMemoryHistory,createRouter} from 'vue-router'
import {beforeEach,expect,it,vi} from 'vitest'
import NewUserGuide from './NewUserGuide.vue'
import {GUIDE_RESTORE_EVENT,guideKey,restoreGuide} from './newUserGuide'

const mocks=vi.hoisted(()=>({
  getPreferences:vi.fn(),
  listWatchlist:vi.fn(),
  predictionHistory:vi.fn(),
  getSimulationTrades:vi.fn(),
}))
vi.mock('../api/learning',()=>({getPreferences:mocks.getPreferences}))
vi.mock('../api/watchlist',()=>({listWatchlist:mocks.listWatchlist}))
vi.mock('../api/predictions',()=>({predictionHistory:mocks.predictionHistory}))
vi.mock('../api/simulation',()=>({getSimulationTrades:mocks.getSimulationTrades}))

const key=(userId:string)=>guideKey(userId)
const preference=(onboardingState:string)=>({homeMode:'BEGINNER',explanationStyle:'PLAIN',onboardingState,customized:false,revision:1})
const trade=(predictionId?:string)=>({id:'SH600030',date:'2026-01-05',qty:100,price:1000,fee:5,...(predictionId?{prediction:{predictionId}}:{})})

async function mountGuide(userId='member'){
  const router=createRouter({history:createMemoryHistory(),routes:[
    {path:'/',component:{template:'<div/>'}},
    {path:'/profile',component:{template:'<div/>'}},
    {path:'/predictions',component:{template:'<div/>'}},
    {path:'/simulation',component:{template:'<div/>'}},
    {path:'/help',component:{template:'<div/>'}},
    {path:'/market/:id',component:{template:'<div/>'}},
  ]})
  await router.push('/')
  await router.isReady()
  const wrapper=mount(NewUserGuide,{props:{userId},global:{plugins:[router]}})
  await flushPromises()
  return {wrapper,router}
}

beforeEach(()=>{
  localStorage.clear()
  sessionStorage.clear()
  vi.clearAllMocks()
  mocks.getPreferences.mockResolvedValue(preference('PENDING'))
  mocks.listWatchlist.mockResolvedValue({items:[],page:1,size:20,total:0})
  mocks.predictionHistory.mockResolvedValue({items:[],total:0,page:1,size:20})
  mocks.getSimulationTrades.mockResolvedValue([])
})

it('lists the six on-boarding steps and keeps them incomplete without business records',async()=>{
  const {wrapper,router}=await mountGuide()
  try{
    expect(wrapper.find('[data-testid="new-user-guide"]').exists()).toBe(true)
    expect(wrapper.findAll('.guide-steps li')).toHaveLength(6)
    expect(wrapper.findAll('.guide-steps li strong').map(node=>node.text())).toEqual([
      '设置使用偏好','加入第一只自选股','查看一次行情分析','保存一次五日预测','记一笔模拟交易','在预测复盘中对照一次',
    ])
    expect(wrapper.get('[data-test="new-user-guide-progress"]').text()).toContain('已完成 0/6 步')
    expect(wrapper.text()).toContain('只按已有业务记录判断')
    for(const step of wrapper.findAll('.guide-steps li')){
      expect(step.attributes('data-done')).toBe('false')
      expect(step.text()).toContain('未完成')
    }
    expect(wrapper.text()).toContain('并非在每个样本都优于价格不变基线')
    expect(wrapper.get('a[href="#stock-query"]').text()).toBe('去搜索股票')
    expect(wrapper.get('a[href="/help"]').text()).toBe('查看完整使用说明')
    expect(router.currentRoute.value.path).toBe('/')
  }finally{wrapper.unmount()}
})

it('marks steps done only from existing successful records and links recent analysis',async()=>{
  mocks.getPreferences.mockResolvedValue(preference('SAVED'))
  mocks.listWatchlist.mockResolvedValue({items:[{instrumentId:'SH600030',createdAt:'2026-12-17T00:00:00Z'}],page:1,size:20,total:1})
  mocks.predictionHistory.mockResolvedValue({items:[{predictionId:'p1',state:'SUCCEEDED'}],total:1,page:1,size:20})
  mocks.getSimulationTrades.mockResolvedValue([trade('00000000-0000-0000-0000-000000000001')])
  sessionStorage.setItem('stock:reading:member',JSON.stringify(['/market/SH600030']))
  const {wrapper}=await mountGuide()
  try{
    await flushPromises()
    expect(wrapper.get('[data-test="new-user-guide-progress"]').text()).toContain('已完成 6/6 步')
    expect(wrapper.findAll('.guide-steps li').map(step=>step.attributes('data-done'))).toEqual(['true','true','true','true','true','true'])
    expect(wrapper.findAll('.guide-steps li').map(step=>step.text()).every(text=>text.includes('已完成'))).toBe(true)
    const analysis=wrapper.get('[data-step="analysis"] a')
    expect(analysis.text()).toBe('打开最近分析')
    expect(analysis.attributes('href')).toBe('/market/SH600030')
    expect(wrapper.find('[data-test="new-user-guide-error"]').exists()).toBe(false)
  }finally{wrapper.unmount()}
})

it('does not count failed predictions, unlinked or voided simulation rows as success',async()=>{
  mocks.getPreferences.mockResolvedValue(preference('SAVED'))
  mocks.listWatchlist.mockResolvedValue({items:[{instrumentId:'SH600030',createdAt:'2026-12-17T00:00:00Z'}],page:1,size:20,total:1})
  mocks.predictionHistory.mockResolvedValue({items:[{predictionId:'p1',state:'FAILED'}],total:1,page:1,size:20})
  mocks.getSimulationTrades.mockResolvedValue([{...trade('00000000-0000-0000-0000-000000000002'),voided:true}])
  const {wrapper}=await mountGuide()
  try{
    await flushPromises()
    expect(wrapper.get('[data-test="new-user-guide-progress"]').text()).toContain('已完成 2/6 步')
    expect(wrapper.get('[data-step="preference"]').attributes('data-done')).toBe('true')
    expect(wrapper.get('[data-step="watchlist"]').attributes('data-done')).toBe('true')
    expect(wrapper.get('[data-step="analysis"]').attributes('data-done')).toBe('false')
    expect(wrapper.get('[data-step="prediction"]').attributes('data-done')).toBe('false')
    expect(wrapper.get('[data-step="simulation"]').attributes('data-done')).toBe('false')
    expect(wrapper.get('[data-step="review"]').attributes('data-done')).toBe('false')
  }finally{wrapper.unmount()}
  mocks.getSimulationTrades.mockResolvedValue([trade()])
  const second=await mountGuide()
  try{
    await flushPromises()
    expect(second.wrapper.get('[data-step="simulation"]').attributes('data-done')).toBe('true')
    expect(second.wrapper.get('[data-step="review"]').attributes('data-done')).toBe('false')
  }finally{second.wrapper.unmount()}
})

it('keeps steps unconfirmed when a status request fails and retries on demand',async()=>{
  mocks.getPreferences.mockResolvedValue(preference('SAVED'))
  mocks.listWatchlist.mockRejectedValueOnce(new Error('offline')).mockResolvedValueOnce({items:[{instrumentId:'SH600030',createdAt:'2026-12-17T00:00:00Z'}],page:1,size:20,total:1})
  const {wrapper}=await mountGuide()
  try{
    expect(wrapper.get('[data-test="new-user-guide-error"]').text()).toContain('部分步骤状态暂时无法读取')
    expect(wrapper.get('[data-step="watchlist"]').text()).toContain('暂无法确认')
    expect(wrapper.get('[data-step="watchlist"]').attributes('data-done')).toBe('false')
    expect(wrapper.get('[data-test="new-user-guide-progress"]').text()).toContain('已完成 1/6 步')
    await wrapper.get('[data-test="new-user-guide-retry"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="new-user-guide-error"]').exists()).toBe(false)
    expect(wrapper.get('[data-step="watchlist"]').attributes('data-done')).toBe('true')
    expect(wrapper.get('[data-test="new-user-guide-progress"]').text()).toContain('已完成 2/6 步')
  }finally{wrapper.unmount()}
})

it('closes and skips per account, then restores from the reading tools entry',async()=>{
  const first=await mountGuide('one')
  try{
    await first.wrapper.get('[data-testid="new-user-guide-close"]').trigger('click')
    expect(first.wrapper.find('[data-testid="new-user-guide"]').exists()).toBe(false)
    expect(localStorage.getItem(key('one'))).toBe('1')
  }finally{first.wrapper.unmount()}
  const again=await mountGuide('one')
  try{expect(again.wrapper.find('[data-testid="new-user-guide"]').exists()).toBe(false)}finally{again.wrapper.unmount()}
  const another=await mountGuide('two')
  try{expect(another.wrapper.find('[data-testid="new-user-guide"]').exists()).toBe(true)}finally{another.wrapper.unmount()}
  restoreGuide('one')
  const skippable=await mountGuide('one')
  try{
    await skippable.wrapper.get('[data-testid="new-user-guide-dismiss"]').trigger('click')
    expect(skippable.wrapper.find('[data-testid="new-user-guide"]').exists()).toBe(false)
    restoreGuide('one')
    expect(localStorage.getItem(key('one'))).toBeNull()
    await flushPromises()
    expect(skippable.wrapper.find('[data-testid="new-user-guide"]').exists()).toBe(true)
    expect(mocks.getPreferences.mock.calls.length).toBeGreaterThanOrEqual(2)
  }finally{skippable.wrapper.unmount()}
})

it('still shows and dismisses when browser storage is unavailable',async()=>{
  const get=vi.spyOn(Storage.prototype,'getItem').mockImplementation(()=>{throw new Error('blocked')})
  const set=vi.spyOn(Storage.prototype,'setItem').mockImplementation(()=>{throw new Error('blocked')})
  const {wrapper}=await mountGuide()
  try{
    expect(wrapper.find('[data-testid="new-user-guide"]').exists()).toBe(true)
    await wrapper.get('[data-testid="new-user-guide-dismiss"]').trigger('click')
    expect(wrapper.find('[data-testid="new-user-guide"]').exists()).toBe(false)
  }finally{
    wrapper.unmount();get.mockRestore();set.mockRestore()
  }
})
