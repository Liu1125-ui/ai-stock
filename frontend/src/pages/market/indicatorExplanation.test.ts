import {expect,it} from 'vitest'
import {INDICATOR_TEXTS,indicatorTexts} from './indicatorExplanation'

it('keeps separate plain and professional static explanations for MA, MACD and RSI',()=>{
  expect(INDICATOR_TEXTS.map(item=>item.id)).toEqual(['ma','macd','rsi'])
  expect(INDICATOR_TEXTS.map(item=>item.articleId)).toEqual(['indicator-ma','indicator-macd','indicator-rsi'])
  const plain=indicatorTexts('PLAIN')
  const pro=indicatorTexts('PRO')
  expect(plain).toHaveLength(3)
  expect(pro).toHaveLength(3)
  expect(plain.map(item=>item.id)).toEqual(['ma','macd','rsi'])
  for(let index=0;index<plain.length;index++){
    expect(plain[index]!.text).not.toBe(pro[index]!.text)
    expect(plain[index]!.name).toBe(pro[index]!.name)
  }
  expect(plain[0]!.text).toContain('平均分')
  expect(pro[0]!.text).toContain('简单移动平均')
  expect(plain[1]!.text).toContain('赛跑')
  expect(pro[1]!.text).toContain('DIF')
  expect(plain[2]!.text).toContain('0 到 100')
  expect(pro[2]!.text).toContain('RSI14')
  expect(pro[2]!.text).toContain('不保证未来方向')
})
