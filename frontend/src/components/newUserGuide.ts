export const GUIDE_DISMISSED = '1'
export const GUIDE_RESTORE_EVENT = 'aistock:new-user-guide:restore'

export function guideKey(userId: string) {
  return `aistock:new-user-guide:v1:${userId}`
}

export function guideVisible(userId: string) {
  if (!userId) return false
  try {
    return localStorage.getItem(guideKey(userId)) !== GUIDE_DISMISSED
  } catch {
    return true
  }
}

export function dismissGuide(userId: string) {
  if (!userId) return
  try {
    localStorage.setItem(guideKey(userId), GUIDE_DISMISSED)
  } catch {
    /* 当前页面仍关闭；存储不可用时下次访问会再次提示 */
  }
}

export function restoreGuide(userId: string) {
  if (!userId) return
  try {
    localStorage.removeItem(guideKey(userId))
  } catch {
    /* 存储不可用时仍通知当前页面重新显示 */
  }
  if (typeof window !== 'undefined') {
    window.dispatchEvent(new CustomEvent<string>(GUIDE_RESTORE_EVENT, { detail: userId }))
  }
}

export function recentAnalysisPath(userId: string) {
  if (!userId) return ''
  try {
    const parsed = JSON.parse(sessionStorage.getItem('stock:reading:' + userId) || '[]')
    if (!Array.isArray(parsed)) return ''
    const path = parsed.find((item: unknown): item is string => typeof item === 'string' && /^\/market\/(SH|SZ|HK)\d{5,6}$/.test(item))
    return path || ''
  } catch {
    return ''
  }
}
