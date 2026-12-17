import {flushPromises,mount} from '@vue/test-utils'
import {createPinia} from 'pinia'
import {beforeEach,expect,it,vi} from 'vitest'
import PreferenceOnboarding from './PreferenceOnboarding.vue'
import type {PreferenceView} from '../api/learning'

const mocks=vi.hoisted(()=>({
  getPreferences:vi.fn(),
  savePreferences:vi.fn(),
  skipPreferenceOnboarding:vi.fn(),
  resetPreferences:vi.fn(),
  auth:{profile:{userId:'user-a'} as {userId:string}|null},
}))
vi.mock('../api/learning',async importOriginal=>{
  const actual=await importOriginal<typeof import('../api/learning')>()
  return {...actual,getPreferences:mocks.getPreferences,savePreferences:mocks.savePreferences,skipPreferenceOnboarding:mocks.skipPreferenceOnboarding,resetPreferences:mocks.resetPreferences}
})
vi.mock('../stores/auth',()=>({useAuthStore:()=>mocks.auth}))

const view=(overrides:Partial<PreferenceView>={}):PreferenceView=>({
  homeMode:'BEGINNER',explanationStyle:'PLAIN',onboardingState:'PENDING',customized:false,revision:0,...overrides,
})

function mountPanel(){
  return mount(PreferenceOnboarding,{
    global:{plugins:[createPinia()],stubs:{RouterLink:{props:['to'],template:'<a :href="to"><slot/></a>'}}},
  })
}

beforeEach(()=>{
  vi.clearAllMocks()
  mocks.auth.profile={userId:'user-a'}
})

it('shows the onboarding guide only for a pending first-use state',async()=>{
  mocks.getPreferences.mockResolvedValue(view())
  const pending=mountPanel()
  try{
    await flushPromises()
    expect(pending.find('[data-test="preference-onboarding"]').exists()).toBe(true)
    expect(pending.text()).toContain('首次使用偏好')
    expect(pending.find('a[href="/learn"]').exists()).toBe(true)
  }finally{pending.unmount()}

  mocks.getPreferences.mockResolvedValue(view({onboardingState:'SAVED',revision:1}))
  const saved=mountPanel()
  try{
    await flushPromises()
    expect(saved.find('[data-test="preference-onboarding"]').exists()).toBe(false)
  }finally{saved.unmount()}
})

it('saves the chosen home mode with the current revision and closes the guide',async()=>{
  mocks.getPreferences.mockResolvedValue(view())
  mocks.savePreferences.mockResolvedValue(view({homeMode:'PRO',onboardingState:'SAVED',customized:true,revision:1}))
  const wrapper=mountPanel()
  try{
    await flushPromises()
    await wrapper.get('input[name="onboarding-home-mode"][value="PRO"]').setValue()
    await wrapper.get('[data-test="onboarding-save"]').trigger('click')
    await flushPromises()
    expect(mocks.savePreferences).toHaveBeenCalledExactlyOnceWith({homeMode:'PRO',explanationStyle:'PLAIN',revision:0})
    expect(wrapper.find('[data-test="preference-onboarding"]').exists()).toBe(false)
  }finally{wrapper.unmount()}
})

it('keeps the guide open and shows an error when saving fails',async()=>{
  mocks.getPreferences.mockResolvedValue(view())
  mocks.savePreferences.mockRejectedValue(new Error('偏好保存服务暂不可用'))
  const wrapper=mountPanel()
  try{
    await flushPromises()
    await wrapper.get('input[name="onboarding-home-mode"][value="RESEARCH"]').setValue()
    await wrapper.get('[data-test="onboarding-save"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test="preference-onboarding"]').exists()).toBe(true)
    expect(wrapper.get('[data-test="onboarding-error"]').text()).toContain('偏好保存服务暂不可用')
    expect((wrapper.get('input[name="onboarding-home-mode"][value="RESEARCH"]').element as HTMLInputElement).checked).toBe(true)
  }finally{wrapper.unmount()}
})

it('skips onboarding through the server and hides the guide',async()=>{
  mocks.getPreferences.mockResolvedValue(view())
  mocks.skipPreferenceOnboarding.mockResolvedValue(view({onboardingState:'SKIPPED',revision:1}))
  const wrapper=mountPanel()
  try{
    await flushPromises()
    await wrapper.get('[data-test="onboarding-skip"]').trigger('click')
    await flushPromises()
    expect(mocks.skipPreferenceOnboarding).toHaveBeenCalledTimes(1)
    expect(wrapper.find('[data-test="preference-onboarding"]').exists()).toBe(false)
  }finally{wrapper.unmount()}
})
