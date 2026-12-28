<script setup lang="ts">
import {computed, reactive, ref, watch} from 'vue'
import {getRiskQuiz, submitRiskQuiz, type RiskAttempt, type RiskQuizView} from '../../api/learning'
import {quizVersionLabel} from '../../components/versionLabel'
import {useAuthStore} from '../../stores/auth'
import {formatAttemptTime} from './learningCenter'

const emit = defineEmits<{updated: []}>()
const auth = useAuthStore()
const owner = computed(() => auth.profile?.userId || '')
const view = ref<RiskQuizView | null>(null)
const loading = ref(false)
const error = ref('')
const answers = reactive<Record<string, string>>({})
const submitting = ref(false)
const submitError = ref('')
const result = ref<RiskAttempt | null>(null)
let generation = 0

function clearAnswers() {
  Object.keys(answers).forEach(key => delete answers[key])
}

async function load() {
  const current = ++generation
  result.value = null
  submitError.value = ''
  if (!owner.value) { view.value = null; loading.value = false; return }
  loading.value = true
  error.value = ''
  try {
    const data = await getRiskQuiz()
    if (current !== generation) return
    view.value = data
    clearAnswers()
  } catch (cause) {
    if (current !== generation) return
    error.value = (cause as Error).message || '风险自测读取失败，请稍后重试'
  } finally {
    if (current === generation) loading.value = false
  }
}

watch(owner, () => { view.value = null; clearAnswers(); void load() }, {immediate: true})

const questions = computed(() => view.value?.questions || [])
const history = computed(() => view.value?.history || [])
const latest = computed(() => result.value || view.value?.latest || null)
const advice = computed(() => view.value?.scoring.find(band => band.level === latest.value?.level)?.summary || '')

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
    const attempt = await submitRiskQuiz(view.value.version, questions.value.map(question => ({questionId: question.id, optionId: answers[question.id]!})))
    if (current !== generation || !view.value) return
    result.value = attempt
    view.value = {...view.value, latest: attempt, history: [attempt, ...view.value.history]}
    emit('updated')
  } catch (cause) {
    if (current === generation) submitError.value = (cause as Error).message || '提交失败，作答已保留，请稍后重试'
  } finally {
    if (current === generation) submitting.value = false
  }
}
</script>

