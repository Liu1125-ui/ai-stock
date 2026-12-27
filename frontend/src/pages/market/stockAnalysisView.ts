import { formatDecimal } from '../../components/market/format'

export interface AnalysisClause {
  label: string
  main: string
  note: string
}

export type ToneKind = 'info' | 'muted' | 'caution' | 'neutral'

export interface IndicatorChip {
  label: string
  value: string
  raw: string
  relation: string
  tone: ToneKind
}

export interface AnalysisSummaryView {
  close: {
    value: string
    raw: string
    asOf: string
  } | null
  ma: {
    badge: string
    tone: ToneKind
    chips: IndicatorChip[]
  } | null
  macd: {
    badge: string
    subBadge: string
    tone: ToneKind
    items: { label: string; value: string; raw: string }[]
  } | null
  rsi: {
    value: string
    raw: string
    badge: string
    tone: ToneKind
    percent: number | null
  } | null
}

const KNOWN_LABELS = /^(均线位置|动能指标|强弱指标|趋势判断|预测走势|预测结果|预测验证|核验进度|模型误差|风险提示|新鲜度限制|价格口径|数据来源|样本限制)[：:，,]\s*(.+)$/
const ASPECT_LABEL = /^([\u4e00-\u9fa5A-Za-z0-9]{2,8})方面[：:，,]\s*(.+)$/
const TRAILING_NOTE = /^([\s\S]+?)\s*[（(]([^（）()]{4,})[）)]([。；]?)$/

const REF_LABELS: Record<string, string> = {
  STOCK: '股票代码',
  RANGE_FROM: '起始日期',
  RANGE_TO: '结束日期',
  AS_OF: '行情截至',
  CLOSE: '收盘价',
  MA5: 'MA5',
  MA10: 'MA10',
  MA20: 'MA20',
  MA5_STATE: 'MA5位置',
  MA10_STATE: 'MA10位置',
  MA20_STATE: 'MA20位置',
  DIF: 'DIF',
  DEA: 'DEA',
  MACD: 'MACD',
  MACD_STATE: 'MACD关系',
  RSI14: 'RSI14',
  RSI_STATE: 'RSI14区间',
  FRESHNESS_LIMIT: '数据时效说明',
  BASIS_LIMIT: '复权口径说明',
  PRED_ORIGIN_DATE: '预测原点',
  PRED_TREND: '预测走势',
  PRED_RELATIVE_ORIGIN: '相对原点变化',
  PRED_VERIFICATION: '核验进度',
  PRED_LIMIT: '预测限制说明',
  PRED_CONTEXT_RELATION: '行情与预测关系',
  PRED_MODEL: '预测模型',
}

export function evidenceRefLabel(ref: string): string {
  const clean = ref.trim()
  if (REF_LABELS[clean]) return REF_LABELS[clean]
  const dayMatch = /^PRED_D([1-5])$/.exec(clean)
  if (dayMatch) return `目标日D${dayMatch[1]}`
  const priceMatch = /^PRED_P([1-5])$/.exec(clean)
  if (priceMatch) return `参考价D${priceMatch[1]}`
  return clean
}

function roundForReadability(raw: string): string {
  const num = Number(raw)
  if (!Number.isFinite(num)) return raw
  if (num === 0) return '0.00'
  if (Math.abs(num) < 1) {
    const three = formatDecimal(raw, 3)
    return three === '0.000' ? formatDecimal(raw, 4) : three
  }
  return formatDecimal(raw, 2)
}

/** 仅用于展示层的长小数收短，不修改接口原始数值或分析依据中的精确值。 */
export function humanizeAnalysisText(text: string): string {
  return text.replace(
    /(?<![A-Za-z0-9_.])(-?\d+\.\d{3,})(?![A-Za-z0-9_.])/g,
    (match) => roundForReadability(match),
  )
}

export function formatAnalysisPrice(raw?: string | null): string {
  if (!raw) return '—'
  const match = /-?\d+(?:\.\d+)?/.exec(raw)
  if (!match) return raw
  return formatDecimal(match[0], 2)
}

function formatMacdNumber(raw?: string | null): string {
  if (!raw || !/^-?\d+(?:\.\d+)?$/.test(raw)) return ''
  const num = Number(raw)
  if (!Number.isFinite(num)) return raw
  if (num === 0) return '0.000'
  const three = formatDecimal(raw, 3)
  return three === '0.000' && Math.abs(num) < 0.001 ? formatDecimal(raw, 4) : three
}

export function parseAnalysisClauses(text: string, allowLabelSplit: boolean): AnalysisClause[] {
  const cleaned = text.trim()
  if (!cleaned) return []
  const parts = cleaned
    .split(/[；;]/)
    .map((part) => part.trim())
    .filter(Boolean)

  return parts.map((rawPart) => {
    let label = ''
    let body = rawPart
    if (allowLabelSplit) {
      const aspect = ASPECT_LABEL.exec(body)
      if (aspect) {
        label = aspect[1]
        body = aspect[2].trim()
      } else {
        const known = KNOWN_LABELS.exec(body)
        if (known) {
          label = known[1]
          body = known[2].trim()
        }
      }
    }

    let note = ''
    const trailing = TRAILING_NOTE.exec(body)
    if (trailing) {
      body = trailing[1].trim() + (allowLabelSplit ? '' : trailing[3] || '')
      note = trailing[2].trim()
    } else if (allowLabelSplit) {
      body = body.replace(/[。]+$/, '').trim()
    }

    return {
      label,
      main: humanizeAnalysisText(body),
      note: humanizeAnalysisText(note),
    }
  })
}

