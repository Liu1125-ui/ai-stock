import {flushPromises,mount} from '@vue/test-utils'
import ElementPlus from 'element-plus'
import {beforeEach,expect,it,vi} from 'vitest'
import ForgotPasswordPage from './ForgotPasswordPage.vue'
import * as api from '../../api/auth'

const mocks=vi.hoisted(()=>({forget:vi.fn(),clear:vi.fn(),push:vi.fn()}))
vi.mock('../../stores/auth',()=>({useAuthStore:()=>({profile:{userId:'old'},forget:mocks.forget})}))
vi.mock('../../stores/watchlist',()=>({useWatchlistStore:()=>({clear:mocks.clear})}))
vi.mock('vue-router',()=>({useRouter:()=>({push:mocks.push})}))
vi.mock('../../api/auth',()=>({requestPasswordReset:vi.fn(),confirmPasswordReset:vi.fn()}))

const challenge={challengeId:'challenge-one',expiresAt:new Date(Date.now()+600000).toISOString(),resendAfter:new Date(Date.now()+60000).toISOString()}
function page(){return mount(ForgotPasswordPage,{global:{plugins:[ElementPlus],stubs:{RouterLink:true}}})}
async function requestCode(w:ReturnType<typeof page>){
 await w.get('input[type="email"]').setValue('member@example.com')
 await w.get('form').trigger('submit')
 await flushPromises()
}

beforeEach(()=>{
 vi.resetAllMocks()
 vi.mocked(api.requestPasswordReset).mockResolvedValue(challenge)
 vi.mocked(api.confirmPasswordReset).mockResolvedValue(undefined)
})

it('does not submit an invalid email and moves to verification only after a valid request',async()=>{
 const wrapper=page()
 try{
  await wrapper.get('input[type="email"]').setValue('bad-address')
  await wrapper.get('form').trigger('submit')
  await flushPromises()
  expect(api.requestPasswordReset).not.toHaveBeenCalled()
  expect(wrapper.text()).toContain('请输入有效邮箱')
  await wrapper.get('input[type="email"]').setValue('member@example.com')
  await wrapper.get('form').trigger('submit')
  await flushPromises()
  expect(api.requestPasswordReset).toHaveBeenCalledWith('member@example.com')
  expect(wrapper.text()).toContain('如果该邮箱已注册且账号可用')
  expect(wrapper.findAll('input')).toHaveLength(3)
 }finally{wrapper.unmount()}
})

it('validates the code and matching passwords before confirming',async()=>{
 const wrapper=page()
 try{
  await requestCode(wrapper)
  const inputs=wrapper.findAll('input')
  await inputs[0]!.setValue('123')
  await inputs[1]!.setValue('Fresh-password-9')
  await inputs[2]!.setValue('Different-password-9')
  await wrapper.get('form').trigger('submit')
  await flushPromises()
  expect(api.confirmPasswordReset).not.toHaveBeenCalled()
  expect(wrapper.text()).toContain('6位验证码')
  expect(wrapper.text()).toContain('两次输入的密码不一致')
 }finally{wrapper.unmount()}
})

it('clears local account state and returns to login after a successful reset',async()=>{
 const wrapper=page()
 try{
  await requestCode(wrapper)
  const inputs=wrapper.findAll('input')
  await inputs[0]!.setValue('123456')
  await inputs[1]!.setValue('Fresh-password-9')
  await inputs[2]!.setValue('Fresh-password-9')
  await wrapper.get('form').trigger('submit')
  await flushPromises()
  expect(api.confirmPasswordReset).toHaveBeenCalledWith('challenge-one','123456','Fresh-password-9')
  expect(mocks.forget).toHaveBeenCalledOnce()
  expect(mocks.clear).toHaveBeenCalledOnce()
  expect(mocks.push).toHaveBeenCalledWith({path:'/login',query:{passwordReset:'1'}})
 }finally{wrapper.unmount()}
})
