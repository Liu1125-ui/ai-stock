import {request} from './auth'

export type HomeMode='BEGINNER'|'PRO'|'HOLDINGS'|'RESEARCH'
export type ExplanationStyle='PLAIN'|'PRO'
export type OnboardingState='PENDING'|'SAVED'|'SKIPPED'

export interface PreferenceView {
  homeMode: HomeMode
  explanationStyle: ExplanationStyle
  onboardingState: OnboardingState
  customized: boolean
  revision: number
}

export interface HomeModeOption {value: HomeMode; label: string; description: string}
export const HOME_MODE_OPTIONS: HomeModeOption[] = [
  {value: 'BEGINNER', label: '新手优先学习', description: '首页优先展示学习入口与基础内容，先理解规则再操作。'},
  {value: 'PRO', label: '专业优先筛选', description: '首页优先展示搜索与多条件选股，快速定位候选证券。'},
  {value: 'HOLDINGS', label: '持仓优先资产', description: '首页优先展示我的自选与持仓相关入口，便于跟踪已有资产。'},
  {value: 'RESEARCH', label: '研究优先核验', description: '首页优先展示最近预测与核验入口，便于回顾研究记录。'},
]
export const EXPLANATION_STYLE_OPTIONS: {value: ExplanationStyle; label: string; description: string}[] = [
  {value: 'PLAIN', label: '通俗', description: '用日常语言解释指标与规则，适合初次接触。'},
  {value: 'PRO', label: '专业', description: '保留参数、计算口径与适用边界，便于复核。'},
]
export function homeModeLabel(mode: string): string {
  return HOME_MODE_OPTIONS.find(option => option.value === mode)?.label || '新手优先学习'
}
export function explanationStyleLabel(style: string): string {
  return EXPLANATION_STYLE_OPTIONS.find(option => option.value === style)?.label || '通俗'
}

export const getPreferences = () => request<PreferenceView>('/users/me/preferences')
export const savePreferences = (input: {homeMode: HomeMode; explanationStyle: ExplanationStyle; revision: number}) =>
  request<PreferenceView>('/users/me/preferences', 'PUT', input)
export const skipPreferenceOnboarding = () => request<PreferenceView>('/users/me/preferences/skip', 'POST', {})
export const resetPreferences = (revision: number) => request<PreferenceView>('/users/me/preferences/reset', 'POST', {revision})

export interface LearningSection {heading: string; text: string}
export interface LearningArticle {
  id: string
  category: string
  title: string
  keywords: string[]
  summary: string
  sections: LearningSection[]
}
export interface LearningCategory {id: string; label: string}
export interface LearningView {
  homeMode: HomeMode
  explanationStyle: ExplanationStyle
  latestRiskLevel: string | null
  latestRiskLevelLabel: string | null
  recommendationBasis: string
  recommendedIds: string[]
  favoriteIds: string[]
  categories: LearningCategory[]
  articles: LearningArticle[]
}
export interface FavoriteResult {articleId: string; favorite: boolean; favoriteIds: string[]}
export const getLearning = () => request<LearningView>('/users/me/learning')
export const setLearningFavorite = (articleId: string, favorite: boolean) =>
  request<FavoriteResult>('/users/me/learning/favorites', 'POST', {articleId, favorite})

export interface RiskOption {id: string; text: string; score: number}
export interface RiskQuestion {id: string; text: string; options: RiskOption[]}
export interface RiskBand {level: string; label: string; minScore: number; maxScore: number; summary: string}
export interface RiskAnswerInput {questionId: string; optionId: string}
export interface RiskAnswerView {questionId: string; optionId: string; optionText: string; score: number}
export interface RiskAttempt {
  attemptId: string
  quizVersion: string
  score: number
  level: string
  levelLabel: string
  answers: RiskAnswerView[]
  createdAt: string
}
export interface RiskQuizView {
  version: string
  title: string
  disclaimer: string
  maxRawScore: number
  questions: RiskQuestion[]
  scoring: RiskBand[]
  latest: RiskAttempt | null
  history: RiskAttempt[]
}
export const getRiskQuiz = () => request<RiskQuizView>('/users/me/risk-quiz')
export const submitRiskQuiz = (quizVersion: string, answers: RiskAnswerInput[]) =>
  request<RiskAttempt>('/users/me/risk-quiz/attempts', 'POST', {quizVersion, answers})

export interface QuizChoice {id: string; text: string}
export interface KnowledgeQuestion {id: string; articleId: string; stem: string; options: QuizChoice[]}
export interface KnowledgeAnswerInput {questionId: string; optionId: string}
export interface KnowledgeAttemptAnswer {
  questionId: string
  articleId: string
  stem: string
  selectedOptionId: string
  selectedText: string
  correctOptionId: string
  correctText: string
  correct: boolean
  explanation: string
}
export interface KnowledgeAttempt {
  attemptId: string
  quizVersion: string
  total: number
  correctCount: number
  scorePercent: string
  allCorrect: boolean
  answers: KnowledgeAttemptAnswer[]
  createdAt: string
}
export interface KnowledgeQuizView {
  version: string
  title: string
  notice: string
  total: number
  questions: KnowledgeQuestion[]
  history: KnowledgeAttempt[]
}
export const getKnowledgeQuiz = () => request<KnowledgeQuizView>('/users/me/quiz')
export const submitKnowledgeQuiz = (quizVersion: string, answers: KnowledgeAnswerInput[]) =>
  request<KnowledgeAttempt>('/users/me/quiz-attempts', 'POST', {quizVersion, answers})
