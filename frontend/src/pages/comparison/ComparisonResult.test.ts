import {expect,it} from 'vitest'
import {mount} from '@vue/test-utils'
import ComparisonResult from './ComparisonResult.vue'
import {result} from './fixtures'
it('shows fixed ranges formula and unavailable volume without inventing zero',()=>{const wrapper=mount(ComparisonResult,{props:{result},global:{stubs:{ComparisonChart:true}}});expect(wrapper.text()).toContain('数据截至 2026-10-09');expect(wrapper.text()).toContain('后复权');expect(wrapper.text()).toContain('252');expect(wrapper.text()).toContain('成交量缺失');expect(wrapper.text()).toContain('2026-07-10');expect(wrapper.text()).toContain('历史快照');wrapper.unmount()})
