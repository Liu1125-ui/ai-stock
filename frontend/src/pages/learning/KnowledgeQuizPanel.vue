<script setup lang="ts">
import {computed, reactive, ref, watch} from 'vue'
import {getKnowledgeQuiz, submitKnowledgeQuiz, type KnowledgeAttempt, type KnowledgeQuizView} from '../../api/learning'
import {quizVersionLabel} from '../../components/versionLabel'
import {useAuthStore} from '../../stores/auth'
import {formatAttemptTime, trimPercent} from './learningCenter'

const auth = useAuthStore()
const owner = computed(() => auth.profile?.userId || '')
const view = ref<KnowledgeQuizView | null>(null)
const loading = ref(false)
const error = ref('')
const answers = reactive<Record<string, string>>({})
const submitting = ref(false)
const submitError = ref('')
const review = ref<KnowledgeAttempt | null>(null)
let generation = 0

function clearAnswers() {
  Object.keys(answers).forEach(key => delete answers[key])
}

async function load() {
  const current = ++generation
  review.value = null
  submitError.value = ''
  if (!owner.value) { view.value = null; loading.value = false; return }
  loading.value = true
  error.value = ''
  try {
    const data = await getKnowledgeQuiz()
    if (current !== generation) return
    view.value = data
    clearAnswers()
  } catch (cause) {
    if (current !== generation) return
    error.value = (cause as Error).message || '知识测验读取失败，请稍后重试'
  } finally {
    if (current === generation) loading.value = false
  }
}

watch(owner, () => { view.value = null; clearAnswers(); void load() }, {immediate: true})

const questions = computed(() => view.value?.questions || [])
const history = computed(() => view.value?.history || [])

async function submit() {
  if (submitting.value || !view.value) return
  const missing = questions.value.filter(question => !answers[question.id]).length
  if (missing > 0) {
    submitError.value = `还有 ${missing} 题未作答，请完成全部题目后再提交`
    return
  }
  submitting.value = true
  submitError.value = ''
  const current = generation
  try {
    const attempt = await submitKnowledgeQuiz(view.value.version, questions.value.map(question => ({questionId: question.id, optionId: answers[question.id]!})))
    if (current !== generation || !view.value) return
    view.value = {...view.value, history: [attempt, ...view.value.history]}
    review.value = attempt
  } catch (cause) {
    if (current === generation) submitError.value = (cause as Error).message || '提交失败，作答已保留，请稍后重试'
  } finally {
    if (current === generation) submitting.value = false
  }
}

function openReview(attempt: KnowledgeAttempt) {
  review.value = attempt
}
</script>

<template>
  <section id="knowledge-quiz" class="learn-section" data-test="knowledge-quiz-panel" aria-labelledby="knowledge-quiz-heading">
    <div class="section-head">
      <div>
        <h2 id="knowledge-quiz-heading">知识测验</h2>
        <p class="section-hint">{{ view?.notice || '题目关联学习条目，提交后评分并展示解析；历史成绩保留题库版本。' }}</p>
      </div>
      <span v-if="view" class="tag" data-test="quiz-version" :title="view.version">题库版本：{{ quizVersionLabel(view.version) }}</span>
    </div>
    <p v-if="loading && !view" role="status">正在读取知识测验…</p>
    <div v-else-if="error && !view" class="load-error">
      <p role="alert">{{ error }}</p>
      <button type="button" data-test="quiz-retry" @click="load">重新读取</button>
    </div>
    <template v-else-if="view">
      <form class="quiz-form" @submit.prevent="submit">
        <fieldset v-for="(question, index) in view.questions" :key="question.id" class="question" :disabled="submitting">
          <legend>{{ index + 1 }}. {{ question.stem }}</legend>
          <label v-for="option in question.options" :key="option.id" class="option-row">
            <input v-model="answers[question.id]" type="radio" :name="'quiz-'+question.id" :value="option.id" />
            <span>{{ option.text }}</span>
          </label>
        </fieldset>
        <p v-if="submitError" class="inline-error" role="alert" data-test="quiz-submit-error">{{ submitError }}</p>
        <button type="submit" class="primary" data-test="quiz-submit" :disabled="submitting">{{ submitting ? '正在评分…' : '提交答卷' }}</button>
      </form>

      <section v-if="review" class="review" data-test="quiz-result" aria-live="polite">
        <h3>{{ review.quizVersion === view.version ? '本次成绩与解析' : '历史成绩复查' }} · <span :title="review.quizVersion">{{ quizVersionLabel(review.quizVersion) }}</span></h3>
        <p class="score-line">
          答对 <strong>{{ review.correctCount }} / {{ review.total }}</strong> · 得分
          <strong data-test="quiz-score">{{ trimPercent(review.scorePercent) }}%</strong>
          <span v-if="review.allCorrect" class="badge">全部正确</span>
        </p>
        <div data-test="quiz-review" class="review-list">
          <article v-for="answer in review.answers" :key="answer.questionId" class="review-item" :class="{wrong: !answer.correct}" :data-test="'quiz-review-'+answer.questionId">
            <h4>{{ answer.stem }}</h4>
            <p>你的选择：{{ answer.selectedText }} <span v-if="answer.correct" class="right-text">（正确）</span><span v-else class="wrong-text" data-test="wrong-answer">（错误）</span></p>
            <p v-if="!answer.correct">正确答案：{{ answer.correctText }}</p>
            <p class="explanation">解析：{{ answer.explanation }}</p>
            <router-link :to="{path: '/learn', query: {article: answer.articleId}}" data-test="quiz-article-link">回看知识条目</router-link>
          </article>
        </div>
      </section>

      <section class="history" data-test="quiz-history" aria-label="本人历史成绩">
        <h3>历史成绩</h3>
        <p v-if="!history.length" class="empty">暂无历史成绩。</p>
        <div v-else class="table-wrap">
          <table>
            <thead><tr><th scope="col">时间</th><th scope="col">题库版本</th><th scope="col">答对</th><th scope="col">得分</th><th scope="col">复查</th></tr></thead>
            <tbody>
              <tr v-for="attempt in history" :key="attempt.attemptId">
                <td>{{ formatAttemptTime(attempt.createdAt) }}</td>
                <td :title="attempt.quizVersion">{{ quizVersionLabel(attempt.quizVersion) }}</td>
                <td>{{ attempt.correctCount }} / {{ attempt.total }}</td>
                <td>{{ trimPercent(attempt.scorePercent) }}%</td>
                <td><button type="button" class="ghost" :data-test="'quiz-history-review-'+attempt.attemptId" @click="openReview(attempt)">复查解析</button></td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </template>
  </section>
