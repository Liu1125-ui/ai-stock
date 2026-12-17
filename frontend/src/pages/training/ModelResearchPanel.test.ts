import {flushPromises,mount} from '@vue/test-utils'
import {createPinia} from 'pinia'
import {beforeEach,expect,it,vi} from 'vitest'
import * as api from '../../api/modelEvaluation'
import {useAuthStore} from '../../stores/auth'
import ModelResearchPanel from './ModelResearchPanel.vue'

vi.mock('../../api/modelEvaluation',()=>({modelComparison:vi.fn(),modelApplicability:vi.fn()}))

const comparison={
  ruleVersion:'model-comparison-v1',
  notice:'仅作历史统计，不排名、不判断优劣。',
  items:[{
    modelId:'m1',artifactId:'transformer-s3-pool',manifestHash:'hash',scope:'STOCK_POOL',scopeLabel:'股票池逐股回测',
    instrumentId:'SH600036',sampleCount:79,modelMae:'0.0145',baselineMae:'0.0150',
    periodFrom:'2025-01-02',periodThrough:'2026-11-19',registeredAt:'2026-11-20T00:00:00Z',
  }],
  excluded:[{modelId:'m2',artifactId:'lstm-hk-7stock-r2-v1',reason:'港股离线研究模型，未提供沪深同切分独立留出验证'}],
}
const applicability={
  ruleVersion:'model-applicability-v1',
  notice:'仅作历史统计，不判断优劣或未来表现。',
  marketStateRule:'至少 21 根原点前正常日线，近 20 日涨跌幅不低于 2% 记为强势。',
  minSamples:10,
  groups:[{
    modelId:'m1',artifactId:'transformer-s3-pool',marketState:'UP',marketStateLabel:'强势',
    sampleCount:3,verifiedPointCount:9,avgNormalizedMae:'0.01350000',avgBaselineNormalizedMae:'0.01400000',
    insufficient:true,note:'样本不足（少于10条），仅列统计，不作优劣判断',
  }],
  verifiedRecords:5,classifiedRecords:3,unclassifiedRecords:2,
  unclassifiedReasons:{INSUFFICIENT_PRE_ORIGIN_BARS:2},
}

function panel(){
  const pinia=createPinia()
  useAuthStore(pinia).profile={userId:'owner',email:'test@example.com',nickname:'测试',role:'USER',status:'ENABLED',emailVerified:true,experimentAllowed:true,revision:0}
  return mount(ModelResearchPanel,{global:{plugins:[pinia]}})
}

beforeEach(()=>{
  vi.resetAllMocks()
  vi.mocked(api.modelComparison).mockResolvedValue(comparison)
  vi.mocked(api.modelApplicability).mockResolvedValue(applicability)
})

it('shows model versus baseline errors, excluded models and insufficient samples',async()=>{
  const wrapper=panel()
  try {
    await flushPromises()
    expect(wrapper.text()).toContain('transformer-s3-pool')
    expect(wrapper.text()).toContain('股票池逐股回测')
    expect(wrapper.text()).toContain('1.4500%')
    expect(wrapper.text()).toContain('1.5000%')
    expect(wrapper.text()).toContain('比基线低 0.0500 个百分点')
    expect(wrapper.text()).toContain('港股离线研究模型')
    expect(wrapper.text()).toContain('强势')
    expect(wrapper.text()).toContain('样本不足')
    expect(wrapper.text()).toContain('INSUFFICIENT_PRE_ORIGIN_BARS')
    expect(wrapper.findAll('[role="alert"]')).toHaveLength(0)
  } finally {wrapper.unmount()}
})

it('reports a failed load inline and retries on demand',async()=>{
  vi.mocked(api.modelComparison).mockRejectedValueOnce(new Error('服务响应异常'))
  const wrapper=panel()
  try {
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain('服务响应异常')
    await wrapper.get('section:first-of-type button').trigger('click')
    await flushPromises()
    expect(api.modelComparison).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('1.4500%')
  } finally {wrapper.unmount()}
})

it('reloads both read-only views when the account changes',async()=>{
  const pinia=createPinia()
  const auth=useAuthStore(pinia)
  auth.profile={userId:'owner',email:'test@example.com',nickname:'测试',role:'USER',status:'ENABLED',emailVerified:true,experimentAllowed:true,revision:0}
  const wrapper=mount(ModelResearchPanel,{global:{plugins:[pinia]}})
  try {
    await flushPromises()
    expect(api.modelComparison).toHaveBeenCalledTimes(1)
    auth.profile={...auth.profile!,userId:'other'}
    await flushPromises()
    expect(api.modelComparison).toHaveBeenCalledTimes(2)
    expect(api.modelApplicability).toHaveBeenCalledTimes(2)
  } finally {wrapper.unmount()}
})
