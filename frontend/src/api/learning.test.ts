import {beforeEach,expect,it,vi} from 'vitest'
import * as api from './learning'
import {request} from './auth'

vi.mock('./auth',()=>({request:vi.fn(() => Promise.resolve(null))}))

beforeEach(() => vi.mocked(request).mockClear())

it('wraps preference, learning, risk and knowledge endpoints with documented methods and bodies', async () => {
  await api.getPreferences()
  expect(request).toHaveBeenLastCalledWith('/users/me/preferences')
  await api.savePreferences({homeMode:'PRO',explanationStyle:'PRO',revision:2})
  expect(request).toHaveBeenLastCalledWith('/users/me/preferences','PUT',{homeMode:'PRO',explanationStyle:'PRO',revision:2})
  await api.skipPreferenceOnboarding()
  expect(request).toHaveBeenLastCalledWith('/users/me/preferences/skip','POST',{})
  await api.resetPreferences(3)
  expect(request).toHaveBeenLastCalledWith('/users/me/preferences/reset','POST',{revision:3})

  await api.getLearning()
  expect(request).toHaveBeenLastCalledWith('/users/me/learning')
  await api.setLearningFavorite('indicator-ma', true)
  expect(request).toHaveBeenLastCalledWith('/users/me/learning/favorites','POST',{articleId:'indicator-ma',favorite:true})

  await api.getRiskQuiz()
  expect(request).toHaveBeenLastCalledWith('/users/me/risk-quiz')
  const riskAnswers = [{questionId:'q1',optionId:'b'}]
  await api.submitRiskQuiz('risk-quiz-v1', riskAnswers)
  expect(request).toHaveBeenLastCalledWith('/users/me/risk-quiz/attempts','POST',{quizVersion:'risk-quiz-v1',answers:riskAnswers})

  await api.getKnowledgeQuiz()
  expect(request).toHaveBeenLastCalledWith('/users/me/quiz')
  const quizAnswers = [{questionId:'k1',optionId:'b'}]
  await api.submitKnowledgeQuiz('quiz-v1', quizAnswers)
  expect(request).toHaveBeenLastCalledWith('/users/me/quiz-attempts','POST',{quizVersion:'quiz-v1',answers:quizAnswers})
})

it('provides safe labels for unknown modes and styles', () => {
  expect(api.homeModeLabel('BEGINNER')).toBe('新手优先学习')
  expect(api.homeModeLabel('UNKNOWN')).toBe('新手优先学习')
  expect(api.explanationStyleLabel('PRO')).toBe('专业')
  expect(api.explanationStyleLabel('UNKNOWN')).toBe('通俗')
  expect(api.HOME_MODE_OPTIONS.map(item => item.value)).toEqual(['BEGINNER','PRO','HOLDINGS','RESEARCH'])
  expect(api.EXPLANATION_STYLE_OPTIONS.map(item => item.value)).toEqual(['PLAIN','PRO'])
})