</template>

<style scoped>
.learn-section{border:1px solid var(--border);border-radius:16px;background:var(--surface);padding:22px;min-width:0}
.section-head{display:flex;justify-content:space-between;align-items:flex-start;gap:10px;flex-wrap:wrap;margin-bottom:12px}
h2{font-size:21px;margin:0 0 6px}
h3{font-size:16px;margin:0 0 8px}
h4{font-size:15px;margin:0 0 6px;overflow-wrap:anywhere}
.section-hint{font-size:14px;color:var(--muted);line-height:1.6;margin:0;overflow-wrap:anywhere}
.tag{display:inline-block;font-size:12px;padding:2px 8px;border-radius:999px;background:var(--canvas);color:var(--muted);white-space:nowrap}
.question{border:1px solid var(--border);border-radius:10px;padding:12px 14px;margin:0 0 10px;min-width:0}
.question legend{font-weight:600;font-size:14px;padding:0 4px;line-height:1.5;overflow-wrap:anywhere}
.option-row{display:flex;gap:8px;align-items:flex-start;padding:7px 4px;font-size:14px;line-height:1.5;cursor:pointer;min-width:0}
.option-row input{margin-top:3px;flex:none;width:16px;height:16px;accent-color:var(--accent)}
.option-row span{min-width:0;overflow-wrap:anywhere}
button{font:inherit;min-height:44px;padding:8px 14px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:var(--ink);cursor:pointer}
button.primary{background:var(--action-bg,var(--accent));border-color:transparent;color:#fff;font-weight:600}
button.ghost{color:var(--accent);min-height:36px;padding:4px 10px}
button:disabled{opacity:.6;cursor:default}
button:focus-visible,input:focus-visible,a:focus-visible{outline:3px solid var(--accent);outline-offset:2px}
.review{border:1px solid var(--border);border-radius:10px;padding:14px;margin-top:16px;background:var(--canvas);min-width:0}
.score-line{margin:0 0 10px;overflow-wrap:anywhere}
.badge{display:inline-block;font-size:12px;padding:2px 8px;border-radius:999px;background:color-mix(in srgb,var(--accent) 12%,var(--surface));color:var(--accent);margin-left:6px}
.review-item{border-top:1px solid var(--border);padding:10px 0;min-width:0}
.review-item.wrong{border-left:3px solid #d97706;padding-left:10px}
.review-item p{margin:4px 0;font-size:14px;line-height:1.6;overflow-wrap:anywhere}
.right-text{color:#157a4c}
.wrong-text{color:#b42318;font-weight:600}
.explanation{color:var(--muted)}
.review-item a{display:inline-flex;min-height:40px;align-items:center;font-size:14px}
.empty{font-size:13px;color:var(--muted);margin:6px 0 0}
.history{margin-top:16px}
.table-wrap{overflow-x:auto;max-width:100%}
table{border-collapse:collapse;width:100%;font-size:14px}
th,td{border-top:1px solid var(--border);padding:8px 10px;text-align:left;overflow-wrap:anywhere}
.load-error p,.inline-error{color:#b42318;font-size:14px;margin:0 0 8px;overflow-wrap:anywhere}
@media(max-width:620px){.learn-section{padding:14px}.option-row{padding:8px 2px}}
</style>
