import {expect,it} from 'vitest'
import {categoryLabel,filterArticles,formatAttemptTime,resolveReturnPath,trimPercent} from './learningCenter'
import type {LearningArticle} from '../../api/learning'

const articles: LearningArticle[]=[
  {
    id:'indicator-ma',category:'INDICATOR',title:'MA 移动平均线',keywords:['MA5','均线'],summary:'观察一段时间的平均价格。',
    sections:[{heading:'怎么读',text:'停牌日跳过，样本不足显示为空。'},{heading:'口径',text:'最近 5/10/20 个有效交易日收盘价简单平均。'}],
  },
  {
    id:'indicator-macd',category:'INDICATOR',title:'MACD 趋势与动能',keywords:['DIF','DEA'],summary:'比较两条指数移动平均线的差距。',
    sections:[{heading:'怎么读',text:'反映趋势变化，具有滞后性。'}],
  },
  {
    id:'simulation-ledger',category:'SIMULATION',title:'模拟交易记录',keywords:['账本','T+1'],summary:'按成交顺序记录模拟买卖与费用。',
    sections:[{heading:'规则',text:'A 股当日买入不可卖出。'}],
  },
]

it('filters by multiple space-separated terms across title, keywords, summary and body, ignoring case',()=>{
  expect(filterArticles(articles,{query:'macd 滞后'}).map(item=>item.id)).toEqual(['indicator-macd'])
  expect(filterArticles(articles,{query:'  t+1   买入  '}).map(item=>item.id)).toEqual(['simulation-ledger'])
  expect(filterArticles(articles,{query:'收盘价 简单'}).map(item=>item.id)).toEqual(['indicator-ma'])
  expect(filterArticles(articles,{query:'不存在的词'})).toEqual([])
})

it('filters by category, favorites only and combinations',()=>{
  expect(filterArticles(articles,{category:'INDICATOR'}).map(item=>item.id)).toEqual(['indicator-ma','indicator-macd'])
  expect(filterArticles(articles,{favoritesOnly:true,favoriteIds:['indicator-macd']}).map(item=>item.id)).toEqual(['indicator-macd'])
  expect(filterArticles(articles,{category:'SIMULATION',favoritesOnly:true,favoriteIds:['indicator-macd']})).toEqual([])
  expect(filterArticles(articles,{query:'',category:'ALL'})).toHaveLength(3)
})

it('accepts only same-site absolute return paths and rejects open redirects',()=>{
  expect(resolveReturnPath('/market/SH600030#indicator-guide')).toBe('/market/SH600030#indicator-guide')
  expect(resolveReturnPath('/learn?article=indicator-ma')).toBe('/learn?article=indicator-ma')
  expect(resolveReturnPath('//evil.example/path')).toBeNull()
  expect(resolveReturnPath('https://evil.example')).toBeNull()
  expect(resolveReturnPath('market/SH600030')).toBeNull()
  expect(resolveReturnPath('javascript:alert(1)')).toBeNull()
  expect(resolveReturnPath('/ok\nInjected')).toBeNull()
  expect(resolveReturnPath('/'+'a'.repeat(2000))).toBeNull()
  expect(resolveReturnPath(undefined)).toBeNull()
  expect(resolveReturnPath(12)).toBeNull()
})

it('trims server percent decimals without changing non-decimal text and formats times in Shanghai',()=>{
  expect(trimPercent('87.5000')).toBe('87.5')
  expect(trimPercent('100.0000')).toBe('100')
  expect(trimPercent('50.0000')).toBe('50')
  expect(trimPercent('0.0000')).toBe('0')
  expect(trimPercent('—')).toBe('—')
  const time=formatAttemptTime('2026-12-16T01:05:00Z')
  expect(time).toContain('2026-12-16')
  expect(time).toContain('09:05')
  expect(formatAttemptTime('')).toBe('—')
  expect(formatAttemptTime('not-a-date')).toBe('not-a-date')
  expect(categoryLabel([{id:'INDICATOR',label:'指标'}],'INDICATOR')).toBe('指标')
  expect(categoryLabel([], 'UNKNOWN')).toBe('其他')
})
