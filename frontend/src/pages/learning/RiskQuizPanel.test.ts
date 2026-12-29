import {flushPromises,mount} from '@vue/test-utils'
import {beforeEach,expect,it,vi} from 'vitest'
import RiskQuizPanel from './RiskQuizPanel.vue'
import type {RiskQuizView} from '../../api/learning'

const mocks=vi.hoisted(()=>({
  getRiskQuiz:vi.fn(),
  submitRiskQuiz:vi.fn(),
  auth:{profile:{userId:'user-a'} as {userId:string}|null},
}))
vi.mock('../../api/learning',()=>({getRiskQuiz:mocks.getRiskQuiz,submitRiskQuiz:mocks.submitRiskQuiz}))
vi.mock('../../stores/auth',()=>({useAuthStore:()=>mocks.auth}))

const quiz=(overrides:Partial<RiskQuizView>={}):RiskQuizView=>({
  version:'risk-quiz-v1',
  title:'风险承受与学习起点自测',
  disclaimer:'仅用于调整学习内容推荐，不代替正式风险评估。',
  maxRawScore:21,
  questions:[
    {id:'q1',text:'遇到短期回撤时你会怎么做？',options:[
      {id:'a',text:'立即全部卖出',score:0},{id:'b',text:'先观察并核对原因',score:1},
      {id:'c',text:'按计划分批调整',score:2},{id:'d',text:'继续加仓',score:3},
    ]},
    {id:'q2',text:'你更看重哪类学习内容？',options:[
      {id:'a',text:'基础概念',score:0},{id:'b',text:'指标口径',score:1},
      {id:'c',text:'组合风险',score:2},{id:'d',text:'进阶模型',score:3},
    ]},
  ],
  scoring:[
    {level:'CONSERVATIVE',label:'保守型',minScore:0,maxScore:39,summary:'先打牢基础概念与风险提示。'},
    {level:'BALANCED',label:'稳健型',minScore:40,maxScore:69,summary:'适合结合交易规则与分散配置学习。'},
    {level:'AGGRESSIVE',label:'进取型',minScore:70,maxScore:100,summary:'可进一步学习组合风险与回测核验。'},
  ],
  latest:null,
  history:[
    {attemptId:'old-1',quizVersion:'risk-quiz-v1',score:33,level:'CONSERVATIVE',levelLabel:'保守型',answers:[],createdAt:'2026-12-10T02:00:00Z'},
  ],
  ...overrides,
})

async function setup(){
  const wrapper=mount(RiskQuizPanel)
  await flushPromises()
  return wrapper
}

beforeEach(()=>{
  vi.clearAllMocks()
  mocks.auth.profile={userId:'user-a'}
  mocks.getRiskQuiz.mockResolvedValue(quiz())
})

it('shows version, scoring scale, disclaimer and history without inventing a latest result',async()=>{
  const wrapper=await setup()
  try{
    expect(wrapper.get('[data-test="risk-version"]').text()).toBe('问卷版本：第 1 版')
    expect(wrapper.get('[data-test="risk-version"]').attributes('title')).toBe('risk-quiz-v1')
    expect(wrapper.get('[data-test="risk-history"]').text()).toContain('第 1 版')
    expect(wrapper.get('[data-test="risk-history"]').text()).not.toContain('risk-quiz-v1')
    expect(wrapper.text()).toContain('原始分上限 21 分')
    expect(wrapper.get('[data-test="risk-disclaimer"]').text()).toContain('不代替正式风险评估')
    const scoring=wrapper.get('[data-test="risk-scoring"]').text()
    expect(scoring).toContain('0–39 分 · 保守型')
    expect(scoring).toContain('40–69 分 · 稳健型')
    expect(scoring).toContain('70–100 分 · 进取型')
    expect(wrapper.find('[data-test="risk-result"]').exists()).toBe(false)
    expect(wrapper.get('[data-test="risk-history"]').text()).toContain('保守型')
  }finally{wrapper.unmount()}
})

it('blocks submission until every question is answered',async()=>{
  const wrapper=await setup()
  try{
    await wrapper.get('input[name="risk-q1"][value="b"]').setValue()
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(mocks.submitRiskQuiz).not.toHaveBeenCalled()
    expect(wrapper.get('[data-test="risk-submit-error"]').text()).toContain('还有 1 题未作答')
  }finally{wrapper.unmount()}
})

it('submits all answers, shows score and level advice, emits updated and prepends history',async()=>{
  const attempt={attemptId:'new-1',quizVersion:'risk-quiz-v1',score:67,level:'BALANCED',levelLabel:'稳健型',
    answers:[
      {questionId:'q1',optionId:'b',optionText:'先观察并核对原因',score:1},
      {questionId:'q2',optionId:'c',optionText:'组合风险',score:2},
    ],createdAt:'2026-12-16T01:05:00Z'}
  mocks.submitRiskQuiz.mockResolvedValue(attempt)
  const wrapper=await setup()
  try{
    await wrapper.get('input[name="risk-q1"][value="b"]').setValue()
    await wrapper.get('input[name="risk-q2"][value="c"]').setValue()
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(mocks.submitRiskQuiz).toHaveBeenCalledExactlyOnceWith('risk-quiz-v1',[
      {questionId:'q1',optionId:'b'},{questionId:'q2',optionId:'c'},
    ])
    const result=wrapper.get('[data-test="risk-result"]')
    expect(result.get('[data-test="risk-score"]').text()).toBe('67 分')
    expect(result.get('[data-test="risk-level"]').text()).toBe('稳健型')
    expect(result.text()).toContain('第 1 版')
    expect(result.text()).not.toContain('risk-quiz-v1')
    expect(result.text()).toContain('结合交易规则与分散配置学习')
    expect(wrapper.emitted('updated')).toHaveLength(1)
    const rows=wrapper.get('[data-test="risk-history"]').findAll('tbody tr')
    expect(rows).toHaveLength(2)
    expect(rows[0]!.text()).toContain('稳健型')
  }finally{wrapper.unmount()}
})

it('keeps answers and shows an error when submission fails',async()=>{
  mocks.submitRiskQuiz.mockRejectedValueOnce(new Error('提交服务暂不可用'))
  const wrapper=await setup()
  try{
    await wrapper.get('input[name="risk-q1"][value="a"]').setValue()
    await wrapper.get('input[name="risk-q2"][value="d"]').setValue()
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(wrapper.get('[data-test="risk-submit-error"]').text()).toContain('提交服务暂不可用')
    expect((wrapper.get('input[name="risk-q1"][value="a"]').element as HTMLInputElement).checked).toBe(true)
    expect((wrapper.get('input[name="risk-q2"][value="d"]').element as HTMLInputElement).checked).toBe(true)
    expect(wrapper.find('[data-test="risk-result"]').exists()).toBe(false)
    expect(wrapper.emitted('updated')).toBeUndefined()
    expect(wrapper.get('[data-test="risk-submit"]').attributes('disabled')).toBeUndefined()
  }finally{wrapper.unmount()}
})

it('shows a load error and retries',async()=>{
  mocks.getRiskQuiz.mockRejectedValueOnce(new Error('自测服务暂不可用'))
  const wrapper=await setup()
  try{
    expect(wrapper.text()).toContain('自测服务暂不可用')
    mocks.getRiskQuiz.mockResolvedValue(quiz())
    await wrapper.get('[data-test="risk-retry"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test="risk-version"]').text()).toBe('问卷版本：第 1 版')
  }finally{wrapper.unmount()}
})
