import {expect,it,vi} from 'vitest'
import {mount,flushPromises} from '@vue/test-utils'
import ComparisonHistory from './ComparisonHistory.vue'
import {comparisonHistory} from '../../api/comparisons'
import {summaries} from '../../api/market'
vi.mock('../../api/comparisons',()=>({comparisonHistory:vi.fn()}))
vi.mock('../../api/market',()=>({summaries:vi.fn(async()=>[])}))
it('passes exact string cursors and keeps prior rows on next-page failure',async()=>{vi.mocked(comparisonHistory).mockResolvedValueOnce({items:[{comparisonId:'one',createdAt:'2026-10-13',stocks:[],requestedRange:{from:'2026-07-09',to:'2026-10-09'},actualRange:null}],upper:'9007199254740999',nextBefore:'9007199254740993'}).mockRejectedValueOnce(new Error('历史暂不可用'));const w=mount(ComparisonHistory);await flushPromises();await w.get('[data-test="history-next"]').trigger('click');await flushPromises();expect(comparisonHistory).toHaveBeenLastCalledWith('9007199254740993','9007199254740999');expect(w.text()).toContain('2026-10-13');expect(w.text()).toContain('历史暂不可用');w.unmount()})

it('keeps the fixed upper when navigating back to page one',async()=>{vi.mocked(comparisonHistory).mockReset();const first={items:[],upper:'9007199254740999',nextBefore:'9007199254740993'};vi.mocked(comparisonHistory).mockResolvedValueOnce(first).mockResolvedValueOnce({...first,nextBefore:null}).mockResolvedValueOnce(first).mockResolvedValueOnce({...first,nextBefore:null});const w=mount(ComparisonHistory);await flushPromises();await w.get('[data-test="history-next"]').trigger('click');await flushPromises();await w.findAll('button').find(b=>b.text()==='上一页')!.trigger('click');await flushPromises();expect(comparisonHistory).toHaveBeenLastCalledWith(undefined,first.upper);await w.get('[data-test="history-next"]').trigger('click');await flushPromises();expect(comparisonHistory).toHaveBeenLastCalledWith(first.nextBefore,first.upper);w.unmount()})

it('displays verified Chinese stock names alongside codes and formats UTC timestamps',async()=>{
 vi.mocked(comparisonHistory).mockResolvedValueOnce({items:[{comparisonId:'c1',createdAt:'2026-12-22T06:42:08.331721749Z',stocks:[{instrumentId:'SH600000'},{instrumentId:'SH600007'}],requestedRange:{from:'2026-09-21',to:'2026-12-21'},actualRange:null}] as never,upper:'1',nextBefore:null})
 vi.mocked(summaries).mockResolvedValueOnce([{instrumentId:'SH600000',displayName:'浦发银行',displayNameVerified:true},{instrumentId:'SH600007',displayName:'中国国贸',displayNameVerified:true}] as never)
 const w=mount(ComparisonHistory)
 await flushPromises()
 expect(w.text()).toContain('浦发银行（SH600000） / 中国国贸（SH600007）')
 expect(w.text()).toContain('2026年12月22日 14:42')
 expect(w.text()).not.toContain('2026-12-22T06:42:08')
 w.unmount()
})
