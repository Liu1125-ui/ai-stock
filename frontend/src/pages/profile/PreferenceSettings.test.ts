import {flushPromises,mount} from '@vue/test-utils'
import {createPinia} from 'pinia'
import {beforeEach,expect,it,vi} from 'vitest'
import PreferenceSettings from './PreferenceSettings.vue'
import type {PreferenceView} from '../../api/learning'

const mocks=vi.hoisted(()=>({
  getPreferences:vi.fn(),
  savePreferences:vi.fn(),
  skipPreferenceOnboarding:vi.fn(),
  resetPreferences:vi.fn(),
  auth:{profile:{userId:'user-a'} as {userId:string}|null},
}))
vi.mock('../../api/learning',async importOriginal=>{
  const actual=await importOriginal<typeof import('../../api/learning')>()
  return {...actual,getPreferences:mocks.getPreferences,savePreferences:mocks.savePreferences,skipPreferenceOnboarding:mocks.skipPreferenceOnboarding,resetPreferences:mocks.resetPreferences}
})
vi.mock('../../stores/auth',()=>({useAuthStore:()=>mocks.auth}))

const view=(overrides:Partial<PreferenceView>={}):PreferenceView=>({
  homeMode:'BEGINNER',explanationStyle:'PLAIN',onboardingState:'SAVED',customized:false,revision:0,...overrides,
})

function mountPanel(){
  return mount(PreferenceSettings,{global:{plugins:[createPinia()]}})
}

beforeEach(()=>{
  vi.clearAllMocks()
  mocks.auth.profile={userId:'user-a'}
})

it('loads current preferences and saves a changed mode and explanation style',async()=>{
  mocks.getPreferences.mockResolvedValue(view({homeMode:'PRO',onboardingState:'SAVED',customized:true,revision:2}))
  mocks.savePreferences.mockResolvedValue(view({homeMode:'HOLDINGS',explanationStyle:'PRO',customized:true,revision:3}))
  const wrapper=mountPanel()
  try{
    await flushPromises()
    expect(wrapper.get('[data-test="preference-settings"]').text()).toContain('专业优先筛选 · 通俗')
    await wrapper.get('input[name="preference-home-mode"][value="HOLDINGS"]').setValue()
    await wrapper.get('input[name="preference-explanation-style"][value="PRO"]').setValue()
    await wrapper.get('[data-test="preference-save"]').trigger('click')
    await flushPromises()
    expect(mocks.savePreferences).toHaveBeenCalledExactlyOnceWith({homeMode:'HOLDINGS',explanationStyle:'PRO',revision:2})
    expect(wrapper.get('[data-test="preference-status"]').text()).toContain('使用偏好已保存')
    expect(wrapper.get('[data-test="preference-settings"]').text()).toContain('持仓优先资产 · 专业')
  }finally{wrapper.unmount()}
})

it('restores the default preference with the current revision',async()=>{
  mocks.getPreferences.mockResolvedValue(view({homeMode:'RESEARCH',explanationStyle:'PRO',customized:true,revision:5}))
  mocks.resetPreferences.mockResolvedValue(view({homeMode:'BEGINNER',explanationStyle:'PLAIN',onboardingState:'SAVED',customized:false,revision:6}))
  const wrapper=mountPanel()
  try{
    await flushPromises()
    expect(wrapper.get('[data-test="preference-settings"]').text()).toContain('研究优先核验 · 专业')
    await wrapper.get('[data-test="preference-reset"]').trigger('click')
    await flushPromises()
    expect(mocks.resetPreferences).toHaveBeenCalledExactlyOnceWith(5)
    expect(wrapper.get('[data-test="preference-status"]').text()).toContain('已恢复默认偏好')
    expect(wrapper.get('[data-test="preference-settings"]').text()).toContain('新手优先学习 · 通俗')
    expect((wrapper.get('input[name="preference-home-mode"][value="BEGINNER"]').element as HTMLInputElement).checked).toBe(true)
    expect((wrapper.get('input[name="preference-explanation-style"][value="PLAIN"]').element as HTMLInputElement).checked).toBe(true)
  }finally{wrapper.unmount()}
})

it('shows a load error with retry and recovers after reloading',async()=>{
  mocks.getPreferences.mockRejectedValueOnce(new Error('偏好服务暂不可用'))
  const wrapper=mountPanel()
  try{
    await flushPromises()
    expect(wrapper.find('[data-test="preference-settings"]').text()).toContain('偏好服务暂不可用')
    mocks.getPreferences.mockResolvedValue(view({homeMode:'HOLDINGS',customized:true,revision:1}))
    await wrapper.get('[data-test="preference-retry"]').trigger('click')
    await flushPromises()
    expect(mocks.getPreferences).toHaveBeenCalledTimes(2)
    expect(wrapper.find('[data-test="preference-retry"]').exists()).toBe(false)
    expect(wrapper.get('[data-test="preference-settings"]').text()).toContain('持仓优先资产')
  }finally{wrapper.unmount()}
})

it('keeps the selection and shows the server error when saving fails',async()=>{
  mocks.getPreferences.mockResolvedValue(view({revision:0}))
  mocks.savePreferences.mockRejectedValue(new Error('修订已变化，请刷新后重试'))
  const wrapper=mountPanel()
  try{
    await flushPromises()
    await wrapper.get('input[name="preference-home-mode"][value="RESEARCH"]').setValue()
    await wrapper.get('[data-test="preference-save"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test="preference-error"]').text()).toContain('修订已变化')
    expect((wrapper.get('input[name="preference-home-mode"][value="RESEARCH"]').element as HTMLInputElement).checked).toBe(true)
    expect(wrapper.find('[data-test="preference-status"]').exists()).toBe(false)
  }finally{wrapper.unmount()}
})
