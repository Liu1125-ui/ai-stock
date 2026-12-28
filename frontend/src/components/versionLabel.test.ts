import { expect, it } from 'vitest'
import {
  compareRuleLabel,
  executionRuleLabel,
  feePpmLabel,
  humanizeBacktestWarning,
  marketVersionLabel,
  quizVersionLabel,
  shortVersionId,
} from './versionLabel'

it('shortens UUID-like version IDs while preserving short IDs', () => {
  expect(shortVersionId('22c92cb7-6635-4693-b016-85bcd76935d5')).toBe('22c92cb7…')
  expect(shortVersionId('v-test-1')).toBe('v-test-1')
  expect(shortVersionId(null)).toBe('未记录')
})

it('formats market version, rule codes, fee ppm and warning text for humans', () => {
  expect(marketVersionLabel('22c92cb7-6635-4693-b016-85bcd76935d5', '2026-12-18')).toBe('截至 2026-12-18（编号 22c92cb7）')
  expect(marketVersionLabel('22c92cb7-6635-4693-b016-85bcd76935d5')).toBe('编号 22c92cb7')
  expect(executionRuleLabel('next-open-lot100-t1-ext-v2')).toBe('次日开盘成交 · 100股整手 · T+1（含涨跌停/风控）')
  expect(compareRuleLabel('backtest-compare-v1')).toBe('同口径对比规则（第 1 版）')
  expect(quizVersionLabel('risk-quiz-v1')).toBe('第 1 版')
  expect(quizVersionLabel('risk-quiz-v2')).toBe('第 2 版')
  expect(quizVersionLabel('quiz-v0')).toBe('第 0 版')
  expect(quizVersionLabel('quiz-v1')).toBe('第 1 版')
  expect(quizVersionLabel(null)).toBe('未记录')
  expect(feePpmLabel(250)).toBe('万分之 2.5')
  expect(feePpmLabel(5000)).toBe('千分之 5')
  expect(feePpmLabel(200)).toBe('万分之 2')
  expect(feePpmLabel(500)).toBe('万分之 5')
  expect(humanizeBacktestWarning('按常规板块估算 CURRENT_NAME_ESTIMATE，不含 ST')).toBe('按常规板块估算 按当前证券简称估算，不含 ST')
})
