import {beforeEach,expect,it,vi} from 'vitest'
import {request} from './auth'
import {
  backtestRun,backtestRuns,backtestStrategies,compareBacktests,createBacktestStrategy,runBacktest,
  type StrategyInput,
} from './backtest'

vi.mock('./auth',()=>({request:vi.fn()}))

beforeEach(()=>{vi.resetAllMocks();vi.mocked(request).mockResolvedValue({} as never)})

const strategyId='11111111-1111-1111-1111-111111111111'
const runId='22222222-2222-2222-2222-222222222222'

it('uses exact strategy, run, detail and compare routes',async()=>{
  await backtestStrategies()
  expect(request).toHaveBeenCalledWith('/users/me/backtest-strategies')

  const input:StrategyInput={
    strategyId,name:'双均线',kind:'DUAL_MA',instrumentId:'SH600030',
    startDate:'2026-01-05',endDate:'2026-01-09',initialCapitalFen:1000000,
    fees:{commissionPpm:100,minCommissionFen:500,stampPpm:1000,transferPpm:20,slippagePpm:10},
    parameters:{shortWindow:2,longWindow:3},
  }
  await createBacktestStrategy(input)
  expect(request).toHaveBeenCalledWith('/users/me/backtest-strategies','POST',input)

  await runBacktest(runId,strategyId)
  expect(request).toHaveBeenCalledWith('/users/me/backtests','POST',{runId,strategyId})

  await backtestRuns()
  expect(request).toHaveBeenCalledWith('/users/me/backtests')

  await backtestRun(runId)
  expect(request).toHaveBeenCalledWith('/users/me/backtests/'+runId)

  await compareBacktests([runId,strategyId])
  expect(request).toHaveBeenCalledWith('/users/me/backtests/compare','POST',{runIds:[runId,strategyId]})
})

it('encodes the run identifier in the detail route',async()=>{
  await backtestRun('a b/c')
  expect(request).toHaveBeenCalledWith('/users/me/backtests/a%20b%2Fc')
})
