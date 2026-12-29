<script setup lang="ts">
import {computed, nextTick, ref, watch} from 'vue'
import {useRouter} from 'vue-router'
import {getLearning, setLearningFavorite, type LearningArticle, type LearningView} from '../../api/learning'
import {useAuthStore} from '../../stores/auth'
import {categoryLabel, filterArticles, resolveReturnPath} from './learningCenter'

const props = withDefaults(defineProps<{article?: string; from?: string; refreshKey?: number}>(), {refreshKey: 0})
const auth = useAuthStore()
const router = useRouter()
const owner = computed(() => auth.profile?.userId || '')
const view = ref<LearningView | null>(null)
const loading = ref(false)
const error = ref('')
const actionError = ref('')
const selectedId = ref<string | null>(props.article || null)
const detailHeading = ref<HTMLElement | null>(null)
function focusArticleDetail() {
  if (!selected.value) return
  void nextTick(() => {
    const el = detailHeading.value
    if (!el) return
    el.scrollIntoView?.({block: 'start'})
    el.focus?.({preventScroll: true})
  })
}
const query = ref('')
const category = ref('ALL')
const favoritesOnly = ref(false)
const favoriteBusy = ref('')
let generation = 0

async function load() {
  const current = ++generation
  if (!owner.value) { view.value = null; loading.value = false; return }
  loading.value = true
  error.value = ''
  actionError.value = ''
  try {
    const result = await getLearning()
    if (current !== generation) return
    view.value = result
  } catch (cause) {
    if (current !== generation) return
    error.value = (cause as Error).message || '学习内容读取失败，请稍后重试'
  } finally {
    if (current === generation) loading.value = false
  }
}

watch(owner, () => {
  view.value = null
  selectedId.value = props.article || null
  actionError.value = ''
  void load()
}, {immediate: true})
watch(() => props.refreshKey, () => { void load() })
watch(() => props.article, value => {
  if (value) {
    selectedId.value = value
    focusArticleDetail()
  }
})
watch(() => [view.value, selectedId.value], ([loaded, id]) => {
  if (loaded && id && props.article === id) focusArticleDetail()
})

const articles = computed(() => view.value?.articles || [])
const favoriteIds = computed(() => view.value?.favoriteIds || [])
const filtered = computed(() => filterArticles(articles.value, {
  query: query.value, category: category.value, favoritesOnly: favoritesOnly.value, favoriteIds: favoriteIds.value,
}))
const selected = computed(() => articles.value.find(article => article.id === selectedId.value) || null)
const returnPath = computed(() => resolveReturnPath(props.from))
const recommended = computed(() => (view.value?.recommendedIds || [])
  .map(id => articles.value.find(article => article.id === id))
  .filter((article): article is LearningArticle => !!article))

function label(categoryId: string) {
  return categoryLabel(view.value?.categories || [], categoryId)
}
function choose(article: LearningArticle) {
  selectedId.value = article.id
}
async function toggleFavorite(articleId: string) {
  if (favoriteBusy.value || !view.value) return
  const turn = generation
  const next = !view.value.favoriteIds.includes(articleId)
  favoriteBusy.value = articleId
  actionError.value = ''
  try {
    const result = await setLearningFavorite(articleId, next)
    if (turn === generation && view.value && !error.value) {
      view.value = {...view.value, favoriteIds: result.favoriteIds}
    }
  } catch (cause) {
    if (turn === generation) actionError.value = (cause as Error).message || '收藏操作失败，请稍后重试'
  } finally {
    if (turn === generation) favoriteBusy.value = ''
  }
}
function returnOrigin() {
  if (returnPath.value) void router.push(returnPath.value)
}
</script>

