import {mount,flushPromises} from '@vue/test-utils'
import {it,expect,vi} from 'vitest'
import {request} from '../../api/auth'
import StockContext from './StockContext.vue'
vi.mock('../../api/auth',()=>({request:vi.fn()}))
it('isolates errors, preserves results and clears on stock change',async()=>{
 const v=mount(StockContext,{props:{id:'SH600519'}})
 const buttons=v.findAll('button')
 expect(request).not.toHaveBeenCalled()
 vi.mocked(request).mockResolvedValueOnce({instrumentId:'SH600519',fetchedAt:'2026-12-15T00:00:00Z',items:[{articleId:'AN202612111832628858',title:'公司公告样本',date:'2026-12-14'}]}).mockRejectedValueOnce(new Error())
 await buttons[0]!.trigger('click')
 await buttons[1]!.trigger('click')
 await flushPromises()
 expect(v.text()).toContain('公司公告样本')
 expect(v.text()).toContain('重试')
 expect(v.get('a').attributes('href')).toContain('600519/AN202612111832628858')
 await v.setProps({id:'SZ000001'})
 expect(v.text()).not.toContain('公司公告样本')
})
