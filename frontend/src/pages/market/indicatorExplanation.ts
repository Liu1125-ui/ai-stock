export type ExplanationStyle = 'PLAIN' | 'PRO'

export interface IndicatorText {
  id: string
  articleId: string
  name: string
  plain: string
  professional: string
}

export const INDICATOR_TEXTS: IndicatorText[] = [
  {
    id: 'ma',
    articleId: 'indicator-ma',
    name: 'MA · 移动平均线',
    plain: '把最近 5、10 或 20 个有成交交易日的收盘价加在一起取平均，就像给价格算一段时间的“平均分”，用来观察价格重心是慢慢抬高还是走低。',
    professional: 'MA5/MA10/MA20 为最近 5/10/20 个有效交易日收盘价的简单移动平均；停牌日跳过，样本不足显示不可用。均线存在滞后性，只描述历史价格，不构成买卖信号。',
  },
  {
    id: 'macd',
    articleId: 'indicator-macd',
    name: 'MACD · 趋势与动能',
    plain: '可以把它想成两条不同速度的价格平均线在“赛跑”，它们的差距变大或变小，帮助观察近期走势的劲头；它反映的是已经发生的变化，不是预测明天涨跌的水晶球。',
    professional: 'MACD 默认参数为 12、26、9：DIF 为 12 日与 26 日指数移动平均线之差，DEA 为 DIF 的 9 期信号线，柱体为二者差值。指标具有滞后性，只描述趋势与动能，不是交易指令。',
  },
  {
    id: 'rsi',
    articleId: 'indicator-rsi',
    name: 'RSI · 相对强弱指标',
    plain: '用一个 0 到 100 的分数表示最近一段时间里“上涨的力量”和“下跌的力量”谁更强。分数越高说明近期上涨相对更猛，但高并不代表马上会跌，低也不代表马上会涨。',
    professional: 'RSI14 以 14 日周期平滑计算相对强弱指标，取值范围 0–100；数值越高表示近期上涨幅度相对越大。该指标仅刻画历史强弱，不保证未来方向，应结合行情日期与样本口径解读。',
  },
]

export function indicatorTexts(style: ExplanationStyle): {id: string; articleId: string; name: string; text: string}[] {
  return INDICATOR_TEXTS.map(item => ({
    id: item.id,
    articleId: item.articleId,
    name: item.name,
    text: style === 'PLAIN' ? item.plain : item.professional,
  }))
}
