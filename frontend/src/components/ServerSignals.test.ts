import {it,vi,expect} from 'vitest'
import {mount,flushPromises} from '@vue/test-utils'
import {request} from '../api/auth'
import ServerSignals from './ServerSignals.vue'
vi.mock('../api/auth',()=>({request:vi.fn()}))
it('never subscribes on mount and preserves the selected target',async()=>{
 vi.mocked(request).mockResolvedValue({subscriptions:[],signals:[]})
 const w=mount(ServerSignals,{props:{stock:'SH600030'}})
 await flushPromises()
 expect(request).toHaveBeenCalledTimes(1)
 expect(request).toHaveBeenCalledWith('/alerts/technical','GET',undefined)
 await w.findAll('button')[1]!.trigger('click')
 expect(request).toHaveBeenLastCalledWith('/alerts/technical','POST',{id:'SH600030',enabled:true})
 w.unmount()
})
