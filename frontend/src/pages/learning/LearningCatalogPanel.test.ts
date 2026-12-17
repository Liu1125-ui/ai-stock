import {flushPromises,mount} from '@vue/test-utils'
import {createMemoryHistory,createRouter} from 'vue-router'
import {beforeEach,expect,it,vi} from 'vitest'
import LearningCatalogPanel from './LearningCatalogPanel.vue'
import type {LearningView} from '../../api/learning'

const mocks=vi.hoisted(()=>({
  getLearning:vi.fn(),
  setLearningFavorite:vi.fn(),
  auth:{profile:{userId:'user-a'} as {userId:string}|null},
}))
vi.mock('../../api/learning',()=>({getLearning:mocks.getLearning,setLearningFavorite:mocks.setLearningFavorite}))
vi.mock('../../stores/auth',()=>({useAuthStore:()=>mocks.auth}))

const view=(overrides:Partial<LearningView>={}):LearningView=>({
  homeMode:'BEGINNER',
  explanationStyle:'PLAIN',
  latestRiskLevel:null,
  latestRiskLevelLabel:null,
  recommendationBasis:'尚未完成风险自测，仅按首页偏好排序（首页偏好：新手优先学习）',
  recommendedIds:['indicator-ma','simulation-ledger'],
  favoriteIds:['indicator-macd'],
  categories:[{id:'INDICATOR',label:'指标'},{id:'SIMULATION',label:'模拟规则'}],
  articles:[
    {id:'indicator-ma',category:'INDICATOR',title:'MA 移动平均线',keywords:['MA5','均线'],summary:'观察一段时间的平均价格。',sections:[{heading:'怎么读',text:'停牌日跳过，样本不足显示为空。'}]},
    {id:'indicator-macd',category:'INDICATOR',title:'MACD 趋势与动能',keywords:['DIF','DEA'],summary:'比较两条指数移动平均线的差距。',sections:[{heading:'怎么读',text:'反映趋势变化，具有滞后性。'}]},
    {id:'simulation-ledger',category:'SIMULATION',title:'模拟交易记录',keywords:['账本','T+1'],summary:'按成交顺序记录模拟买卖与费用。',sections:[{heading:'规则',text:'A 股当日买入不可卖出。'}]},
  ],
  ...overrides,
})

async function setup(props:{article?:string;from?:string;refreshKey?:number}={}){
  const router=createRouter({history:createMemoryHistory(),routes:[
    {path:'/learn',component:LearningCatalogPanel},
    {path:'/market/:id',component:{template:'<div/>'}},
    {path:'/',component:{template:'<div/>'}},
  ]})
  await router.push('/learn')
  await router.isReady()
  const wrapper=mount(LearningCatalogPanel,{props,global:{plugins:[router]}})
  await flushPromises()
  return {router,wrapper}
}

beforeEach(()=>{
  vi.clearAllMocks()
  mocks.auth.profile={userId:'user-a'}
  mocks.getLearning.mockResolvedValue(view())
  mocks.setLearningFavorite.mockImplementation(async (articleId:string,favorite:boolean)=>({articleId,favorite,favoriteIds:favorite?['indicator-macd',articleId]:['indicator-macd']}))
})

it('loads the catalog with recommendation basis, recommended chips and existing favorites',async()=>{
  const {wrapper}=await setup()
  try{
    expect(wrapper.get('[data-test="learning-count"]').text()).toBe('3 / 3 条')
    expect(wrapper.get('[data-test="learning-recommendation"]').text()).toContain('尚未完成风险自测')
    expect(wrapper.find('[data-test="recommended-indicator-ma"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="recommended-simulation-ledger"]').exists()).toBe(true)
    expect(wrapper.get('[data-test="favorite-indicator-macd"]').attributes('aria-pressed')).toBe('true')
    expect(wrapper.get('[data-test="favorite-indicator-ma"]').attributes('aria-pressed')).toBe('false')
    expect(wrapper.findAll('[data-test="article-detail"]')).toHaveLength(0)
  }finally{wrapper.unmount()}
})

