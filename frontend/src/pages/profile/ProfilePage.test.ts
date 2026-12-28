import { expect, it, vi } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { reactive } from 'vue'
import ElementPlus from 'element-plus'
import ProfilePage from './ProfilePage.vue'
import { rename, changePassword } from '../../api/auth'

const { useAuthStore, useRouter } = vi.hoisted(() => ({
  useAuthStore: vi.fn(),
  useRouter: vi.fn(),
}))
vi.mock('../../stores/auth', () => ({ useAuthStore }))
vi.mock('vue-router', () => ({ useRouter }))
vi.mock('../../api/auth', () => ({ rename: vi.fn(), changePassword: vi.fn() }))

const profile = {
  nickname: '小明', avatarStyle: 'default', email: 'demo@example.test',
  emailVerified: true, experimentAllowed: false, revision: 4,
}
function setup() {
  const auth = reactive({ profile: { ...profile }, isAdmin: false, forget: vi.fn() })
  useAuthStore.mockReturnValue(auth)
  useRouter.mockReturnValue({ push: vi.fn() })
  return mount(ProfilePage, {
    global: { plugins: [ElementPlus], stubs: { EmailChangeForm: true, NotificationPreferences: true, PreferenceSettings: true, InvestmentPreferences: true } },
  })
}

it('keeps the account summary on the saved identity until saving the avatar and nickname', async () => {
  const wrapper = setup()
  await flushPromises()
  vi.mocked(rename).mockResolvedValue({ ...profile, nickname: '小林', avatarStyle: 'jade', revision: 5 } as Awaited<ReturnType<typeof rename>>)
  await wrapper.get('input#profile-nickname').setValue('小林')
  await wrapper.get('select[aria-label="头像样式"]').setValue('jade')
  expect(wrapper.get('[data-testid="account-summary"]').text()).toContain('小明')
  await wrapper.get('form').trigger('submit')
  await flushPromises()
  expect(rename).toHaveBeenCalledWith('小林', 4, 'jade', undefined)
  expect(wrapper.get('[data-testid="account-summary"]').text()).toContain('小林')
  expect(wrapper.get('[role="status"]').text()).toContain('个人资料已保存')
  wrapper.unmount()
})

it('shows password validation inside the collapsed security section when opened', async () => {
  const wrapper = setup()
  await flushPromises()
  const details = wrapper.get('details')
  expect(details.attributes('open')).toBeUndefined()
  const disclosure = details.element as HTMLDetailsElement
  disclosure.open = true
  await details.get('input#profile-new-password').setValue('new-password')
  await details.get('input#profile-confirm-password').setValue('different-password')
  await details.get('form').trigger('submit')
  expect(details.get('[role="alert"]').text()).toContain('两次输入的新密码不一致')
  expect(changePassword).not.toHaveBeenCalled()
  wrapper.unmount()
})


it('previews a chosen file and sends it only when personal details are saved', async () => {
  const wrapper = setup()
  await flushPromises()
  const upload = wrapper.get('input[type="file"]')
  const input = upload.element as HTMLInputElement
  Object.defineProperty(input, 'files', { value: [new File(['image'], 'avatar.png', { type: 'image/png' })] })
  vi.mocked(rename).mockClear()
  await upload.trigger('change')
  await vi.waitFor(() => expect(wrapper.get('[data-testid="avatar-preview"] img').attributes('src')).toContain('data:image/png;base64,'))
  expect(wrapper.find('[data-testid="account-summary"] img').exists()).toBe(false)
  expect(rename).not.toHaveBeenCalled()
  vi.mocked(rename).mockResolvedValue({ ...profile, avatarImage: 'aW1hZ2U=', revision: 5 } as Awaited<ReturnType<typeof rename>>)
  await wrapper.get('form').trigger('submit')
  await flushPromises()
  expect(rename).toHaveBeenCalledWith('小明', 4, 'default', 'aW1hZ2U=')
  expect(wrapper.get('[data-testid="account-summary"] img').attributes('src')).toBe('data:image/jpeg;base64,aW1hZ2U=')
  await wrapper.get('[data-testid="remove-avatar"]').trigger('click')
  expect(wrapper.find('[data-testid="avatar-preview"] img').exists()).toBe(false)
  vi.mocked(rename).mockResolvedValue({ ...profile, revision: 6 } as Awaited<ReturnType<typeof rename>>)
  await wrapper.get('form').trigger('submit')
  await flushPromises()
  expect(rename).toHaveBeenLastCalledWith('小明', 5, 'default', '')
  expect(wrapper.find('[data-testid="account-summary"] img').exists()).toBe(false)
  wrapper.unmount()
})
