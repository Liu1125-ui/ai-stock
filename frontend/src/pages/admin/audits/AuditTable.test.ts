import {it,expect} from 'vitest'
import {mount} from '@vue/test-utils'
import AuditTable from './AuditTable.vue'
import {mergeAudits,type AuditRow} from './auditPresentation'
import {userAudit,modelAudit} from './auditFixtures'

it('renders source, action, actor, target, result and time for merged rows',()=>{
  const rows=mergeAudits(
    [userAudit(1,{action:'SIMULATION_LEDGER_RESET',traceId:'trace-reset-1',operatorId:'member-1',targetId:'member-1'})],
    [modelAudit(1,{actionCode:'PUBLISH',traceId:'op-1',actorId:'admin-1',modelId:'model-1'})],
  )
  const w=mount(AuditTable,{props:{rows}})
  const text=w.text()
  for(const expected of ['用户审计','模型审计','模拟账本归档重置','SIMULATION_LEDGER_RESET','发布','PUBLISH','member-1','model-1','trace-reset-1','op-1','audit-1','event-1','成功','已记录'])expect(text).toContain(expected)
  expect(w.findAll('[data-test="audit-row-USER"]')).toHaveLength(1)
  expect(w.findAll('[data-test="audit-row-MODEL"]')).toHaveLength(1)
  expect(w.get('table').attributes('data-test')).toBe('audit-table')
  expect(w.find('[role="region"]').attributes('tabindex')).toBe('0')
  w.unmount()
})

it('shows a dash for unrecorded actors and traces and never renders extra row properties',()=>{
  const base=mergeAudits([],[modelAudit(1,{actionCode:'REGISTER',operationId:null,traceId:null,actorId:null})])[0]! as AuditRow&Record<string,unknown>
  const rows=[{...base,reason:'审核理由原文-不可显示',resultJson:'{"secret":"raw-result"}',email:'admin@example.com'} as unknown as AuditRow]
  const w=mount(AuditTable,{props:{rows}})
  const text=w.text()
  expect(text).toContain('模型登记')
  expect(text).toContain('已记录')
  expect(text.match(/—/g)?.length).toBeGreaterThanOrEqual(2)
  for(const forbidden of ['审核理由原文-不可显示','raw-result','admin@example.com','resultJson','reason'])expect(text).not.toContain(forbidden)
  w.unmount()
})

it('shows resolved user/model names and shortens long UUIDs while preserving titles',()=>{
  const actorUuid='79b59f5e-ab7f-4108-9a9b-da55e03f46f8'
  const modelUuid='316cbdde-69e6-49aa-bf17-ec147627b3cd'
  const traceUuid='74e87a9f-ea7b-444d-8cbf-a52aa9c9cea1'
  const rows=mergeAudits([],[
    modelAudit(1,{actionCode:'PUBLISH',actorId:actorUuid,modelId:modelUuid,traceId:traceUuid,operationId:traceUuid}),
    modelAudit(2,{actionCode:'REGISTER',actorId:null,modelId:modelUuid,traceId:null,operationId:null}),
  ])
  const w=mount(AuditTable,{props:{
    rows,
    userLabels:new Map([[actorUuid,'aYao（管理员）']]),
    modelLabels:new Map([[modelUuid,'transformer-5d（截止 2023-12-31）']]),
  }})
  const text=w.text()
  expect(text).toContain('aYao（管理员）')
  expect(text).toContain('模型 transformer-5d（截止 2023-12-31）')
  expect(text).toContain('系统登记')
  expect(text).not.toContain(actorUuid)
  expect(text).not.toContain(modelUuid)
  expect(text).not.toContain(traceUuid)
  expect(w.get(`[title="${actorUuid}"]`).text()).toBe('79b59f5e…')
  w.unmount()
})
