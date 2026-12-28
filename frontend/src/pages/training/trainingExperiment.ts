import type { TrainingMetrics, TrainingStatus } from '../../api/training'

export interface ConfigurationMeta {
  title: string
  seed: number | null
  tag: string
  summary: string
}

export function configurationMeta(id: string): ConfigurationMeta {
  if (id === 'five-day-rolling') {
    return {
      title: '五日 Transformer · 周期更新',
      seed: null,
      tag: '滚动更新',
      summary: '基于最新归档历史快照重训五日预测模型，用于生成滚动候选版本。',
    }
  }
  const seedRaw = /^five-day-(?:heldout-)?seed-(\d+)$/.exec(id)?.[1] ?? (id === 'five-day' ? '42' : null)
  if (seedRaw) {
    const seed = Number(seedRaw)
    const heldout = id.includes('heldout')
    return {
      title: `五日 Transformer · 种子 ${seedRaw}`,
      seed: Number.isFinite(seed) ? seed : null,
      tag: heldout ? '留出复现' : '复现实验',
      summary: heldout
        ? '使用同一冻结快照在留出区间上评估误差，适合对照不同随机种子的稳定性。'
        : '固定随机种子与归档快照执行可复现训练，结果按 MAE 对比价格不变基线。',
    }
  }
  return {
    title: id,
    seed: null,
    tag: '预设配置',
    summary: '使用服务端已归档的历史快照与固定参数执行受控训练。',
  }
}

export interface ExperimentRow {
  key: string
  requestId: string
  taskId: string
  configurationId: string
  label: string
  seed: number
  trainingSamples: number
  selectedEpoch: number
  elapsedSeconds: number
  finalTrainingMse: number | null
  period: string
  samples: number | null
  mae: number | null
  baselineMae: number | null
  deltaPp: number | null
  modelId: string | null
}

export function buildExperimentKey(requestId: string, taskId: string): string {
  return `${requestId}:${taskId}`
}

export function extractExperimentRow(requestId: string, task: TrainingStatus, report: TrainingMetrics): ExperimentRow {
  const meta = configurationMeta(task.configurationId)
  const lastEpoch = report.epochHistory.length ? report.epochHistory[report.epochHistory.length - 1] : null
  const primary = report.holdout
    ? { period: `${report.holdout.from} 至 ${report.holdout.through}`, ...report.holdout }
    : report.heldout2026
      ? { period: '2026 年', ...report.heldout2026 }
      : report.heldout2025
        ? { period: '2025 年', ...report.heldout2025 }
        : null
  return {
    key: buildExperimentKey(requestId, task.taskId),
    requestId,
    taskId: task.taskId,
    configurationId: task.configurationId,
    label: meta.title,
    seed: report.seed,
    trainingSamples: report.trainingSamples,
    selectedEpoch: report.selectedEpoch,
    elapsedSeconds: report.elapsedSeconds,
    finalTrainingMse: lastEpoch ? lastEpoch.trainingMse : null,
    period: primary ? primary.period : '—',
    samples: primary ? primary.samples : null,
    mae: primary ? primary.mae : null,
    baselineMae: primary ? primary.baselineMae : null,
    deltaPp: primary ? (primary.mae - primary.baselineMae) * 100 : null,
    modelId: task.modelId,
  }
}

export function csvCell(value: string | number | null | undefined): string {
  const raw = value == null ? '' : String(value)
  const escaped = raw.replace(/"/g, '""')
  return /[",\r\n]/.test(escaped) ? `"${escaped}"` : escaped
}

export function buildExperimentCsv(rows: ExperimentRow[]): string {
  const header = [
    '实验配置', '配置编码', '请求编号', '任务编号', '随机种子', '训练窗口数', '选中轮次',
    '耗时(秒)', '末轮训练MSE', '留出区间', '留出窗口数', '模型MAE(%)', '不变价基线MAE(%)',
    '相对基线差距(百分点)', '模型编号',
  ]
  const lines = rows.map(row => [
    row.label,
    row.configurationId,
    row.requestId,
    row.taskId,
    row.seed,
    row.trainingSamples,
    row.selectedEpoch,
    row.elapsedSeconds.toFixed(1),
    row.finalTrainingMse == null ? '' : row.finalTrainingMse.toPrecision(5),
    row.period,
    row.samples ?? '',
    row.mae == null ? '' : (row.mae * 100).toFixed(4),
    row.baselineMae == null ? '' : (row.baselineMae * 100).toFixed(4),
    row.deltaPp == null ? '' : row.deltaPp.toFixed(4),
    row.modelId ?? '',
  ].map(csvCell).join(','))
  return '\uFEFF' + [header.map(csvCell).join(','), ...lines].join('\r\n')
}

export function buildExperimentJson(rows: ExperimentRow[], exportedAt = new Date().toISOString()): string {
  return JSON.stringify({
    exportedAt,
    note: '仅用于研究复现与基线对照，不构成投资建议，也不代表未来表现。',
    count: rows.length,
    items: rows.map(row => ({
      label: row.label,
      configurationId: row.configurationId,
      requestId: row.requestId,
      taskId: row.taskId,
      seed: row.seed,
      trainingSamples: row.trainingSamples,
      selectedEpoch: row.selectedEpoch,
      elapsedSeconds: Number(row.elapsedSeconds.toFixed(2)),
      finalTrainingMse: row.finalTrainingMse,
      holdoutPeriod: row.period,
      holdoutSamples: row.samples,
      modelMae: row.mae,
      baselineMae: row.baselineMae,
      deltaPercentagePoints: row.deltaPp,
      modelId: row.modelId,
    })),
  }, null, 2)
}

export function downloadTextFile(filename: string, content: string, mime: string): void {
  const blob = new Blob([content], { type: mime })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  document.body.appendChild(link)
  link.click()
  link.remove()
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}