export function splitRiskItems(text: string): string[] {
  const cleaned = text.trim()
  if (!cleaned) return []
  return cleaned
    .split(/[；;。]+/)
    .map((part) => humanizeAnalysisText(part.trim()))
    .filter(Boolean)
}

function extractLeadingNumber(raw?: string | null): string | null {
  if (!raw) return null
  const match = /-?\d+(?:\.\d+)?/.exec(raw)
  return match ? match[0] : null
}

function parseMaRelation(state?: string): { relation: string; tone: ToneKind } {
  if (!state || state.includes('样本不足')) return { relation: '样本不足', tone: 'muted' }
  if (state.includes('高于')) return { relation: '高于', tone: 'info' }
  if (state.includes('低于')) return { relation: '低于', tone: 'caution' }
  if (state.includes('等于')) return { relation: '持平', tone: 'neutral' }
  return { relation: '', tone: 'neutral' }
}

export function buildSummaryView(facts: Record<string, string> | undefined | null): AnalysisSummaryView {
  if (!facts) return { close: null, ma: null, macd: null, rsi: null }

  const closeNum = extractLeadingNumber(facts.CLOSE)
  const close = closeNum
    ? {
        value: formatDecimal(closeNum, 2),
        raw: facts.CLOSE,
        asOf: facts.AS_OF || '',
      }
    : null

  const maChips: IndicatorChip[] = (['MA5', 'MA10', 'MA20'] as const)
    .map((key): IndicatorChip | null => {
      const raw = facts[key]
      const state = facts[`${key}_STATE`]
      if (!raw && !state) return null
      const num = extractLeadingNumber(raw)
      const { relation, tone } = parseMaRelation(state)
      return {
        label: key,
        value: num ? formatDecimal(num, 2) : '样本不足',
        raw: raw || state || '',
        relation,
        tone,
      }
    })
    .filter((chip): chip is IndicatorChip => chip !== null)

  const maPrimary = maChips.find((c) => c.relation && c.relation !== '样本不足')
  const ma = maChips.length
    ? {
        badge: maPrimary ? `收盘价${maPrimary.relation} ${maPrimary.label}` : '均线样本不足',
        tone: maPrimary ? maPrimary.tone : ('muted' as ToneKind),
        chips: maChips,
      }
    : null

  const macdState = facts.MACD_STATE || ''
  const macdItems = (['DIF', 'DEA', 'MACD'] as const)
    .filter((key) => facts[key])
    .map((key) => {
      const raw = facts[key]
      const formatted = formatMacdNumber(raw)
      return {
        label: key,
        value: formatted || '样本不足',
        raw,
      }
    })

  let macd: AnalysisSummaryView['macd'] = null
  if (macdState || macdItems.length) {
    if (macdState.includes('样本不足') || (!macdState && macdItems.every((i) => i.value === '样本不足'))) {
      macd = { badge: '样本不足', subBadge: '', tone: 'muted', items: macdItems }
    } else {
      const difBadge = macdState.includes('DIF高于DEA')
        ? 'DIF 高于 DEA'
        : macdState.includes('DIF低于DEA')
          ? 'DIF 低于 DEA'
          : macdState.includes('DIF等于DEA')
            ? 'DIF 等于 DEA'
            : ''
      const histBadge = macdState.includes('为正')
        ? 'MACD 为正'
        : macdState.includes('为负')
          ? 'MACD 为负'
          : macdState.includes('为零')
            ? 'MACD 为零'
            : ''
      const tone: ToneKind = macdState.includes('为正')
        ? 'info'
        : macdState.includes('为负')
          ? 'caution'
          : 'neutral'
      macd = {
        badge: difBadge || histBadge || '已记录',
        subBadge: difBadge && histBadge ? histBadge : '',
        tone,
        items: macdItems,
      }
    }
  }

  const rsiNumRaw = extractLeadingNumber(facts.RSI14)
  const rsiState = facts.RSI_STATE || ''
  let rsi: AnalysisSummaryView['rsi'] = null
  if (facts.RSI14 || rsiState) {
    if (!rsiNumRaw || rsiState.includes('样本不足')) {
      rsi = { value: '样本不足', raw: facts.RSI14 || rsiState, badge: '样本不足', tone: 'muted', percent: null }
    } else {
      const num = Number(rsiNumRaw)
      const percent = Number.isFinite(num) ? Math.max(0, Math.min(100, num)) : null
      const badge = rsiState.includes('较高观察区')
        ? '较高观察区'
        : rsiState.includes('较低观察区')
          ? '较低观察区'
          : rsiState.includes('中间观察区')
            ? '中间观察区'
            : num >= 70
              ? '较高观察区'
              : num <= 30
                ? '较低观察区'
                : '中间观察区'
      const tone: ToneKind = badge === '中间观察区' ? 'neutral' : 'caution'
      rsi = {
        value: formatDecimal(rsiNumRaw, 2),
        raw: facts.RSI14 || rsiNumRaw,
        badge,
        tone,
        percent,
      }
    }
  }

  return { close, ma, macd, rsi }
}
