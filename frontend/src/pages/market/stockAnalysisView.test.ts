import { describe, expect, it } from 'vitest'
import {
  buildSummaryView,
  evidenceRefLabel,
  humanizeAnalysisText,
  parseAnalysisClauses,
  splitRiskItems,
} from './stockAnalysisView'

describe('stockAnalysisView', () => {
  it('shortens verbose decimals without altering dates or identifiers', () => {
    const raw =
      'SH600006截至2026-12-21收盘价为4.650000元，RSI14为47.038396965338，DIF为0.012345，版本v1.2.3。'
    expect(humanizeAnalysisText(raw)).toBe(
      'SH600006截至2026-12-21收盘价为4.65元，RSI14为47.04，DIF为0.012，版本v1.2.3。',
    )
  })

  it('splits readout clauses into labeled takeaways and muted notes', () => {
    const clauses = parseAnalysisClauses(
      '均线位置方面，收盘价低于MA5均线（仅为该日位置关系）；动能指标方面，DIF高于DEA，MACD为正（单日关系，不能据此确认交叉事件）；强弱指标方面，RSI14为47.038396965338，处于常用中间观察区（阈值仅辅助理解，不是交易信号）。',
      true,
    )
    expect(clauses).toEqual([
      { label: '均线位置', main: '收盘价低于MA5均线', note: '仅为该日位置关系' },
      { label: '动能指标', main: 'DIF高于DEA，MACD为正', note: '单日关系，不能据此确认交叉事件' },
      {
        label: '强弱指标',
        main: 'RSI14为47.04，处于常用中间观察区',
        note: '阈值仅辅助理解，不是交易信号',
      },
    ])
  })

  it('maps uppercase evidence keys to readable Chinese labels', () => {
    expect(evidenceRefLabel('STOCK')).toBe('股票代码')
    expect(evidenceRefLabel('AS_OF')).toBe('行情截至')
    expect(evidenceRefLabel('CLOSE')).toBe('收盘价')
    expect(evidenceRefLabel('PRED_D3')).toBe('目标日D3')
    expect(evidenceRefLabel('PRED_P5')).toBe('参考价D5')
    expect(evidenceRefLabel('CUSTOM_KEY')).toBe('CUSTOM_KEY')
  })

  it('splits risk text into scannable bullet items', () => {
    expect(
      splitRiskItems('近期覆盖已核验，仍属于已保存日线而非实时行情；未复权历史价格可能受除权除息影响。'),
    ).toEqual([
      '近期覆盖已核验，仍属于已保存日线而非实时行情',
      '未复权历史价格可能受除权除息影响',
    ])
  })

  it('builds structured indicator summary cards from raw analysis facts', () => {
    const view = buildSummaryView({
      AS_OF: '2026-12-21',
      CLOSE: '4.650000元（历史未复权收盘价）',
      MA5: '4.721200元',
      MA5_STATE: '收盘价低于MA5均线（仅为该日位置关系）',
      MA10: '指标样本不足',
      MA10_STATE: '指标样本不足',
      DIF: '0.01234',
      DEA: '0.00891',
      MACD: '0.00686',
      MACD_STATE: 'DIF高于DEA，MACD为正（单日关系，不能据此确认交叉事件）',
      RSI14: '47.038396965338',
      RSI_STATE: 'RSI14为47.038396965338，处于常用中间观察区（阈值仅辅助理解，不是交易信号）',
    })
    expect(view.close).toEqual({
      value: '4.65',
      raw: '4.650000元（历史未复权收盘价）',
      asOf: '2026-12-21',
    })
    expect(view.ma?.badge).toBe('收盘价低于 MA5')
    expect(view.ma?.chips).toHaveLength(2)
    expect(view.ma?.chips[0].value).toBe('4.72')
    expect(view.ma?.chips[1].value).toBe('样本不足')
    expect(view.macd?.badge).toBe('DIF 高于 DEA')
    expect(view.macd?.subBadge).toBe('MACD 为正')
    expect(view.macd?.items[0].value).toBe('0.012')
    expect(view.rsi?.value).toBe('47.04')
    expect(view.rsi?.badge).toBe('中间观察区')
    expect(view.rsi?.percent).toBeCloseTo(47.04, 1)
  })
})
