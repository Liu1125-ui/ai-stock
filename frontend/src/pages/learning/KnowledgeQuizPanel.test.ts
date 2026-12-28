import {flushPromises,mount} from '@vue/test-utils'
import {createMemoryHistory,createRouter} from 'vue-router'
import {beforeEach,expect,it,vi} from 'vitest'
import KnowledgeQuizPanel from './KnowledgeQuizPanel.vue'
import type {KnowledgeAttempt,KnowledgeQuizView} from '../../api/learning'

const mocks=vi.hoisted(()=>({
  getKnowledgeQuiz:vi.fn(),
  submitKnowledgeQuiz:vi.fn(),
  auth:{profile:{userId:'user-a'} as {userId:string}|null},
}))
vi.mock('../../api/learning',()=>({getKnowledgeQuiz:mocks.getKnowledgeQuiz,submitKnowledgeQuiz:mocks.submitKnowledgeQuiz}))
vi.mock('../../stores/auth',()=>({useAuthStore:()=>mocks.auth}))

const oldAttempt:KnowledgeAttempt={
  attemptId:'hist-1',
  quizVersion:'quiz-v0',
  total:1,
  correctCount:1,
  scorePercent:'100.0000',
  allCorrect:true,
  answers:[{
    questionId:'k9',articleId:'indicator-macd',stem:'旧题库题目',selectedOptionId:'b',selectedText:'旧正确选项',
    correctOptionId:'b',correctText:'旧正确选项',correct:true,explanation:'旧版本解析快照保留不变。',
  }],
  createdAt:'2026-12-01T01:00:00Z',
}

const quiz=(overrides:Partial<KnowledgeQuizView>={}):KnowledgeQuizView=>({
  version:'quiz-v1',
  title:'指标与规则知识测验',
  notice:'题目关联学习条目，提交后评分并展示解析；历史成绩保留题库版本。',
  total:2,
  questions:[
    {id:'k1',articleId:'indicator-ma',stem:'MA5 表示什么？',options:[
      {id:'a',text:'5 日成交量'},{id:'b',text:'5 个有效交易日收盘价的简单平均'},{id:'c',text:'5 日最高价'},{id:'d',text:'5 日涨幅'},
    ]},
    {id:'k2',articleId:'indicator-rsi',stem:'RSI14 的取值范围是？',options:[
      {id:'a',text:'-100 到 100'},{id:'b',text:'0 到 10'},{id:'c',text:'0 到 100'},{id:'d',text:'不限范围'},
    ]},
  ],
  history:[oldAttempt],
  ...overrides,
})

const newAttempt:KnowledgeAttempt={
  attemptId:'new-1',
  quizVersion:'quiz-v1',
  total:2,
  correctCount:1,
  scorePercent:'50.0000',
  allCorrect:false,
  answers:[
    {questionId:'k1',articleId:'indicator-ma',stem:'MA5 表示什么？',selectedOptionId:'a',selectedText:'5 日成交量',correctOptionId:'b',correctText:'5 个有效交易日收盘价的简单平均',correct:false,explanation:'MA5 是最近 5 个有成交交易日收盘价的平均值。'},
    {questionId:'k2',articleId:'indicator-rsi',stem:'RSI14 的取值范围是？',selectedOptionId:'c',selectedText:'0 到 100',correctOptionId:'c',correctText:'0 到 100',correct:true,explanation:'RSI 取值位于 0 到 100。'},
  ],
  createdAt:'2026-12-16T01:05:00Z',
}

async function setup(){
  const router=createRouter({history:createMemoryHistory(),routes:[
    {path:'/learn',component:{template:'<div/>'}},
    {path:'/',component:{template:'<div/>'}},
  ]})
  await router.push('/learn')
  await router.isReady()
  const wrapper=mount(KnowledgeQuizPanel,{global:{plugins:[router]}})
  await flushPromises()
  return wrapper
}

beforeEach(()=>{
  vi.clearAllMocks()
  mocks.auth.profile={userId:'user-a'}
  mocks.getKnowledgeQuiz.mockResolvedValue(quiz())
})

