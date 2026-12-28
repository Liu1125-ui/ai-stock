import {createApp} from 'vue'
import {expect,it} from 'vitest'
import {elementComponents,installElement} from './element'

const templates=import.meta.glob('./**/*.vue',{query:'?raw',import:'default',eager:true}) as Record<string,string>

it('registers every Element Plus tag used by a Vue template',()=>{
 const used=new Set<string>()
 for(const source of Object.values(templates)){
  for(const match of source.matchAll(/<(el-[a-z0-9-]+)(?=[\s/>])/g))used.add(match[1]!)
 }
 expect(used.size).toBeGreaterThan(0)
 expect([...used].filter(tag=>!(tag in elementComponents))).toEqual([])
})

it('installs the registered components and the loading directive',()=>{
 const app=createApp({})
 installElement(app)
 for(const [name,component] of Object.entries(elementComponents)){
  expect(app.component(name)).toBe(component)
 }
 expect(app.directive('loading')).toBeTruthy()
})
