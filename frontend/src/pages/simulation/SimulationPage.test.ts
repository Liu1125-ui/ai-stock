import {mount,flushPromises} from '@vue/test-utils'
import {beforeEach,it,expect,vi} from 'vitest'
import {createRouter,createMemoryHistory} from 'vue-router'
import {defineComponent,h} from 'vue'
import SimulationPage from './SimulationPage.vue'
import {useAuthStore} from '../../stores/auth'

const store=vi.hoisted(()=>({profile:{userId:'11111111-1111-1111-1111-111111111111'} as {userId:string}|null}))
vi.mock('../../stores/auth',async()=>{const {reactive}=await import('vue');const state=reactive(store);return {useAuthStore:()=>state}})
vi.mock('../../components/SimBook.vue',()=>({default:defineComponent({props:['owner','initialOpen'],setup:props=>()=>h('div',{'data-test':'stub-book','data-owner':props.owner,'data-open':String(props.initialOpen)},'账本 '+props.owner)})}))
vi.mock('./SimulationReview.vue',()=>({default:defineComponent({props:['owner','focusPrediction'],setup:props=>()=>h('div',{'data-test':'stub-review','data-owner':props.owner,'data-focus':props.focusPrediction??''},'复盘 '+props.owner)})}))

function makeRouter(){
 return createRouter({history:createMemoryHistory(),routes:[
  {path:'/simulation',component:SimulationPage},
  {path:'/portfolio',component:{template:'<div/>'}},
  {path:'/predictions',component:{template:'<div/>'}},
 ]})
}
beforeEach(()=>{vi.mocked(useAuthStore).mockClear;store.profile={userId:'11111111-1111-1111-1111-111111111111'}})

it('shares one ledger by tab and isolates account data when switching users',async()=>{
 const router=makeRouter()
 await router.push('/simulation');await router.isReady()
 const w=mount(SimulationPage,{global:{plugins:[router]}})
 await flushPromises()
 expect(w.get('[data-test="stub-book"]').attributes('data-owner')).toBe('11111111-1111-1111-1111-111111111111')
 expect(w.get('[data-test="stub-book"]').attributes('data-open')).toBe('true')
 expect(w.get('[data-test="tab-simulation-book"]').attributes('aria-selected')).toBe('true')
 await w.get('[data-test="tab-simulation-review"]').trigger('click')
 await flushPromises()
 expect(router.currentRoute.value.query.tab).toBe('review')
 expect(w.get('[data-test="stub-review"]').attributes('data-owner')).toBe('11111111-1111-1111-1111-111111111111')
 // 切换账号：两个视图按 owner 重新挂载，不保留上一账号组件实例。
 ;(useAuthStore() as unknown as {profile:{userId:string}}).profile={userId:'22222222-2222-2222-2222-222222222222'}
 await flushPromises()
 expect(w.get('[data-test="stub-review"]').attributes('data-owner')).toBe('22222222-2222-2222-2222-222222222222')
 expect(w.text()).not.toContain('11111111-1111-1111-1111-111111111111')
 w.unmount()
})

it('opens the review tab focused on the recorded prediction from a deep link',async()=>{
 const focus='33333333-3333-3333-3333-333333333333'
 const router=makeRouter()
 await router.push('/simulation?tab=review&predictionId='+focus);await router.isReady()
 const w=mount(SimulationPage,{global:{plugins:[router]}})
 await flushPromises()
 expect(w.get('[data-test="tab-simulation-review"]').attributes('aria-selected')).toBe('true')
 const review=w.get('[data-test="stub-review"]')
 expect(review.attributes('data-focus')).toBe(focus)
 await w.get('[data-test="tab-simulation-book"]').trigger('click')
 await flushPromises()
 expect(router.currentRoute.value.query.tab).toBe('book')
 expect(w.find('[data-test="stub-book"]').exists()).toBe(true)
 w.unmount()
})
