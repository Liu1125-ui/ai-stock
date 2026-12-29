import {beforeEach,expect,it,vi} from 'vitest'
import {request} from './auth'
import {modelApplicability,modelComparison} from './modelEvaluation'

vi.mock('./auth',()=>({request:vi.fn()}))

beforeEach(()=>{vi.resetAllMocks();vi.mocked(request).mockResolvedValue({} as never)})

it('uses the read-only model research routes without query parameters',async()=>{
  await modelComparison()
  expect(request).toHaveBeenCalledWith('/model-evaluation/comparison')
  await modelApplicability()
  expect(request).toHaveBeenCalledWith('/model-evaluation/applicability')
  expect(vi.mocked(request).mock.calls.every(call=>call.length===1)).toBe(true)
})
