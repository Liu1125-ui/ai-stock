import {mount} from '@vue/test-utils'
import {it,expect} from 'vitest'
import PredictionExample from './PredictionExample.vue'

it('shows a complete offline example and the losing baseline comparison without account access',async()=>{
 const w=mount(PredictionExample)
 expect(w.find('table').exists()).toBe(false)
 await w.get('button').trigger('click')
 expect(w.text()).toContain('已核验 5/5')
 expect(w.text()).toContain('模型平均误差更大')
 expect(w.findAll('tbody tr')).toHaveLength(5)
 expect(w.findAll('[data-actual-point]')).toHaveLength(5)
 expect(w.get('polyline').attributes('stroke-dasharray')).toBeTruthy()
 expect(w.get('tbody tr').text()).toContain('25.805502')
 await w.get('button').trigger('click')
 expect(w.find('table').exists()).toBe(false)
 w.unmount()
})
