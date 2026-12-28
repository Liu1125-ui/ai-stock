import { defineStore } from 'pinia'
import { ref } from 'vue'
import {
  getInvestmentPreferences,
  resetInvestmentPreferences,
  saveInvestmentPreferences,
  skipInvestmentPreferenceOnboarding,
  type InvestmentPreferenceInput,
  type InvestmentPreferenceView,
  type StyleTemplateCode,
} from '../api/investmentPreferences'

export const useInvestmentPreferencesStore = defineStore('investmentPreferences', () => {
  const value = ref<InvestmentPreferenceView | null>(null)
  const loading = ref(false)
  const error = ref('')
  const owner = ref('')
  let generation = 0
  let pending: Promise<InvestmentPreferenceView | null> | null = null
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

  async function ensure(userId: string, force = false): Promise<InvestmentPreferenceView | null> {
    if (!userId) {
      forget()
      return null
    }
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
    const request = getInvestmentPreferences().then(view => {
      if (current !== generation || owner.value !== requestedOwner) return value.value
      value.value = view
      return view
    }).catch((cause: unknown) => {
      if (current === generation) {
        error.value = (cause as Error).message || '投资偏好读取失败，请稍后重试'
      }
      throw cause
    }).finally(() => {
      if (current === generation) loading.value = false
      if (pending === request) {
        pending = null
        pendingOwner = ''
      }
    })
    pending = request
    pendingOwner = requestedOwner
    return request
  }

  async function save(input: InvestmentPreferenceInput, userId?: string): Promise<InvestmentPreferenceView> {
    const activeOwner = userId || owner.value
    const view = await saveInvestmentPreferences(input)
    if (!owner.value && activeOwner) owner.value = activeOwner
    if (!owner.value || owner.value === activeOwner) {
      value.value = view
      error.value = ''
    }
    return view
  }

  async function reset(styleTemplate: StyleTemplateCode, revision: number, userId?: string): Promise<InvestmentPreferenceView> {
    const activeOwner = userId || owner.value
    const view = await resetInvestmentPreferences(revision, styleTemplate)
    if (!owner.value && activeOwner) owner.value = activeOwner
    if (!owner.value || owner.value === activeOwner) {
      value.value = view
      error.value = ''
    }
    return view
  }

  async function skip(userId?: string): Promise<InvestmentPreferenceView> {
    const activeOwner = userId || owner.value
    const view = await skipInvestmentPreferenceOnboarding()
    if (!owner.value && activeOwner) owner.value = activeOwner
    if (!owner.value || owner.value === activeOwner) {
      value.value = view
      error.value = ''
    }
    return view
  }

  return { value, loading, error, owner, ensure, save, reset, skip, forget }
})