<template>
  <section id="risk-quiz-section" class="learn-section" data-test="risk-quiz-panel" aria-labelledby="risk-quiz-heading">
    <h2 id="risk-quiz-heading">风险自测</h2>
    <p class="section-hint">用于了解自己的学习起点并调整推荐阅读顺序，不构成风险测评、投资建议或产品适当性判断。</p>
    <p v-if="loading && !view" role="status">正在读取风险自测…</p>
    <div v-else-if="error && !view" class="load-error">
      <p role="alert">{{ error }}</p>
      <button type="button" data-test="risk-retry" @click="load">重新读取</button>
    </div>
    <template v-else-if="view">
      <div class="meta">
        <span class="tag" data-test="risk-version" :title="view.version">问卷版本：{{ quizVersionLabel(view.version) }}</span>
        <span class="tag">原始分上限 {{ view.maxRawScore }} 分，折算为 0–100 标准分</span>
      </div>
      <p class="disclaimer" data-test="risk-disclaimer">{{ view.disclaimer }}</p>
      <section class="scoring" data-test="risk-scoring" aria-label="评分说明">
        <h3>评分说明</h3>
        <ul>
          <li v-for="band in view.scoring" :key="band.level"><strong>{{ band.minScore }}–{{ band.maxScore }} 分 · {{ band.label }}</strong>：{{ band.summary }}</li>
        </ul>
      </section>

      <form class="quiz-form" @submit.prevent="submit">
        <fieldset v-for="(question, index) in view.questions" :key="question.id" class="question" :disabled="submitting">
          <legend>{{ index + 1 }}. {{ question.text }}</legend>
          <label v-for="option in question.options" :key="option.id" class="option-row">
            <input v-model="answers[question.id]" type="radio" :name="'risk-'+question.id" :value="option.id" />
            <span>{{ option.text }} <small>（{{ option.score }} 分）</small></span>
          </label>
        </fieldset>
        <p v-if="submitError" class="inline-error" role="alert" data-test="risk-submit-error">{{ submitError }}</p>
        <button type="submit" class="primary" data-test="risk-submit" :disabled="submitting">{{ submitting ? '正在评分…' : '提交自测' }}</button>
      </form>

      <section v-if="latest" class="result" data-test="risk-result" aria-live="polite">
        <h3>最近一次结果</h3>
        <p><strong data-test="risk-score">{{ latest.score }} 分</strong> · <span data-test="risk-level">{{ latest.levelLabel }}</span> · <span :title="latest.quizVersion">{{ quizVersionLabel(latest.quizVersion) }}</span> · {{ formatAttemptTime(latest.createdAt) }}</p>
        <p v-if="advice">{{ advice }}</p>
        <p class="note">结果仅用于调整学习内容推荐，不代替正式风险评估。</p>
      </section>

      <section class="history" data-test="risk-history" aria-label="本人风险自测历史">
        <h3>本人历史</h3>
        <p v-if="!history.length" class="empty">暂无历史自测记录。</p>
        <div v-else class="table-wrap">
          <table>
            <thead><tr><th scope="col">时间</th><th scope="col">问卷版本</th><th scope="col">得分</th><th scope="col">等级</th></tr></thead>
            <tbody>
              <tr v-for="attempt in history" :key="attempt.attemptId">
                <td>{{ formatAttemptTime(attempt.createdAt) }}</td>
                <td :title="attempt.quizVersion">{{ quizVersionLabel(attempt.quizVersion) }}</td>
                <td>{{ attempt.score }}</td>
                <td>{{ attempt.levelLabel }}</td>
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
h2{font-size:21px;margin:0 0 6px}
h3{font-size:16px;margin:0 0 8px}
.section-hint{font-size:14px;color:var(--muted);line-height:1.6;margin:0 0 12px;overflow-wrap:anywhere}
.meta{display:flex;gap:8px;flex-wrap:wrap;margin-bottom:8px}
.tag{display:inline-block;font-size:12px;padding:2px 8px;border-radius:999px;background:var(--canvas);color:var(--muted)}
.disclaimer{font-size:13px;color:var(--muted);line-height:1.6;margin:0 0 12px;overflow-wrap:anywhere}
.scoring{border:1px solid var(--border);border-radius:10px;padding:12px 14px;background:var(--canvas);margin-bottom:14px}
.scoring ul{margin:0;padding-inline-start:20px}
.scoring li{line-height:1.7;font-size:14px;overflow-wrap:anywhere}
.question{border:1px solid var(--border);border-radius:10px;padding:12px 14px;margin:0 0 10px;min-width:0}
.question legend{font-weight:600;font-size:14px;padding:0 4px;line-height:1.5;overflow-wrap:anywhere}
.option-row{display:flex;gap:8px;align-items:flex-start;padding:7px 4px;font-size:14px;line-height:1.5;cursor:pointer;min-width:0}
.option-row input{margin-top:3px;flex:none;width:16px;height:16px;accent-color:var(--accent)}
.option-row span{min-width:0;overflow-wrap:anywhere}
.option-row small{color:var(--muted)}
button{font:inherit;min-height:44px;padding:8px 14px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:var(--ink);cursor:pointer}
button.primary{background:var(--action-bg,var(--accent));border-color:transparent;color:#fff;font-weight:600}
button:disabled{opacity:.6;cursor:default}
button:focus-visible,input:focus-visible{outline:3px solid var(--accent);outline-offset:2px}
.result{border:1px solid var(--border);border-radius:10px;padding:12px 14px;margin-top:16px;background:var(--canvas);min-width:0}
.result p{margin:4px 0;line-height:1.6;overflow-wrap:anywhere}
.note,.empty{font-size:13px;color:var(--muted);margin:6px 0 0}
.history{margin-top:16px}
.table-wrap{overflow-x:auto;max-width:100%}
table{border-collapse:collapse;width:100%;font-size:14px}
th,td{border-top:1px solid var(--border);padding:8px 10px;text-align:left;overflow-wrap:anywhere}
.load-error p,.inline-error{color:#b42318;font-size:14px;margin:0 0 8px;overflow-wrap:anywhere}
@media(max-width:620px){.learn-section{padding:14px}.option-row{padding:8px 2px}}
</style>
