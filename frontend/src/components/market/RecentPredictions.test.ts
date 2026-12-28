import {flushPromises, mount} from '@vue/test-utils'
import {createPinia} from 'pinia'
import {expect, it, vi} from 'vitest'
import {predictionHistory, type PredictionHistory, type PredictionRecord} from '../../api/predictions'
import {summaries} from '../../api/market'
import {useAuthStore} from '../../stores/auth'
import RecentPredictions from './RecentPredictions.vue'

vi.mock('../../api/predictions', () => ({predictionHistory: vi.fn()}))
vi.mock('../../api/market', () => ({summaries: vi.fn(async () => [])}))
const history = (instrumentId: string, predictionId: string): PredictionHistory => ({
  items: [{instrumentId,predictionId,horizon:5,createdAt:'2026-11-13T09:00:00Z',state:'RUNNING'} as PredictionRecord],
  page:1,size:20,total:1,
})

it('links to the original prediction and discards a prior account response',async()=>{
  const pinia=createPinia(),auth=useAuthStore(pinia)
  let resolveOld!:(value:PredictionHistory)=>void
  vi.mocked(predictionHistory).mockImplementationOnce(()=>new Promise(resolve=>{resolveOld=resolve}))
    .mockResolvedValueOnce(history('SH600276','current-record'))
  auth.profile={userId:'first',nickname:'First'} as typeof auth.profile
  const wrapper=mount(RecentPredictions,{global:{plugins:[pinia],stubs:{
    RouterLink:{props:['to'],template:'<a :data-record="to.query?.predictionId"><slot/></a>'},
    ElButton:true,
  }}})
  auth.profile={userId:'second',nickname:'Second'} as typeof auth.profile
  await flushPromises()
  expect(wrapper.get('[data-record="current-record"]').text()).toContain('SH600276')
  expect(wrapper.text()).toContain('处理中')
  resolveOld(history('SH600030','old-record'))
  await flushPromises()
  expect(wrapper.find('[data-record="old-record"]').exists()).toBe(false)
  wrapper.unmount()
})

it('follows the existing prediction in the message center and skips hidden rows',async()=>{
 const pinia=createPinia(),auth=useAuthStore(pinia)
 auth.profile={userId:'current'} as typeof auth.profile
 const data=history('SH600030','existing')
 data.items.push({...data.items[0]!,predictionId:'other',hidden:true,instrumentId:'SH600007'})
 vi.mocked(predictionHistory).mockResolvedValueOnce(data)
 const listener=vi.fn()
 window.addEventListener('stock:waiting',listener)
 const w=mount(RecentPredictions,{props:{inboxMode:true},global:{plugins:[pinia],stubs:{RouterLink:{template:'<span><slot/></span>'}}}})
 try{
  await flushPromises()
  expect(listener).toHaveBeenCalledTimes(1)
  expect(w.text()).not.toContain('SH600007')
  expect(w.text()).toContain('处理中')
  window.dispatchEvent(new CustomEvent('stock:completed',{detail:{predictionId:'existing',state:'SUCCEEDED'}}))
  await flushPromises()
  expect(w.text()).toContain('已生成')
 }finally{w.unmount();window.removeEventListener('stock:waiting',listener)}
})

it('shows verified Chinese stock names alongside codes', async () => {
 const pinia = createPinia(), auth = useAuthStore(pinia)
 auth.profile = {userId: 'named-user'} as typeof auth.profile
 vi.mocked(predictionHistory).mockResolvedValueOnce(history('SH600006', 'p1'))
 vi.mocked(summaries).mockResolvedValueOnce([{instrumentId: 'SH600006', displayName: '东风股份', displayNameVerified: true}] as never)
 const w = mount(RecentPredictions, {props: {inboxMode: true}, global: {plugins: [pinia], stubs: {RouterLink: {template: '<a><slot/></a>'}}}})
 try {
  await flushPromises()
  expect(w.text()).toContain('东风股份（SH600006）')
  expect(w.text()).toContain('近期预测记录')
 } finally {
  w.unmount()
 }
})
