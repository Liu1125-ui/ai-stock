import {it,expect} from 'vitest'
import {mergeAudits,auditActionLabel,auditResultLabel,formatAuditTime} from './auditPresentation'
import {userAudit,modelAudit} from './auditFixtures'

it('merges both sources newest first and keeps a deterministic tie order',()=>{
  const rows=mergeAudits(
    [userAudit(1,{occurredAt:'2026-12-16T01:00:00Z'}),userAudit(2,{occurredAt:'2026-12-16T03:00:00Z'})],
    [modelAudit(1,{occurredAt:'2026-12-16T02:00:00Z'}),modelAudit(2,{occurredAt:'2026-12-16T03:00:00Z'})],
  )
  expect(rows.map(row=>row.key)).toEqual(['user:audit-2','model:event-2','model:event-1','user:audit-1'])
  expect(rows.map(row=>row.sourceLabel)).toEqual(['用户审计','模型审计','模型审计','用户审计'])
})

it('labels known actions and falls back to the raw code for unknown ones',()=>{
  expect(auditActionLabel('USER','SIMULATION_LEDGER_RESET')).toBe('模拟账本归档重置')
  expect(auditActionLabel('USER','ACCOUNT_STATUS')).toBe('账号状态修改')
  expect(auditActionLabel('USER','EXPERIMENT_GRANT')).toBe('实验权限修改')
  expect(auditActionLabel('USER','ANNOUNCEMENT_CREATE')).toBe('公告创建')
  expect(auditActionLabel('USER','ANNOUNCEMENT_UPDATE')).toBe('公告编辑')
  expect(auditActionLabel('USER','ANNOUNCEMENT_PUBLISH')).toBe('公告发布')
  expect(auditActionLabel('USER','ANNOUNCEMENT_OFFLINE')).toBe('公告下线')
  expect(auditActionLabel('USER','SOMETHING_NEW')).toBeNull()
  expect(auditActionLabel('MODEL','PUBLISH')).toBe('发布')
  expect(auditActionLabel('MODEL','REJECT')).toBe('未采用')
  expect(auditActionLabel('MODEL','OFFLINE')).toBe('下线')
  expect(auditActionLabel('MODEL','RECOMMEND')).toBe('设为推荐')
  expect(auditActionLabel('MODEL','ROLLBACK')).toBe('回滚到此版本')
  expect(auditActionLabel('MODEL','REGISTER')).toBe('模型登记')
  expect(auditActionLabel('MODEL','FUTURE_ACTION')).toBeNull()
})

it('uses the derived model traceId with operationId fallback and never invents a result',()=>{
  const rows=mergeAudits(
    [userAudit(1,{operatorId:null,result:'SUCCESS'}),userAudit(2,{result:'DENIED'})],
    [
      modelAudit(1),
      modelAudit(2,{traceId:undefined as unknown as string,operationId:'op-fallback'}),
      modelAudit(3,{traceId:null,operationId:null,actorId:null,actionCode:'REGISTER'}),
    ],
  )
  const byKey=(key:string)=>rows.find(row=>row.key===key)!
  expect(byKey('model:event-1').traceId).toBe('op-1')
  expect(byKey('model:event-2').traceId).toBe('op-fallback')
  expect(byKey('model:event-3').traceId).toBeNull()
  expect(byKey('model:event-3').actorId).toBeNull()
  expect(byKey('user:audit-1').actorId).toBeNull()
  expect(byKey('user:audit-1').resultLabel).toBe('成功')
  expect(byKey('user:audit-2').resultLabel).toBe('DENIED')
  expect(byKey('model:event-1').resultLabel).toBe('已记录')
  expect(auditResultLabel('USER','SUCCESS')).toBe('成功')
  expect(auditResultLabel('MODEL','SUCCESS')).toBe('已记录')
})

it('formats Shanghai time and tolerates missing or invalid values',()=>{
  expect(formatAuditTime('2026-12-16T01:02:03Z')).toContain('09:02')
  expect(formatAuditTime('2026-12-16T01:02:03Z')).toContain('2026')
  expect(formatAuditTime('invalid')).toBe('时间不可用')
  expect(formatAuditTime(null)).toBe('—')
})
