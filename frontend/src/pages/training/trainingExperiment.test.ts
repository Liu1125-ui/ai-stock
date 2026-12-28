import { expect, it } from 'vitest'
import {
  buildExperimentCsv,
  buildExperimentJson,
  configurationMeta,
  extractExperimentRow,
} from './trainingExperiment'

const sampleTask = {
  taskId: 'task-1',
  configurationId: 'five-day-heldout-seed-43',
  state: 'SUCCEEDED' as const,
  startedAt: '2026-11-11T12:00:00Z',
  finishedAt: '2026-11-11T12:01:00Z',
  modelId: '11111111-2222-3333-4444-555555555555',
}

const sampleReport = {
  seed: 43,
  selectedEpoch: 2,
  trainingSamples: 120,
  elapsedSeconds: 8.4,
  epochHistory: [
    { epoch: 1, trainingMse: 0.004, validation: { mae: 0.025, rmse: 0.03, baselineMae: 0.024, direction: 0.5, samples: 20 } },
    { epoch: 2, trainingMse: 0.0032, validation: { mae: 0.0245, rmse: 0.029, baselineMae: 0.024, direction: 0.51, samples: 20 } },
  ],
  holdout: {
    from: '2026-07-01',
    through: '2026-11-13',
    mae: 0.024566,
    rmse: 0.031,
    baselineMae: 0.024399,
    direction: 0.467,
    samples: 173,
  },
}

it('describes known training presets cleanly', () => {
  expect(configurationMeta('five-day-rolling').tag).toBe('滚动更新')
  expect(configurationMeta('five-day-heldout-seed-43').title).toBe('五日 Transformer · 种子 43')
  expect(configurationMeta('five-day').seed).toBe(42)
  expect(configurationMeta('custom-x').title).toBe('custom-x')
})

it('extracts comparison rows and exports UTF-8 CSV and JSON', () => {
  const row = extractExperimentRow('req-1', sampleTask, sampleReport)
  expect(row.period).toBe('2026-07-01 至 2026-11-13')
  expect(row.samples).toBe(173)
  expect(row.deltaPp).toBeCloseTo(0.0167, 4)

  const csv = buildExperimentCsv([row])
  expect(csv.startsWith('\uFEFF')).toBe(true)
  expect(csv).toContain('五日 Transformer · 种子 43')
  expect(csv).toContain('2.4566')
  expect(csv).toContain('2.4399')

  const parsed = JSON.parse(buildExperimentJson([row], '2026-12-20T12:00:00Z'))
  expect(parsed.count).toBe(1)
  expect(parsed.items[0].seed).toBe(43)
  expect(parsed.note).toContain('不构成投资建议')
})
