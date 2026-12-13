import {it,expect,vi} from 'vitest'
import {mount,flushPromises} from '@vue/test-utils'
import ServerSignals from './ServerSignals.vue'
import {request} from '../api/auth'
vi.mock('../api/auth',()=>({request:vi.fn()}))
it('逐股开启后刷新恢复，消息页只读展示投递状态',async()=>{
 const row={stock:'SH600030',trade_day:'2026-12-11',result_code:'UP'}
 const data={subscriptions:[row],signals:[],mailReady:true,mailOpted:true}
 const saved={...data,subscriptions:[{...row,mail_since:'2026-12-10'}],signals:[{...row,mail_state:'ACCEPTED'}]}
 vi.mocked(request).mockResolvedValueOnce(data).mockResolvedValue(saved)
 const open=(inbox=false)=>mount(ServerSignals,{props:{inbox},global:{stubs:{RouterLink:true}}})
 let w=open()
 await flushPromises()
 await w.findAll('button').find(b=>b.text()==='开启该股邮件')!.trigger('click')
 await flushPromises()
 expect(request).toHaveBeenCalledWith('/alerts/technical','POST',{id:row.stock,enabled:true,email:true})
 w.unmount()
 w=open()
 await flushPromises()
 expect(w.text()).toContain('关闭该股邮件')
 w.unmount()
 w=open(true)
 await flushPromises()
 expect(w.text()).toContain('邮件服务器已接收')
 expect(w.text()).toContain('MA5 上穿 MA20')
 expect(vi.mocked(request).mock.calls.filter(c=>c[1]==='POST')).toHaveLength(1)
 w.unmount()
})
it('never subscribes on mount and preserves the selected target',async()=>{
 vi.mocked(request).mockReset().mockResolvedValue({subscriptions:[],signals:[]})
 const w=mount(ServerSignals,{props:{stock:'SH600030'}})
 await flushPromises()
 expect(request).toHaveBeenCalledTimes(1)
 expect(request).toHaveBeenCalledWith('/alerts/technical','GET',undefined)
 await w.findAll('button')[1]!.trigger('click')
 expect(request).toHaveBeenLastCalledWith('/alerts/technical','POST',{id:'SH600030',enabled:true})
 w.unmount()
})
