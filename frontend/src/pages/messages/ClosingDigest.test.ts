import {mount,flushPromises} from '@vue/test-utils'
import {it,expect,vi} from 'vitest'
import {request} from '../../api/auth'
import ClosingDigest from './ClosingDigest.vue'
vi.mock('../../api/auth',()=>({request:vi.fn()}))
const data={settings:{enabled:false,mail:false,state:'OFF'},ready:true,items:[]}
it('sends explicit choices only and resets mail on opt out',async()=>{
 vi.mocked(request).mockResolvedValue(data)
 const v=mount(ClosingDigest)
 expect(request).not.toHaveBeenCalled()
 await v.get('button').trigger('click')
 await flushPromises()
 const [enable,mail]=v.findAll('input')
 await enable!.setValue(true)
 await mail!.setValue(true)
 await enable!.setValue(false)
 await v.get('form').trigger('submit')
 expect(request).toHaveBeenLastCalledWith('/messages/closing','POST',{enabled:false,mail:false})
})

const full={
 settings:{enabled:true,mail:false,simulation:true,verification:false,state:'WAITING'},
 ready:true,
 items:[],
 weekly:[],
}
it('loads saved simulation/verification toggles and sends all four switches when enabled',async()=>{
 vi.mocked(request).mockResolvedValue(full)
 const v=mount(ClosingDigest)
 await v.get('button').trigger('click')
 await flushPromises()
 expect(request).toHaveBeenCalledWith('/messages/closing')
 const [enable,mail,simulation,verification]=v.findAll('input')
 expect((enable!.element as HTMLInputElement).checked).toBe(true)
 expect((mail!.element as HTMLInputElement).checked).toBe(false)
 expect((simulation!.element as HTMLInputElement).checked).toBe(true)
 expect((verification!.element as HTMLInputElement).checked).toBe(false)
 await mail!.setValue(true)
 await simulation!.setValue(false)
 await verification!.setValue(true)
 await v.get('form').trigger('submit')
 await flushPromises()
 expect(request).toHaveBeenLastCalledWith('/messages/closing','POST',{enabled:true,mail:true,simulation:false,verification:true})
})

it('omits simulation/verification when the digest subscription is disabled',async()=>{
 vi.mocked(request).mockResolvedValue(full)
 const v=mount(ClosingDigest)
 await v.get('button').trigger('click')
 await flushPromises()
 await v.get('[data-testid="enabled-toggle"]').setValue(false)
 await v.get('form').trigger('submit')
 await flushPromises()
 expect(request).toHaveBeenLastCalledWith('/messages/closing','POST',{enabled:false,mail:false})
})

it('tolerates legacy responses and defaults simulation off / verification on',async()=>{
 vi.mocked(request).mockResolvedValue({settings:{enabled:false,mail:false,state:'OFF'},ready:true,items:[]})
 const v=mount(ClosingDigest)
 await v.get('button').trigger('click')
 await flushPromises()
 expect(v.find('[data-testid="weekly-empty"]').exists()).toBe(true)
 expect(v.text()).toContain('尚无交易周汇总。')
 const [enable,mail,simulation,verification]=v.findAll('input')
 expect((enable!.element as HTMLInputElement).checked).toBe(false)
 expect((mail!.element as HTMLInputElement).checked).toBe(false)
 expect((simulation!.element as HTMLInputElement).checked).toBe(false)
 expect((verification!.element as HTMLInputElement).checked).toBe(true)
 expect((simulation!.element as HTMLInputElement).disabled).toBe(true)
 expect((verification!.element as HTMLInputElement).disabled).toBe(true)
})

const weeklyData={
 ...full,
 settings:{enabled:true,mail:false,simulation:true,verification:true,state:'READY'},
 items:[{day:'2026-12-10',body:'2026-12-10 沪深自选已覆盖 2/2 只。',delivery:'NONE'}],
 weekly:[
  {weekStart:'2026-12-07',weekEnd:'2026-12-11',days:3,alerts:2,verifiedPoints:5,verifiedFull:1,verifiedPartial:2,lastDay:'2026-12-10',lastDayCovered:2,lastDayTotal:2,startEquityFen:100000,endEquityFen:121000,netFlowFen:0,weekReturnPercent:21.0,state:'AVAILABLE',reason:''},
  {weekStart:'2026-11-30',weekEnd:'2026-12-04',days:1,alerts:null,verifiedPoints:null,verifiedFull:null,verifiedPartial:null,lastDay:'2026-12-02',lastDayCovered:1,lastDayTotal:2,startEquityFen:100000,endEquityFen:100000,netFlowFen:0,weekReturnPercent:null,state:'INSUFFICIENT_DATA',reason:'周内模拟净值不足两个交易日，无法计算周收益'},
  {weekStart:'2026-11-23',weekEnd:'2026-11-27',days:2,alerts:0,verifiedPoints:null,verifiedFull:null,verifiedPartial:null,lastDay:null,lastDayCovered:null,lastDayTotal:null,startEquityFen:null,endEquityFen:null,netFlowFen:null,weekReturnPercent:null,state:'UNAVAILABLE',reason:'周内无模拟净值数据，未开启模拟表现或数据不可用'},
 ],
}
it('renders weekly sums, coverage and computed return or explicit reasons without inventing values',async()=>{
 vi.mocked(request).mockResolvedValue(weeklyData)
 const v=mount(ClosingDigest)
 await v.get('button').trigger('click')
 await flushPromises()
 const items=v.findAll('[data-testid="weekly-item"]')
 expect(items).toHaveLength(3)
 const computed=items[0]!.text()
 expect(computed).toContain('2026-12-07 至 2026-12-11 · 已生成 3 天')
 expect(computed).toContain('预警触发：2 条')
 expect(computed).toContain('预测核验：已核验 5 点（5/5 完整 1 条、部分 2 条）')
 expect(computed).toContain('末日自选覆盖：2026-12-10 覆盖 2/2 只')
 expect(computed).toContain('模拟净值：1000.00 元 → 1210.00 元（净现金流 0.00 元）')
 expect(computed).toContain('周收益：21.00%')
 expect(computed).not.toContain('20.00%')
 const insufficient=items[1]!.text()
 expect(insufficient).toContain('2026-11-30 至 2026-12-04 · 已生成 1 天')
 expect(insufficient).toContain('预警触发：—')
 expect(insufficient).toContain('预测核验：未统计')
 expect(insufficient).toContain('末日自选覆盖：2026-12-02 覆盖 1/2 只')
 expect(insufficient).toContain('周收益：净值日不足，未计算：周内模拟净值不足两个交易日，无法计算周收益')
 const unavailable=items[2]!.text()
 expect(unavailable).toContain('末日自选覆盖：—')
 expect(unavailable).toContain('模拟净值：无模拟净值')
 expect(unavailable).toContain('周收益：未计算：周内无模拟净值数据，未开启模拟表现或数据不可用')
 expect(v.text()).toContain('每周汇总只在站内展示，不发送邮件')
})
