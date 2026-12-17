import type {LearningArticle} from '../../api/learning'

export interface ArticleFilterOptions {
  query?: string
  category?: string
  favoritesOnly?: boolean
  favoriteIds?: string[]
}

export function filterArticles(articles: LearningArticle[], options: ArticleFilterOptions = {}): LearningArticle[] {
  const terms = (options.query || '').trim().toLowerCase().split(/\s+/).filter(Boolean)
  const favorites = new Set(options.favoriteIds || [])
  return articles.filter(article => {
    if (options.category && options.category !== 'ALL' && article.category !== options.category) return false
    if (options.favoritesOnly && !favorites.has(article.id)) return false
    if (!terms.length) return true
    const text = [
      article.title,
      article.summary,
      ...article.keywords,
      ...article.sections.flatMap(section => [section.heading, section.text]),
    ].join(' ').toLowerCase()
    return terms.every(term => text.includes(term))
  })
}

/** Only same-site absolute paths are accepted for "返回原位置" to prevent open redirects. */
export function resolveReturnPath(from: unknown): string | null {
  if (typeof from !== 'string') return null
  if (!from.startsWith('/') || from.startsWith('//')) return null
  if (from.length > 2000 || /[\u0000-\u001f]/.test(from)) return null
  return from
}

/** Trims server-provided decimal percent strings without floating point arithmetic. */
export function trimPercent(value: string): string {
  if (!/^-?\d+(?:\.\d+)?$/.test(value)) return value
  if (!value.includes('.')) return value
  return value.replace(/0+$/, '').replace(/\.$/, '')
}

export function formatAttemptTime(value: string): string {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return new Intl.DateTimeFormat('zh-CN', {
    timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hour12: false,
  }).format(date).replace(/\//g, '-')
}

export function categoryLabel(categories: {id: string; label: string}[], id: string): string {
  return categories.find(category => category.id === id)?.label || '其他'
}
