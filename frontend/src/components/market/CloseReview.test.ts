import {mount,flushPromises} from '@vue/test-utils'
import {it,expect,vi} from 'vitest'
import CloseReview from './CloseReview.vue'
import {listMessages} from '../../api/messages'
vi.mock('../../stores/auth',()=>({useAuthStore:()=>({profile:{userId:'a'}})}))
vi.mock('../../api/messages',()=>({listMessages:vi.fn()}))
vi.mock('../../api/predictions',()=>({predictionHistory:async()=>({items:[{predictionId:'p',state:'SUCCEEDED',horizon:5}]})}))
vi.mock('../../api/verifications',()=>({verificationHistory:async()=>({predictionId:'p',current:{result:{points:[{targetDate:'2026-12-11',state:'VERIFIED'},{targetDate:'2026-12-10',state:'VERIFIED'}]}}})}))
const quotes=['11','10','11'].map((day,i)=>({instrumentId:'SH60000'+i,state:'AVAILABLE',lastTradeDate:'2026-12-'+day,dailyChangePercent:['2','9',null][i]}))
function render(){return mount(CloseReview,{props:{quotes:quotes as any},global:{stubs:{RouterLink:true}}})}
it('uses one session, excludes missing changes and reads only on demand',async()=>{
 vi.mocked(listMessages).mockResolvedValueOnce({items:[{tradeDate:'2026-12-11'},{tradeDate:'2026-12-10'}]} as any)
 const view=render()
 expect(listMessages).not.toHaveBeenCalled()
 await view.get('button').trigger('click')
 await flushPromises()
 expect(view.text()).toContain('上涨 1')
 expect(view.text()).toContain('未计入 2')
 expect(view.text()).toContain('触发 1 条')
 expect(view.text()).toContain('已核验 1 个')
 expect(view.text()).not.toContain('9%')
})
it('keeps verification visible when messages fail',async()=>{
 vi.mocked(listMessages).mockRejectedValueOnce(new Error())
 const view=render()
 await view.get('button').trigger('click')
 await flushPromises()
 expect(view.text()).toContain('提醒读取失败')
 expect(view.text()).toContain('已核验 1 个')
})
