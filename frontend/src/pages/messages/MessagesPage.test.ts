import {beforeEach,expect,it,vi} from 'vitest'
import {mount,flushPromises} from '@vue/test-utils'
import {reactive} from 'vue'
import {createMemoryHistory,createRouter} from 'vue-router'
import ElementPlus from 'element-plus'
import MessagesPage from './MessagesPage.vue'
import * as api from '../../api/messages'
import {useAuthStore} from '../../stores/auth'
vi.mock('../../api/messages',()=>({listMessages:vi.fn(),markRead:vi.fn(),markBatchRead:vi.fn(),listNotices:vi.fn(),markNoticeRead:vi.fn()}))
vi.mock('../../stores/auth',()=>({useAuthStore:vi.fn()}))
vi.mock('../../stores/inbox',()=>({useInboxStore:()=>({refresh:vi.fn()})}))
const auth=reactive({profile:{userId:'owner-a'}})
const message={id:'m1',triggerId:'t1',ruleId:'r1',instrumentId:'SH600030',tradeDate:'2026-10-09',condition:'DAILY_RISE',threshold:'2',rawClose:'25.91',previousBackwardClose:'100',currentBackwardClose:'103',definition:'alert-daily-evidence-v1',evidenceId:'e1',rawVersionId:'raw1',capturedAt:'2026-10-10T00:00:00Z',createdAt:'2026-10-10T01:00:00Z',readAt:null}
const result={items:[message],page:1,size:20,total:21,unreadCount:21}
beforeEach(()=>{vi.resetAllMocks();auth.profile={userId:'owner-a'};vi.mocked(useAuthStore).mockReturnValue(auth as never);vi.mocked(api.listMessages).mockResolvedValue(result);vi.mocked(api.markRead).mockResolvedValue({...message,readAt:'2026-10-10T02:00:00Z'});vi.mocked(api.markBatchRead).mockResolvedValue({items:[{...message,readAt:'2026-10-10T02:00:00Z'}]});vi.mocked(api.listNotices).mockResolvedValue({items:[],page:1,size:5,total:0,unreadCount:0})})
async function setup(){const router=createRouter({history:createMemoryHistory(),routes:[{path:'/messages',component:MessagesPage},{path:'/alerts',component:{template:'<div/>'}},{path:'/predictions',component:{template:'<div/>'}},{path:'/market/:id',component:{template:'<div/>'}}]});await router.push('/messages');return mount(MessagesPage,{global:{plugins:[router,ElementPlus]}})}
it('shows fixed evidence and a link to rule history without sending email',async()=>{const w=await setup();await flushPromises();expect(w.text()).toContain('复权口径日变化');expect(w.text()).toContain('25.91');expect(w.get('[data-testid="history-link"]').attributes('href')).toBe('/alerts?ruleId=r1');expect(w.text()).not.toContain('邮件已发送');w.unmount()})
it('switches unread filter and pages while clearing selections',async()=>{const w=await setup();await flushPromises();await w.get('[data-testid="unread-filter"]').trigger('click');await flushPromises();expect(api.listMessages).toHaveBeenLastCalledWith(1,20,true);await w.get('.btn-next').trigger('click');await flushPromises();expect(api.listMessages).toHaveBeenLastCalledWith(2,20,true);w.unmount()})
it('marks only selected messages and prevents duplicate single reads',async()=>{const w=await setup();await flushPromises();await w.get('input[type="checkbox"]').setValue(true);await w.get('[data-testid="batch-read"]').trigger('click');await flushPromises();expect(api.markBatchRead).toHaveBeenCalledWith(['m1']);await w.get('[data-testid="single-read"]').trigger('click');await flushPromises();expect(api.markRead).not.toHaveBeenCalled();w.unmount()})
it('keeps rows and selection on failed writes and failed refresh',async()=>{vi.mocked(api.markBatchRead).mockRejectedValue(new Error('保存失败'));const w=await setup();await flushPromises();await w.get('input[type="checkbox"]').setValue(true);await w.get('[data-testid="batch-read"]').trigger('click');await flushPromises();expect(w.text()).toContain('保存失败');expect(w.get('[data-testid="batch-read"]').attributes('disabled')).toBeUndefined();vi.mocked(api.listMessages).mockRejectedValue(new Error('读取失败'));await w.get('[data-testid="refresh"]').trigger('click');await flushPromises();expect(w.text()).toContain('SH600030');expect(w.text()).toContain('读取失败');w.unmount()})
it('does not apply an old filter response or former owner response',async()=>{let finish!:(v:typeof result)=>void;vi.mocked(api.listMessages).mockReturnValueOnce(new Promise(r=>finish=r)).mockResolvedValue({...result,items:[],total:0});const w=await setup();await flushPromises();await w.get('[data-testid="unread-filter"]').trigger('click');await flushPromises();finish(result);await flushPromises();expect(w.text()).not.toContain('SH600030');auth.profile={userId:'owner-b'};await flushPromises();expect(w.text()).not.toContain('SH600030');w.unmount()})
it('selects no more than fifty unique visible messages',async()=>{vi.mocked(api.listMessages).mockResolvedValue({...result,items:Array.from({length:51},(_,i)=>({...message,id:'m'+i})),total:51});const w=await setup();await flushPromises();for(const input of w.findAll('input[type="checkbox"]'))await input.setValue(true);await w.get('[data-testid="batch-read"]').trigger('click');await flushPromises();expect(vi.mocked(api.markBatchRead).mock.calls[0]![0]).toHaveLength(50);w.unmount()})

it('provides a direct route to alert rules when the inbox is empty', async()=>{
  vi.mocked(api.listMessages).mockResolvedValue({...result,items:[],total:0,unreadCount:0})
  const w=await setup()
  try{
    await flushPromises()
    expect(w.get('[data-testid="empty-alerts"]').attributes('href')).toBe('/alerts')
    expect(w.text()).toContain('暂无预警消息')
    await w.get('[data-testid="unread-filter"]').trigger('click')
    await flushPromises()
    expect(w.text()).toContain('没有未读预警')
    expect(w.find('[data-testid="empty-alerts"]').exists()).toBe(false)
  }finally{w.unmount()}
})

it('shows the message time separately from the trading date', async()=>{
  const w=await setup()
  try{
    await flushPromises()
    const stamp=w.get('time.message-time')
    expect(stamp.attributes('datetime')).toBe(message.createdAt)
    expect(stamp.text()).toContain('09:00')
    expect(w.get('article').text()).toContain(message.tradeDate)
    expect(w.get('article h2').text()).toBe(message.instrumentId)
  }finally{w.unmount()}
})
