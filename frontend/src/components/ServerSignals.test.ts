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
 expect(w.text()).toContain('历史窗口均不含当日')
 expect(w.text()).toContain('每只股票每日最多一条提醒')
 await w.findAll('button')[1]!.trigger('click')
 expect(request).toHaveBeenLastCalledWith('/alerts/technical','POST',{id:'SH600030',enabled:true})
 w.unmount()
})
it('describes combined signal codes by token',async()=>{
 const row={stock:'SH600030',trade_day:'2026-12-11',result_code:'UP_VOLUME_RISE3_BRKUP'}
 vi.mocked(request).mockReset().mockResolvedValue({subscriptions:[{...row,checked_at:'2026-12-11T08:00:00Z'}],signals:[{...row,mail_state:'ACCEPTED'}],mailReady:true,mailOpted:true})
 const w=mount(ServerSignals,{props:{inbox:true},global:{stubs:{RouterLink:true}}})
 await flushPromises()
 expect(w.text()).toContain('MA5 上穿 MA20、成交量达到前五日均量的两倍、连续 3 个交易日收盘上涨、收盘突破前 20 日最高价')
 w.unmount()
})
