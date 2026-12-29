import {it,expect,vi,beforeEach} from 'vitest'
import * as api from './screening'
import {request} from './auth'
vi.mock('./auth',()=>({request:vi.fn(()=>Promise.resolve(null))}))
beforeEach(()=>vi.mocked(request).mockClear())
it('wraps plan, run and comparison endpoints with the documented bodies',async()=>{
 await api.screeningPlans()
 expect(request).toHaveBeenLastCalledWith('/users/me/screening-plans')
 await api.saveScreeningPlan({planId:'p1',name:'趋势',rules:['ma','high'],modelOnly:true})
 expect(request).toHaveBeenLastCalledWith('/users/me/screening-plans','POST',{planId:'p1',name:'趋势',rules:['ma','high'],modelOnly:true})
 await api.copyScreeningPlan('p1','副本')
 expect(request).toHaveBeenLastCalledWith('/users/me/screening-plans/copy','POST',{planId:'p1',name:'副本'})
 await api.deleteScreeningPlan('p/1')
 expect(request).toHaveBeenLastCalledWith('/users/me/screening-plans/p%2F1','DELETE')
 const run={runId:'r1',planId:'p1',planName:'趋势',rules:['ma'],modelOnly:false,tradeDate:'2026-12-16',scanned:10,participated:8,missing:2,failed:0,hits:[{id:'SH600030',name:'样本',rules:['ma']}]}
 await api.saveScreeningRun(run)
 expect(request).toHaveBeenLastCalledWith('/users/me/screening-runs','POST',run)
 await api.screeningRuns('p1',30)
 expect(request).toHaveBeenLastCalledWith('/users/me/screening-runs/list','POST',{planId:'p1',limit:30})
 await api.screeningRuns()
 expect(request).toHaveBeenLastCalledWith('/users/me/screening-runs/list','POST',{})
 await api.screeningRun('r/1')
 expect(request).toHaveBeenLastCalledWith('/users/me/screening-runs/r%2F1')
 await api.compareScreeningRuns('a','b')
 expect(request).toHaveBeenLastCalledWith('/users/me/screening-runs/a/compare/b')
})