it('filters by multi-word search, category and favorites only',async()=>{
  const {wrapper}=await setup()
  try{
    await wrapper.get('[data-test="learning-search"]').setValue('macd 滞后')
    expect(wrapper.findAll('.article-card').map(card=>card.attributes('data-test'))).toEqual(['article-card-indicator-macd'])
    expect(wrapper.get('[data-test="learning-count"]').text()).toBe('1 / 3 条')

    await wrapper.get('[data-test="learning-search"]').setValue('没有匹配')
    expect(wrapper.findAll('.article-card')).toHaveLength(0)
    expect(wrapper.find('[data-test="learning-empty"]').exists()).toBe(true)

    await wrapper.get('[data-test="learning-search"]').setValue('')
    await wrapper.get('[data-test="learning-category"]').setValue('SIMULATION')
    expect(wrapper.findAll('.article-card').map(card=>card.attributes('data-test'))).toEqual(['article-card-simulation-ledger'])

    await wrapper.get('[data-test="learning-category"]').setValue('ALL')
    await wrapper.get('[data-test="learning-only-favorites"]').setValue(true)
    expect(wrapper.findAll('.article-card').map(card=>card.attributes('data-test'))).toEqual(['article-card-indicator-macd'])
  }finally{wrapper.unmount()}
})

it('toggles favorites through the server and preserves state on failure',async()=>{
  const {wrapper}=await setup()
  try{
    await wrapper.get('[data-test="favorite-indicator-ma"]').trigger('click')
    await flushPromises()
    expect(mocks.setLearningFavorite).toHaveBeenLastCalledWith('indicator-ma', true)
    expect(wrapper.get('[data-test="favorite-indicator-ma"]').attributes('aria-pressed')).toBe('true')

    mocks.setLearningFavorite.mockRejectedValueOnce(new Error('收藏服务暂不可用'))
    await wrapper.get('[data-test="favorite-indicator-ma"]').trigger('click')
    await flushPromises()
    expect(mocks.setLearningFavorite).toHaveBeenLastCalledWith('indicator-ma', false)
    expect(wrapper.get('[data-test="favorite-error"]').text()).toContain('收藏服务暂不可用')
    expect(wrapper.get('[data-test="favorite-indicator-ma"]').attributes('aria-pressed')).toBe('true')

    mocks.setLearningFavorite.mockImplementation(async (articleId:string,favorite:boolean)=>({articleId,favorite,favoriteIds:['indicator-macd']}))
    await wrapper.get('[data-test="favorite-indicator-ma"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test="favorite-indicator-ma"]').attributes('aria-pressed')).toBe('false')
  }finally{wrapper.unmount()}
})

it('opens article details and returns to a valid same-site origin including its anchor',async()=>{
  const {router,wrapper}=await setup({article:'indicator-ma',from:'/market/SH600030#indicator-guide'})
  try{
    const detail=wrapper.get('[data-test="article-detail"]')
    expect(detail.text()).toContain('MA 移动平均线')
    expect(detail.text()).toContain('停牌日跳过')
    await wrapper.get('[data-test="return-origin"]').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/market/SH600030')
    expect(router.currentRoute.value.hash).toBe('#indicator-guide')
  }finally{wrapper.unmount()}
})

it('ignores unsafe return origins and reports unknown articles',async()=>{
  const {wrapper}=await setup({article:'unknown-id',from:'//evil.example/redirect'})
  try{
    expect(wrapper.find('[data-test="article-detail"]').exists()).toBe(false)
    expect(wrapper.get('[data-test="article-not-found"]').text()).toContain('未找到该学习条目')
    expect(wrapper.find('[data-test="article-not-found"]').text()).not.toContain('返回原位置')
    expect(wrapper.find('[data-test="return-origin"]').exists()).toBe(false)
  }finally{wrapper.unmount()}
})

it('selects an article from its title button and refreshes on refreshKey change',async()=>{
  const {wrapper}=await setup()
  try{
    await wrapper.get('[data-test="article-card-simulation-ledger"] .title-button').trigger('click')
    expect(wrapper.get('[data-test="article-detail"]').text()).toContain('模拟交易记录')
    expect(wrapper.find('[data-test="favorite-detail-simulation-ledger"]').exists()).toBe(true)
    mocks.getLearning.mockResolvedValue(view({recommendationBasis:'最近风险自测：稳健型（仅用于调整学习内容，不代替正式风险评估）'}))
    await wrapper.setProps({refreshKey:1})
    await flushPromises()
    expect(mocks.getLearning).toHaveBeenCalledTimes(2)
    expect(wrapper.get('[data-test="learning-recommendation"]').text()).toContain('稳健型')
  }finally{wrapper.unmount()}
})

it('shows a load error and retries',async()=>{
  mocks.getLearning.mockRejectedValueOnce(new Error('学习内容暂不可用'))
  const {wrapper}=await setup()
  try{
    expect(wrapper.text()).toContain('学习内容暂不可用')
    mocks.getLearning.mockResolvedValue(view())
    await wrapper.get('[data-test="learning-retry"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test="learning-count"]').text()).toBe('3 / 3 条')
  }finally{wrapper.unmount()}
})
