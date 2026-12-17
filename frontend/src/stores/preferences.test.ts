import {beforeEach,describe,expect,it,vi} from 'vitest'
import {createPinia,setActivePinia} from 'pinia'
import {usePreferencesStore} from './preferences'
import * as api from '../api/learning'
import type {PreferenceView} from '../api/learning'

vi.mock('../api/learning',()=>({
  getPreferences:vi.fn(),
  savePreferences:vi.fn(),
  skipPreferenceOnboarding:vi.fn(),
  resetPreferences:vi.fn(),
}))

const view=(overrides:Partial<PreferenceView>={}):PreferenceView=>({
  homeMode:'BEGINNER',explanationStyle:'PLAIN',onboardingState:'PENDING',customized:false,revision:0,...overrides,
})

beforeEach(()=>{
  setActivePinia(createPinia())
  vi.clearAllMocks()
})

describe('preferences store',()=>{
  it('loads once per account and reuses the cached value',async()=>{
    const store=usePreferencesStore()
    vi.mocked(api.getPreferences).mockResolvedValue(view({revision:2}))
    const first=await store.ensure('user-a')
    expect(first?.revision).toBe(2)
    expect(store.owner).toBe('user-a')
    expect(store.loading).toBe(false)
    const second=await store.ensure('user-a')
    expect(second?.revision).toBe(2)
    expect(api.getPreferences).toHaveBeenCalledTimes(1)
  })

  it('shares a pending request for the same owner and reloads when forced',async()=>{
    const store=usePreferencesStore()
    let finish!:(value:PreferenceView)=>void
    vi.mocked(api.getPreferences).mockReturnValue(new Promise(resolve=>{finish=resolve}))
    const pendingA=store.ensure('user-a')
    const pendingB=store.ensure('user-a')
    expect(api.getPreferences).toHaveBeenCalledTimes(1)
    finish(view({homeMode:'PRO',customized:true,revision:1}))
    const [a,b]=await Promise.all([pendingA,pendingB])
    expect(a?.homeMode).toBe('PRO')
    expect(b?.homeMode).toBe('PRO')
    vi.mocked(api.getPreferences).mockResolvedValue(view({homeMode:'HOLDINGS',customized:true,revision:3}))
    const forced=await store.ensure('user-a',true)
    expect(forced?.homeMode).toBe('HOLDINGS')
    expect(api.getPreferences).toHaveBeenCalledTimes(2)
  })

  it('saves, skips and resets using the current revision',async()=>{
    const store=usePreferencesStore()
    vi.mocked(api.getPreferences).mockResolvedValue(view({revision:4,onboardingState:'PENDING'}))
    await store.ensure('user-a')
    vi.mocked(api.savePreferences).mockResolvedValue(view({homeMode:'PRO',explanationStyle:'PRO',onboardingState:'SAVED',customized:true,revision:5}))
    await store.save('PRO','PRO','user-a')
    expect(api.savePreferences).toHaveBeenLastCalledWith({homeMode:'PRO',explanationStyle:'PRO',revision:4})
    expect(store.value?.revision).toBe(5)
    expect(store.value?.onboardingState).toBe('SAVED')

    vi.mocked(api.skipPreferenceOnboarding).mockResolvedValue(view({onboardingState:'SKIPPED',revision:6}))
    await store.skip('user-a')
    expect(store.value?.onboardingState).toBe('SKIPPED')
    expect(store.value?.revision).toBe(6)

    vi.mocked(api.resetPreferences).mockResolvedValue(view({onboardingState:'SAVED',revision:7}))
    await store.reset('user-a')
    expect(api.resetPreferences).toHaveBeenLastCalledWith(6)
    expect(store.value?.homeMode).toBe('BEGINNER')
    expect(store.value?.revision).toBe(7)
  })

  it('drops a late response after switching accounts and forgets the previous owner',async()=>{
    const store=usePreferencesStore()
    let finishOld!:(value:PreferenceView)=>void
    vi.mocked(api.getPreferences).mockImplementation((()=>new Promise(resolve=>{finishOld=resolve})) as never)
    const oldRequest=store.ensure('user-a')
    vi.mocked(api.getPreferences).mockResolvedValue(view({homeMode:'RESEARCH',customized:true,revision:1}))
    const newRequest=store.ensure('user-b')
    const newValue=await newRequest
    expect(newValue?.homeMode).toBe('RESEARCH')
    expect(store.owner).toBe('user-b')
    finishOld(view({homeMode:'PRO',customized:true,revision:9}))
    await oldRequest
    expect(store.value?.homeMode).toBe('RESEARCH')
    expect(store.value?.revision).toBe(1)

    store.forget()
    expect(store.value).toBeNull()
    expect(store.owner).toBe('')
    expect(store.error).toBe('')
  })

  it('keeps the previous account value when an owner-specific save resolves late',async()=>{
    const store=usePreferencesStore()
    vi.mocked(api.getPreferences).mockResolvedValue(view({revision:0}))
    await store.ensure('user-a')
    let finish!:(value:PreferenceView)=>void
    vi.mocked(api.savePreferences).mockReturnValue(new Promise(resolve=>{finish=resolve}))
    const saving=store.save('PRO','PLAIN','user-a')
    store.forget()
    vi.mocked(api.getPreferences).mockResolvedValue(view({homeMode:'HOLDINGS',customized:true,revision:2}))
    await store.ensure('user-b')
    finish(view({homeMode:'PRO',customized:true,onboardingState:'SAVED',revision:1}))
    await saving
    expect(store.owner).toBe('user-b')
    expect(store.value?.homeMode).toBe('HOLDINGS')
  })

  it('records the failure and lets a retry succeed',async()=>{
    const store=usePreferencesStore()
    vi.mocked(api.getPreferences).mockRejectedValueOnce(new Error('服务暂不可用'))
    await expect(store.ensure('user-a')).rejects.toThrow('服务暂不可用')
    expect(store.error).toBe('服务暂不可用')
    expect(store.loading).toBe(false)
    vi.mocked(api.getPreferences).mockResolvedValue(view({revision:1}))
    const recovered=await store.ensure('user-a',true)
    expect(recovered?.revision).toBe(1)
    expect(store.error).toBe('')
  })

  it('clears identity when ensure is called without an account',async()=>{
    const store=usePreferencesStore()
    vi.mocked(api.getPreferences).mockResolvedValue(view())
    await store.ensure('user-a')
    await store.ensure('')
    expect(store.value).toBeNull()
    expect(store.owner).toBe('')
    expect(api.getPreferences).toHaveBeenCalledTimes(1)
  })
})
