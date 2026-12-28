/** 将内部版本号、UUID 和规则编码转换为便于普通用户阅读的文案，完整值保留在悬停提示或折叠详情中。 */

export function shortVersionId(value?: string | null): string {
  const clean = (value ?? '').trim()
  if (!clean) return '未记录'
  return clean.length > 13 ? clean.slice(0, 8) + '…' : clean
}

export function marketVersionLabel(versionId?: string | null, asOfDate?: string | null): string {
  const clean = (versionId ?? '').trim()
  const short = clean ? (clean.length > 13 ? clean.slice(0, 8) : clean) : ''
  if (asOfDate && short) return `截至 ${asOfDate}（编号 ${short}）`
  if (asOfDate) return `截至 ${asOfDate}`
  return short ? `编号 ${short}` : '未记录'
}

const EXECUTION_RULE_LABELS: Record<string, string> = {
  'next-open-lot100-t1-ext-v2': '次日开盘成交 · 100股整手 · T+1（含涨跌停/风控）',
  'next-open-lot100-t1-v1': '次日开盘成交 · 100股整手 · T+1',
}

export function executionRuleLabel(code?: string | null): string {
  const clean = (code ?? '').trim()
  if (!clean) return '未记录'
  return EXECUTION_RULE_LABELS[clean] ?? clean
}

const COMPARE_RULE_LABELS: Record<string, string> = {
  'backtest-compare-v1': '同口径对比规则（第 1 版）',
}

export function compareRuleLabel(code?: string | null): string {
  const clean = (code ?? '').trim()
  if (!clean) return '未记录'
  return COMPARE_RULE_LABELS[clean] ?? clean
}

export function quizVersionLabel(code?: string | null): string {
  const clean = (code ?? '').trim()
  if (!clean) return '未记录'
  const match = /^(?:risk-)?quiz-v(\d+)$/i.exec(clean)
  if (match) return `第 ${match[1]} 版`
  const suffix = /-v(\d+)$/i.exec(clean)
  if (suffix) return `第 ${suffix[1]} 版`
  return clean
}

function formatTrimmed(num: number, decimals: number): string {
  return num.toFixed(decimals).replace(/\.?0+$/, '')
}

export function feePpmLabel(ppm: number): string {
  if (!Number.isSafeInteger(ppm) || ppm < 0) return '—'
  if (ppm === 0) return '0'
  if (ppm >= 1000 && ppm % 100 === 0) {
    return `千分之 ${formatTrimmed(ppm / 1000, 1)}`
  }
  return `万分之 ${formatTrimmed(ppm / 100, 2)}`
}

export function humanizeBacktestWarning(text: string): string {
  return text.replace(/\bCURRENT_NAME_ESTIMATE\b/g, '按当前证券简称估算')
}
