import { formatChangePercent, formatCompactAmount, formatQuotePrice, quoteDirection } from '../../components/market/format'
import type { SignalLevel } from '../../api/signals'

export const BOARD_LABELS: Record<string, string> = {
  MAIN: '主板',
  CHINEXT: '创业板',
  STAR: '科创板',
}

export const EXCLUDE_REASON_LABELS: Record<string, string> = {
  noData: '无行情',
  staleDate: '日期落后',
  suspended: '停牌',
  insufficient: '样本不足60日',
  invalid: '数据异常',
  abnormalJump: '疑似除权/异常跳变',
  st: 'ST/*ST',
}

export const LEVEL_LABELS: Record<SignalLevel, string> = {
  HIGH: '高关注',
  MEDIUM: '中关注',
  REVIEW: '需核对',
  WATCH: '观察',
  UNAVAILABLE: '无法评估',
  OK: '暂未触发',
}

export function boardLabel(board: string | null | undefined): string {
  return (board && BOARD_LABELS[board]) || board || ''
}

export function levelLabel(level: SignalLevel): string {
  return LEVEL_LABELS[level] || level
}

export function signalPrice(raw: string | null | undefined): string {
  return formatQuotePrice(raw, 'STOCK')
}

export function signalPct(raw: string | null | undefined): string {
  return formatChangePercent(raw)
}

export function signalAmount(raw: string | null | undefined): string {
  return formatCompactAmount(raw)
}

export function signalToneClass(raw: string | null | undefined): string {
  const dir = quoteDirection(raw)
  return dir === 'up' ? 'is-rise' : dir === 'down' ? 'is-fall' : 'is-flat'
}

export function sourceKindLabel(kind: string): string {
  if (kind === 'LIVE_CLOSE') return '收盘归档'
  if (kind === 'BACKFILL_PIT') return '历史点时回放'
  return kind
}

export function forwardReturnLabel(ret: string | null, status: string | null): string {
  if (status === 'ABNORMAL_JUMP') return '异常跳变剔除'
  if (status === 'MISSING') return '缺失/停牌'
  if (ret == null) return '待到期'
  return formatChangePercent(ret)
}

export function deltaVsMedian(mean: string | null, median: string | null): { text: string; tone: string } | null {
  if (mean == null || median == null) return null
  const m = Number(mean)
  const med = Number(median)
  if (!Number.isFinite(m) || !Number.isFinite(med)) return null
  const diff = m - med
  const sign = diff > 0 ? '+' : diff < 0 ? '' : ''
  return {
    text: `${sign}${diff.toFixed(2)} 百分点`,
    tone: diff > 0.005 ? 'is-rise' : diff < -0.005 ? 'is-fall' : 'is-flat',
  }
}

export function excludeSummaryText(reasons: Record<string, number> | undefined): string {
  if (!reasons) return ''
  return Object.entries(EXCLUDE_REASON_LABELS)
    .filter(([key]) => Number(reasons[key] || 0) > 0)
    .map(([key, label]) => `${label} ${reasons[key]}`)
    .join(' · ')
}
