import {reactive} from 'vue'
import {vi} from 'vitest'
import type {UserAuditItem,ModelAuditItem} from '../../../api/audits'

export const auth=reactive({profile:{userId:'admin-test',role:'ADMIN' as 'ADMIN'|'USER'},get isAdmin(){return this.profile.role==='ADMIN'},refresh:vi.fn().mockResolvedValue(undefined)})
export function userAudit(n=1,overrides:Partial<UserAuditItem>={}):UserAuditItem{
  return {auditId:'audit-'+n,operatorId:'admin-'+n,targetId:'member-'+n,action:'ACCOUNT_STATUS',result:'SUCCESS',traceId:'trace-user-'+n,occurredAt:'2026-12-16T01:0'+n+':00Z',source:'USER',...overrides}
}
export function modelAudit(n=1,overrides:Partial<ModelAuditItem>={}):ModelAuditItem{
  return {eventId:'event-'+n,operationId:'op-'+n,traceId:'op-'+n,modelId:'model-'+n,actorId:'admin-'+n,actionCode:'PUBLISH',occurredAt:'2026-12-16T02:0'+n+':00Z',source:'MODEL',...overrides}
}
export function deferred<T>(){let resolve!:(value:T)=>void;let reject!:(reason:unknown)=>void;const promise=new Promise<T>((a,b)=>{resolve=a;reject=b});return {promise,resolve,reject}}
