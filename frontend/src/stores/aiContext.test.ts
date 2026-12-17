import {beforeEach,describe,expect,it} from 'vitest'
import {clearAiContext,clearAiContexts,currentAiContext,setAiContext} from './aiContext'

describe('AI 记录上下文',()=>{
 beforeEach(()=>{clearAiContexts();sessionStorage.clear()})
 it('stores only record locator fields per account and isolates accounts',()=>{
  setAiContext('user-a',{kind:'PREDICTION',label:'预测记录 · SH600030',route:'/market/SH600030/predict',recordId:'pred-1',updatedAt:'2026-12-16T00:00:00.000Z'})
  expect(currentAiContext('user-a')).toMatchObject({kind:'PREDICTION',recordId:'pred-1',route:'/market/SH600030/predict'})
  expect(currentAiContext('user-b')).toBeNull()
  const stored=JSON.parse(sessionStorage.getItem('aistock:ai-context:user-a')||'{}')
  expect(Object.keys(stored).sort()).toEqual(['kind','label','recordId','route','updatedAt','userId'])
  expect(JSON.stringify(stored)).not.toContain('question')
 })
 it('clears one account or all accounts and rejects unsafe input',()=>{
  setAiContext('user-a',{kind:'STOCK_ANALYSIS',label:'行情分析',route:'/market/SH600030',recordId:'analysis-1',updatedAt:'2026-12-16T00:00:00.000Z'})
  setAiContext('user-b',{kind:'COMPARISON',label:'股票对比',route:'/comparisons',recordId:'comparison-1',updatedAt:'2026-12-16T00:00:00.000Z'})
  clearAiContext('user-a')
  expect(currentAiContext('user-a')).toBeNull();expect(currentAiContext('user-b')).not.toBeNull()
  setAiContext('user-a',{kind:'PORTFOLIO',label:'持仓估值',route:'//evil.example',recordId:'analysis-1',updatedAt:'2026-12-16T00:00:00.000Z'})
  expect(currentAiContext('user-a')).toBeNull()
  setAiContext('user-a',{kind:'STOCK_ANALYSIS',label:'x'.repeat(120),route:'/market/SH600030',recordId:'analysis-1',updatedAt:'2026-12-16T00:00:00.000Z'})
  expect(currentAiContext('user-a')?.label.length).toBe(80)
  clearAiContexts()
  expect(sessionStorage.length).toBe(0)
 })
})