<template>
  <section id="learning-catalog" class="learn-section" data-test="learning-catalog-panel" aria-labelledby="learning-catalog-heading">
    <div class="section-head">
      <div>
        <h2 id="learning-catalog-heading">学习条目</h2>
        <p class="section-hint">把指标、行情、模拟规则与预测口径整理成可搜索条目；收藏按账号保存。内容只用于学习与规则理解，不构成投资建议。</p>
      </div>
      <span v-if="view" class="count" data-test="learning-count">{{ filtered.length }} / {{ articles.length }} 条</span>
    </div>

    <div class="filters">
      <label for="learning-search">搜索条目</label>
      <input id="learning-search" v-model="query" type="search" data-test="learning-search" placeholder="例如 MACD、T+1、缺价、回撤" autocomplete="off" />
      <label for="learning-category">分类</label>
      <select id="learning-category" v-model="category" data-test="learning-category">
        <option value="ALL">全部分类</option>
        <option v-for="item in (view?.categories || [])" :key="item.id" :value="item.id">{{ item.label }}</option>
      </select>
      <label class="check"><input v-model="favoritesOnly" type="checkbox" data-test="learning-only-favorites" /> 只看收藏</label>
    </div>

    <p v-if="loading && !view" role="status">正在读取学习内容…</p>
    <div v-else-if="error && !view" class="load-error">
      <p role="alert">{{ error }}</p>
      <button type="button" data-test="learning-retry" @click="load">重新读取</button>
    </div>
    <template v-else-if="view">
      <p v-if="error" class="inline-error" role="alert">{{ error }}</p>
      <section v-if="recommended.length" class="recommended" data-test="learning-recommendation" aria-labelledby="learning-recommendation-heading">
        <h3 id="learning-recommendation-heading">推荐学习</h3>
        <p>{{ view.recommendationBasis }}</p>
        <div class="chips">
          <button v-for="article in recommended" :key="article.id" type="button" class="chip" :data-test="'recommended-'+article.id" @click="choose(article)">
            {{ article.title }}
          </button>
        </div>
      </section>

      <p v-if="actionError" class="inline-error" role="alert" data-test="favorite-error">{{ actionError }}</p>

      <div v-if="filtered.length" class="article-list">
        <article v-for="article in filtered" :key="article.id" class="article-card" :class="{chosen: selectedId === article.id}" :data-test="'article-card-'+article.id">
          <div class="article-top">
            <span class="tag">{{ label(article.category) }}</span>
            <span v-if="view.recommendedIds.includes(article.id)" class="recommend-tag">推荐</span>
          </div>
          <button type="button" class="title-button" @click="choose(article)">{{ article.title }}</button>
          <p class="summary">{{ article.summary }}</p>
          <p class="keywords">{{ article.keywords.join(' · ') }}</p>
          <div class="card-actions">
            <button type="button" class="ghost" @click="choose(article)">阅读条目</button>
            <button type="button" class="ghost" :data-test="'favorite-'+article.id" :aria-pressed="favoriteIds.includes(article.id)" :disabled="favoriteBusy === article.id" @click="toggleFavorite(article.id)">
              {{ favoriteIds.includes(article.id) ? '已收藏' : '收藏' }}
            </button>
          </div>
        </article>
      </div>
      <p v-else class="empty" data-test="learning-empty">没有找到匹配的学习条目，可尝试更换关键词或取消筛选。</p>

      <section v-if="selected" class="article-detail" data-test="article-detail" aria-labelledby="article-detail-heading">
        <div class="detail-head">
          <div>
            <span class="tag">{{ label(selected.category) }}</span>
            <h3 id="article-detail-heading" ref="detailHeading" tabindex="-1">{{ selected.title }}</h3>
          </div>
          <div class="detail-actions">
            <button v-if="returnPath" type="button" class="primary" data-test="return-origin" @click="returnOrigin">返回原位置</button>
            <button type="button" class="ghost" :data-test="'favorite-detail-'+selected.id" :aria-pressed="favoriteIds.includes(selected.id)" :disabled="favoriteBusy === selected.id" @click="toggleFavorite(selected.id)">
              {{ favoriteIds.includes(selected.id) ? '已收藏' : '收藏' }}
            </button>
          </div>
        </div>
        <p class="detail-summary">{{ selected.summary }}</p>
        <div v-for="section in selected.sections" :key="section.heading" class="detail-block">
          <h4>{{ section.heading }}</h4>
          <p>{{ section.text }}</p>
        </div>
        <p class="keywords">关键词：{{ selected.keywords.join('、') }}</p>
      </section>
      <p v-else-if="selectedId" class="empty" data-test="article-not-found">未找到该学习条目，可能链接已过期；可在上方搜索或浏览全部条目。</p>
    </template>
  </section>
</template>

