import {expect,it,vi} from 'vitest'
import {mount,flushPromises} from '@vue/test-utils'
import ComparisonHistory from './ComparisonHistory.vue'
import {comparisonHistory} from '../../api/comparisons'
vi.mock('../../api/comparisons',()=>({comparisonHistory:vi.fn()}))
it('passes exact string cursors and keeps prior rows on next-page failure',async()=>{vi.mocked(comparisonHistory).mockResolvedValueOnce({items:[{comparisonId:'one',createdAt:'2026-10-13',stocks:[],requestedRange:{from:'2026-07-09',to:'2026-10-09'},actualRange:null}],upper:'9007199254740999',nextBefore:'9007199254740993'}).mockRejectedValueOnce(new Error('历史暂不可用'));const w=mount(ComparisonHistory);await flushPromises();await w.get('[data-test="history-next"]').trigger('click');await flushPromises();expect(comparisonHistory).toHaveBeenLastCalledWith('9007199254740993','9007199254740999');expect(w.text()).toContain('2026-10-13');expect(w.text()).toContain('历史暂不可用');w.unmount()})
