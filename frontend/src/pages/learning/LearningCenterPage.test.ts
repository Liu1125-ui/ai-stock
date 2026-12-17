import {flushPromises,mount} from '@vue/test-utils'
import {createMemoryHistory,createRouter} from 'vue-router'
import {expect,it} from 'vitest'
import LearningCenterPage from './LearningCenterPage.vue'

it('passes article and from query parameters to the catalog and refreshes recommendations after a risk quiz update',async()=>{
  const router=createRouter({history:createMemoryHistory(),routes:[
    {path:'/learn',component:LearningCenterPage},
    {path:'/help',component:{template:'<div/>'}},
  ]})
  await router.push('/learn?article=indicator-ma&from=%2Fmarket%2FSH600030%23indicator-guide')
  await router.isReady()
  const wrapper=mount(LearningCenterPage,{
    global:{
      plugins:[router],
      stubs:{
        LearningCatalogPanel:{props:['article','from','refreshKey'],template:'<div data-test="catalog-stub">{{ article }}|{{ from }}|{{ refreshKey }}</div>'},
        KnowledgeQuizPanel:{template:'<div data-test="quiz-stub"/>'},
        RiskQuizPanel:{template:'<div data-test="risk-stub"><button type="button" data-test="emit-updated" @click="$emit(\'updated\')">更新</button></div>'},
      },
    },
  })
  try{
    await flushPromises()
    expect(wrapper.get('[data-test="catalog-stub"]').text()).toBe('indicator-ma|/market/SH600030#indicator-guide|0')
    expect(wrapper.find('[data-test="quiz-stub"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="risk-stub"]').exists()).toBe(true)
    expect(wrapper.get('h1').text()).toContain('指标、行情与模拟规则')
    expect(wrapper.find('a[href="/help"]').exists()).toBe(true)
    await wrapper.get('[data-test="emit-updated"]').trigger('click')
    expect(wrapper.get('[data-test="catalog-stub"]').text()).toBe('indicator-ma|/market/SH600030#indicator-guide|1')
  }finally{wrapper.unmount()}
})

it('omits article and from when the route has no query values',async()=>{
  const router=createRouter({history:createMemoryHistory(),routes:[{path:'/learn',component:LearningCenterPage}]})
  await router.push('/learn')
  await router.isReady()
  const wrapper=mount(LearningCenterPage,{
    global:{
      plugins:[router],
      stubs:{
        LearningCatalogPanel:{props:['article','from','refreshKey'],template:'<div data-test="catalog-stub">{{ article ?? \'none\' }}|{{ from ?? \'none\' }}|{{ refreshKey }}</div>'},
        KnowledgeQuizPanel:true,
        RiskQuizPanel:true,
      },
    },
  })
  try{
    await flushPromises()
    expect(wrapper.get('[data-test="catalog-stub"]').text()).toBe('none|none|0')
  }finally{wrapper.unmount()}
})