<style scoped>
.learn-section{border:1px solid var(--border);border-radius:16px;background:var(--surface);padding:22px;min-width:0}
.section-head{display:flex;justify-content:space-between;gap:12px;align-items:flex-start;flex-wrap:wrap;margin-bottom:12px}
h2{font-size:21px;margin:0 0 6px}
.section-hint{font-size:14px;color:var(--muted);line-height:1.6;margin:0;overflow-wrap:anywhere}
.count{font-size:13px;color:var(--muted);white-space:nowrap}
.filters{display:flex;align-items:center;gap:8px 10px;flex-wrap:wrap;margin-bottom:14px}
.filters label{font-size:14px;font-weight:600}
.filters input[type="search"],.filters select{min-height:44px;border:1px solid var(--border);border-radius:8px;padding:6px 10px;font:inherit;background:var(--surface);color:var(--ink);min-width:0}
.filters input[type="search"]{flex:1 1 220px}
.filters .check{display:inline-flex;align-items:center;gap:6px;min-height:44px;font-weight:400}
.recommended{border:1px solid var(--border);border-radius:10px;padding:12px 14px;margin-bottom:14px;background:var(--canvas);min-width:0}
.recommended h3{font-size:16px;margin:0 0 4px}
.recommended p{font-size:13px;color:var(--muted);margin:0 0 8px;line-height:1.6;overflow-wrap:anywhere}
.chips{display:flex;flex-wrap:wrap;gap:8px}
.chip{font:inherit;font-size:14px;min-height:40px;padding:6px 12px;border:1px solid var(--border);border-radius:999px;background:var(--surface);color:var(--accent);cursor:pointer;max-width:100%;overflow-wrap:anywhere;text-align:left}
.article-list{display:grid;grid-template-columns:repeat(auto-fill,minmax(240px,1fr));gap:12px}
.article-card{border:1px solid var(--border);border-radius:10px;padding:14px;min-width:0;display:flex;flex-direction:column;gap:6px}
.article-card.chosen{border-color:var(--accent);background:color-mix(in srgb,var(--accent) 5%,var(--surface))}
.article-top{display:flex;gap:6px;flex-wrap:wrap}
.tag{display:inline-block;font-size:12px;padding:2px 8px;border-radius:999px;background:var(--canvas);color:var(--muted)}
.recommend-tag{display:inline-block;font-size:12px;padding:2px 8px;border-radius:999px;background:color-mix(in srgb,var(--accent) 12%,var(--surface));color:var(--accent)}
.title-button{font:inherit;font-weight:700;font-size:16px;text-align:left;padding:2px 0;border:0;background:transparent;color:var(--ink);cursor:pointer;line-height:1.4;overflow-wrap:anywhere}
.summary{font-size:14px;line-height:1.6;margin:0;color:var(--ink);overflow-wrap:anywhere}
.keywords{font-size:12px;color:var(--muted);margin:0;overflow-wrap:anywhere}
.card-actions,.detail-actions{display:flex;gap:8px;flex-wrap:wrap;margin-top:auto}
button{font:inherit;min-height:40px;padding:6px 12px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:var(--ink);cursor:pointer}
button.primary{background:var(--action-bg,var(--accent));border-color:transparent;color:#fff;font-weight:600}
button.ghost{color:var(--accent)}
button:disabled{opacity:.6;cursor:default}
button:focus-visible,input:focus-visible,select:focus-visible{outline:3px solid var(--accent);outline-offset:2px}
.article-detail{border:1px solid var(--border);border-radius:12px;padding:16px;margin-top:16px;background:var(--canvas);min-width:0;scroll-margin-top:84px}
#article-detail-heading{scroll-margin-top:88px;outline-offset:4px}
.detail-head{display:flex;justify-content:space-between;gap:10px;flex-wrap:wrap;align-items:flex-start}
.detail-head h3{font-size:19px;margin:6px 0 0;overflow-wrap:anywhere}
.detail-actions{margin-top:0}
.detail-summary{line-height:1.7;margin:10px 0;overflow-wrap:anywhere}
.detail-block{margin-top:10px}
.detail-block h4{font-size:15px;margin:0 0 4px}
.detail-block p{line-height:1.7;margin:0;color:var(--muted);overflow-wrap:anywhere;font-size:14px}
.empty{color:var(--muted);font-size:14px;margin:10px 0 0}
.load-error p,.inline-error{color:#b42318;font-size:14px;margin:0 0 8px;overflow-wrap:anywhere}
@media(max-width:620px){.learn-section{padding:14px}.filters{align-items:stretch;flex-direction:column}.filters input[type="search"],.filters select{width:100%}.article-list{grid-template-columns:1fr}}
</style>
