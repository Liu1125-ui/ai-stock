import {defineStore} from 'pinia'
import {ref} from 'vue'
import {
  getPreferences,
  resetPreferences,
  savePreferences,
  skipPreferenceOnboarding,
  type ExplanationStyle,
  type HomeMode,
  type PreferenceView,
} from '../api/learning'

export const usePreferencesStore = defineStore('preferences', () => {
  const value = ref<PreferenceView | null>(null)
  const loading = ref(false)
  const error = ref('')
  const owner = ref('')
  let generation = 0
  let pending: Promise<PreferenceView | null> | null = null
  let pendingOwner = ''

  function forget() {
    generation++
    owner.value = ''
    value.value = null
    error.value = ''
    loading.value = false
    pending = null
    pendingOwner = ''
  }

  async function ensure(userId: string, force = false): Promise<PreferenceView | null> {
    if (!userId) { forget(); return null }
    if (owner.value !== userId) {
      forget()
      owner.value = userId
    }
    if (!force && value.value) return value.value
    if (!force && pending && pendingOwner === userId) return pending
    const current = ++generation
    const requestedOwner = userId
    loading.value = true
    error.value = ''
    const request = getPreferences().then(view => {
      if (current !== generation || owner.value !== requestedOwner) return value.value
      value.value = view
      return view
    }).catch((cause: unknown) => {
      if (current === generation) error.value = (cause as Error).message || '偏好读取失败，请稍后重试'
      throw cause
    }).finally(() => {
      if (current === generation) loading.value = false
      if (pending === request) { pending = null; pendingOwner = '' }
    })
    pending = request
    pendingOwner = requestedOwner
    return request
  }

  async function save(homeMode: HomeMode, explanationStyle: ExplanationStyle, userId?: string): Promise<PreferenceView> {
    const activeOwner = userId || owner.value
    const view = await savePreferences({homeMode, explanationStyle, revision: value.value?.revision ?? 0})
    if (!owner.value && activeOwner) owner.value = activeOwner
    if (!owner.value || owner.value === activeOwner) {
      value.value = view
      error.value = ''
    }
    return view
  }

  async function skip(userId?: string): Promise<PreferenceView> {
    const activeOwner = userId || owner.value
    const view = await skipPreferenceOnboarding()
    if (!owner.value && activeOwner) owner.value = activeOwner
    if (!owner.value || owner.value === activeOwner) {
      value.value = view
      error.value = ''
    }
    return view
  }

  async function reset(userId?: string): Promise<PreferenceView> {
    const activeOwner = userId || owner.value
    const view = await resetPreferences(value.value?.revision ?? 0)
    if (!owner.value && activeOwner) owner.value = activeOwner
    if (!owner.value || owner.value === activeOwner) {
      value.value = view
      error.value = ''
    }
    return view
  }

  return {value, loading, error, owner, ensure, save, skip, reset, forget}
})
