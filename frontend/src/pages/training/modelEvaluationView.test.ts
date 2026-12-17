import {expect,it} from 'vitest'
import {applicabilityNote,formatRatioPercent,maeDifference,percentUnits,periodLabel} from './modelEvaluationView'

it('converts ratio strings to percentages with four decimals without floating point',()=>{
  expect(formatRatioPercent('0.0145')).toBe('1.4500%')
  expect(formatRatioPercent('0.01457')).toBe('1.4570%')
  expect(formatRatioPercent('0.014599')).toBe('1.4599%')
  expect(formatRatioPercent('0.0145999')).toBe('1.4600%')
  expect(formatRatioPercent('1')).toBe('100.0000%')
  expect(formatRatioPercent('0')).toBe('0.0000%')
  expect(formatRatioPercent('-0.0125')).toBe('-1.2500%')
  expect(formatRatioPercent('-0.0000001')).toBe('0.0000%')
  expect(formatRatioPercent('0.000000000000000001')).toBe('0.0000%')
})

it('returns a dash for missing or malformed values',()=>{
  expect(formatRatioPercent(null)).toBe('—')
  expect(formatRatioPercent(undefined)).toBe('—')
  expect(formatRatioPercent('')).toBe('—')
  expect(formatRatioPercent('1.2.3')).toBe('—')
  expect(formatRatioPercent('abc')).toBe('—')
  expect(formatRatioPercent('0.1234567890123456789')).toBe('—')
  expect(percentUnits('1e-3')).toBeNull()
})

it('describes the gap to the baseline without judging quality',()=>{
  expect(maeDifference('0.0145','0.0145')).toBe('与基线相同')
  expect(maeDifference('0.0150','0.0145')).toBe('比基线高 0.0500 个百分点')
  expect(maeDifference('0.0140','0.0145')).toBe('比基线低 0.0500 个百分点')
  expect(maeDifference(null,'0.0145')).toBe('暂无对照数据')
})

it('explains insufficient samples and periods',()=>{
  expect(applicabilityNote(true)).toContain('样本不足')
  expect(applicabilityNote(false)).toContain('不判断优劣')
  expect(periodLabel('2025-01-02','2026-11-19')).toBe('2025-01-02 至 2026-11-19')
  expect(periodLabel(null,null)).toBe('—')
})
