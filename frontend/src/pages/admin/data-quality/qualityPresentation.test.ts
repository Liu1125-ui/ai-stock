import {it,expect} from 'vitest'
import {MARKET_OPTIONS,REASON_ORDER,shanghaiToday,defaultQualityQuery,validateQualityQuery,formatCoverage,coverageWidth,formatQueriedAt,marketLabel,reasonLabel,reasonNote} from './qualityPresentation'
import {report,emptyReport} from './marketQualityFixtures'

it('derives the Shanghai calendar day and defaults to SH today',()=>{
  expect(shanghaiToday(new Date('2026-10-21T16:30:00Z'))).toBe('2026-10-22')
  expect(shanghaiToday(new Date('2026-10-22T15:59:59Z'))).toBe('2026-10-22')
  expect(shanghaiToday(new Date('2026-10-22T16:00:00Z'))).toBe('2026-10-23')
  expect(defaultQualityQuery(new Date('2026-10-22T04:00:00Z'))).toEqual({market:'SH',date:'2026-10-21'})
  expect(defaultQualityQuery(new Date('2026-10-22T13:00:00Z'))).toEqual({market:'SH',date:'2026-10-22'})
})
it('validates market, calendar date and the Shanghai-today upper bound',()=>{
  const now=new Date('2026-10-22T04:00:00Z')
  expect(validateQualityQuery({market:'SH',date:'2026-10-22'},now)).toBe('')
  expect(validateQualityQuery({market:'SZ',date:'2026-10-21'},now)).toBe('')
  expect(validateQualityQuery({market:'HK',date:'2000-01-01'},now)).toBe('')
  expect(validateQualityQuery({market:'US',date:'2026-10-22'},now)).toContain('请选择市场')
  for(const date of ['','2026-2-3','2026-02-30','2026-13-01','not-a-date','2026-10-22T00:00:00','0999-12-31'])
    expect(validateQualityQuery({market:'SH',date},now),date).not.toBe('')
  expect(validateQualityQuery({market:'SH',date:'2026-10-23'},now)).toContain('不能晚于上海今天（2026-10-22）')
  expect(validateQualityQuery({market:'SH',date:'2026-10-23'},new Date('2026-10-22T16:00:00Z'))).toBe('')
})
it('never renders empty-market coverage as 100 percent',()=>{
  expect(formatCoverage(emptyReport())).toBe('无法计算')
  expect(formatCoverage(report())).toBe('33.33%')
  expect(formatCoverage({coveragePercent:0})).toBe('0.00%')
  expect(formatCoverage({coveragePercent:100})).toBe('100.00%')
  expect(coverageWidth(emptyReport())).toBe('0%')
  expect(coverageWidth(report())).toBe('33.33%')
  expect(coverageWidth({coveragePercent:150})).toBe('100%')
  expect(coverageWidth({coveragePercent:-5})).toBe('0%')
})
it('labels markets and all four reason codes with their definitions',()=>{
  expect(MARKET_OPTIONS.map(x=>x.value)).toEqual(['SH','SZ','HK'])
  expect(marketLabel('SH')).toBe('沪市 SH')
  expect(marketLabel('HK')).toBe('港股 HK')
  expect(REASON_ORDER).toEqual(['NO_AVAILABLE_VERSION','NO_BAR','SUSPENDED','INVALID_BAR'])
  expect(reasonLabel('NO_AVAILABLE_VERSION')).toBe('无可用版本')
  expect(reasonLabel('NO_BAR')).toBe('当日无行情')
  expect(reasonLabel('SUSPENDED')).toBe('当日停牌')
  expect(reasonLabel('INVALID_BAR')).toBe('当日行情无效')
  expect(reasonLabel('OTHER')).toBe('未识别原因')
  for(const code of REASON_ORDER)expect(reasonNote(code)).not.toBe('')
  expect(reasonNote('OTHER')).toContain('未知原因')
})
it('formats query time in Shanghai and degrades safely',()=>{
  expect(formatQueriedAt('2026-10-22T04:00:00Z')).toMatch(/2026.*10.*22.*12:00:00/)
  expect(formatQueriedAt(null)).toBe('—')
  expect(formatQueriedAt('bad')).toBe('时间不可用')
})

it('uses Friday for Sunday across a year boundary',()=>{
 expect(defaultQualityQuery(new Date('2023-01-01T04:00:00Z')).date).toBe('2022-12-30')
})