it('shows the question bank version, questions, and preserved old-version history snapshot',async()=>{
  const wrapper=await setup()
  try{
    expect(wrapper.get('[data-test="quiz-version"]').text()).toBe('题库版本：第 1 版')
    expect(wrapper.get('[data-test="quiz-version"]').attributes('title')).toBe('quiz-v1')
    expect(wrapper.text()).toContain('MA5 表示什么？')
    expect(wrapper.text()).not.toContain('旧版本解析快照保留不变')
    expect(wrapper.find('[data-test="quiz-result"]').exists()).toBe(false)
    const history=wrapper.get('[data-test="quiz-history"]')
    expect(history.text()).toContain('第 0 版')
    expect(history.text()).not.toContain('quiz-v0')
    expect(history.text()).toContain('100%')
    await wrapper.get('[data-test="quiz-history-review-hist-1"]').trigger('click')
    const result=wrapper.get('[data-test="quiz-result"]')
    expect(result.text()).toContain('历史成绩复查 · 第 0 版')
    expect(result.text()).toContain('100%')
    expect(result.text()).toContain('全部正确')
    expect(result.text()).toContain('旧版本解析快照保留不变。')
  }finally{wrapper.unmount()}
})

it('requires every question before submitting',async()=>{
  const wrapper=await setup()
  try{
    await wrapper.get('input[name="quiz-k1"][value="b"]').setValue()
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(mocks.submitKnowledgeQuiz).not.toHaveBeenCalled()
    expect(wrapper.get('[data-test="quiz-submit-error"]').text()).toContain('还有 1 题未作答')
  }finally{wrapper.unmount()}
})

it('submits answers, shows score and explanations, marks wrong answers and links to articles',async()=>{
  mocks.submitKnowledgeQuiz.mockResolvedValue(newAttempt)
  const wrapper=await setup()
  try{
    await wrapper.get('input[name="quiz-k1"][value="a"]').setValue()
    await wrapper.get('input[name="quiz-k2"][value="c"]').setValue()
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(mocks.submitKnowledgeQuiz).toHaveBeenCalledExactlyOnceWith('quiz-v1',[
      {questionId:'k1',optionId:'a'},{questionId:'k2',optionId:'c'},
    ])
    expect(wrapper.get('[data-test="quiz-score"]').text()).toBe('50%')
    const result=wrapper.get('[data-test="quiz-result"]')
    expect(result.text()).toContain('答对 1 / 2')
    expect(result.text()).toContain('本次成绩与解析 · 第 1 版')
    const wrong=wrapper.get('[data-test="quiz-review-k1"]')
    expect(wrong.find('[data-test="wrong-answer"]').exists()).toBe(true)
    expect(wrong.text()).toContain('5 个有效交易日收盘价的简单平均')
    expect(wrong.text()).toContain('MA5 是最近 5 个有成交交易日收盘价的平均值。')
    const link=wrong.get('[data-test="quiz-article-link"]')
    expect(link.attributes('href')).toContain('/learn?article=indicator-ma')
    expect(wrapper.get('[data-test="quiz-review-k2"]').find('[data-test="wrong-answer"]').exists()).toBe(false)
    expect(wrapper.get('[data-test="quiz-history"]').findAll('tbody tr')).toHaveLength(2)
  }finally{wrapper.unmount()}
})

it('keeps selected answers and shows an error when submission fails',async()=>{
  mocks.submitKnowledgeQuiz.mockRejectedValueOnce(new Error('测验提交暂不可用'))
  const wrapper=await setup()
  try{
    await wrapper.get('input[name="quiz-k1"][value="d"]').setValue()
    await wrapper.get('input[name="quiz-k2"][value="a"]').setValue()
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(wrapper.get('[data-test="quiz-submit-error"]').text()).toContain('测验提交暂不可用')
    expect((wrapper.get('input[name="quiz-k1"][value="d"]').element as HTMLInputElement).checked).toBe(true)
    expect((wrapper.get('input[name="quiz-k2"][value="a"]').element as HTMLInputElement).checked).toBe(true)
    expect(wrapper.find('[data-test="quiz-result"]').exists()).toBe(false)
    expect(wrapper.get('[data-test="quiz-submit"]').attributes('disabled')).toBeUndefined()
  }finally{wrapper.unmount()}
})

it('shows a load error and retries',async()=>{
  mocks.getKnowledgeQuiz.mockRejectedValueOnce(new Error('题库读取失败'))
  const wrapper=await setup()
  try{
    expect(wrapper.text()).toContain('题库读取失败')
    mocks.getKnowledgeQuiz.mockResolvedValue(quiz({history:[]}))
    await wrapper.get('[data-test="quiz-retry"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test="quiz-version"]').text()).toBe('题库版本：第 1 版')
    expect(wrapper.get('[data-test="quiz-history"]').text()).toContain('暂无历史成绩')
  }finally{wrapper.unmount()}
})
