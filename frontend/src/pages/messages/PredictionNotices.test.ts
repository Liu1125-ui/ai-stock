import {flushPromises,mount} from '@vue/test-utils'
import ElementPlus from 'element-plus'
import {reactive} from 'vue'
import {createMemoryHistory,createRouter} from 'vue-router'
import {beforeEach,expect,it,vi} from 'vitest'
import PredictionNotices from './PredictionNotices.vue'
import * as api from '../../api/messages'
import {useAuthStore} from '../../stores/auth'
import {useInboxStore} from '../../stores/inbox'
import {summaries} from '../../api/market'

vi.mock('../../api/messages',()=>({listNotices:vi.fn(),markNoticeRead:vi.fn()}))
vi.mock('../../api/market',()=>({summaries:vi.fn(async()=>[])}))
vi.mock('../../stores/auth',()=>({useAuthStore:vi.fn()}))
vi.mock('../../stores/inbox',()=>({useInboxStore:vi.fn()}))
const auth=reactive({profile:{userId:'owner-a'}})
const refresh=vi.fn()
const completed={id:'n1',kind:'PREDICTION_COMPLETED' as const,predictionId:'pred-1',instrumentId:'SH600030',title:'五日预测已完成',body:'SH600030 五日预测已生成。',createdAt:'2026-12-16T01:00:00Z',readAt:null}
const updated={id:'n2',kind:'VERIFICATION_UPDATED' as const,predictionId:'pred-2',instrumentId:'SZ000002',title:'预测核验已更新',body:'SZ000002 预测核验更新：已核验 3/5 个已到期交易日。',createdAt:'2026-12-16T02:00:00Z',readAt:null}
const page={items:[completed,updated],page:1,size:5,total:2,unreadCount:2}

beforeEach(()=>{
 vi.resetAllMocks()
 auth.profile={userId:'owner-a'}
 vi.mocked(useAuthStore).mockReturnValue(auth as never)
 vi.mocked(useInboxStore).mockReturnValue({refresh} as never)
 vi.mocked(api.listNotices).mockResolvedValue(page)
 vi.mocked(api.markNoticeRead).mockResolvedValue({...completed,readAt:'2026-12-16T03:00:00Z'})
})

async function setup(){
 const router=createRouter({history:createMemoryHistory(),routes:[{path:'/messages',component:PredictionNotices},{path:'/predictions',component:{template:'<div/>'}}]})
 await router.push('/messages')
 return mount(PredictionNotices,{global:{plugins:[router,ElementPlus]}})
}

it('renders prediction notices with a direct link to the original prediction',async()=>{
 const wrapper=await setup()
 try{
  await flushPromises()
  expect(api.listNotices).toHaveBeenCalledWith(1,5,false)
  expect(wrapper.text()).toContain('五日预测已完成')
  expect(wrapper.text()).toContain('预测核验已更新')
  expect(wrapper.text()).toContain('已核验 3/5 个已到期交易日')
  expect(wrapper.get('[data-testid="prediction-link"]').attributes('href')).toBe('/predictions?predictionId=pred-1')
  expect(wrapper.findAll('article')).toHaveLength(2)
  expect(wrapper.get('[data-testid="notice-unread"]').text()).toContain('2')
 }finally{wrapper.unmount()}
})

it('marks a notice read, updates its row and refreshes the combined unread badge',async()=>{
 const wrapper=await setup()
 try{
  await flushPromises()
  await wrapper.findAll('[data-testid="notice-read"]')[0]!.trigger('click')
  await flushPromises()
  expect(api.markNoticeRead).toHaveBeenCalledWith('n1')
  expect(refresh).toHaveBeenCalled()
  expect(wrapper.findAll('article')[0]!.text()).toContain('已读')
  expect(wrapper.get('[data-testid="notice-unread"]').text()).toContain('1')
 }finally{wrapper.unmount()}
})

it('switches to unread notices',async()=>{
 const wrapper=await setup()
 try{
  await flushPromises()
  await wrapper.get('[data-testid="notice-unread"]').trigger('click')
  await flushPromises()
  expect(api.listNotices).toHaveBeenLastCalledWith(1,5,true)
 }finally{wrapper.unmount()}
})

it('pages through prediction notices',async()=>{
 vi.mocked(api.listNotices).mockResolvedValue({...page,total:6,unreadCount:2})
 const wrapper=await setup()
 try{
  await flushPromises()
  await wrapper.get('.btn-next').trigger('click')
  await flushPromises()
  expect(api.listNotices).toHaveBeenLastCalledWith(2,5,false)
 }finally{wrapper.unmount()}
})

it('shows an empty state when there are no notices',async()=>{
 vi.mocked(api.listNotices).mockResolvedValue({items:[],page:1,size:5,total:0,unreadCount:0})
 const wrapper=await setup()
 try{
  await flushPromises()
  expect(wrapper.text()).toContain('暂无预测通知')
 }finally{wrapper.unmount()}
})

it('shows Chinese stock names and marks all visible unread notices read at once',async()=>{
 vi.mocked(summaries).mockResolvedValue([
  {instrumentId:'SH600030',displayName:'中信证券',displayNameVerified:true},
  {instrumentId:'SZ000002',displayName:'万科A',displayNameVerified:true},
 ] as never)
 vi.mocked(api.markNoticeRead).mockImplementation(async id=>({...completed,id,readAt:'2026-12-16T03:00:00Z'}))
 const wrapper=await setup()
 try{
  await flushPromises()
  expect(wrapper.text()).toContain('中信证券（SH600030）')
  expect(wrapper.text()).toContain('万科A（SZ000002）')
  await wrapper.get('[data-testid="notice-page-read"]').trigger('click')
  await flushPromises()
  expect(api.markNoticeRead).toHaveBeenCalledTimes(2)
  expect(wrapper.find('[data-testid="notice-page-read"]').exists()).toBe(false)
  expect(wrapper.get('[data-testid="notice-unread"]').text()).toContain('0')
 }finally{wrapper.unmount()}
})
