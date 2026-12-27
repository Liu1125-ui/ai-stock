<script setup lang="ts">
import type {AuditRow} from './auditPresentation'
import {formatAuditTime} from './auditPresentation'
import {shortVersionId} from '../../../components/versionLabel'
const props=defineProps<{rows:AuditRow[];userLabels?:ReadonlyMap<string,string>;modelLabels?:ReadonlyMap<string,string>}>()
function systemActorNote(row:AuditRow){
  if(row.source==='MODEL'&&row.action==='REGISTER')return '系统登记'
  if(row.source==='USER'&&row.action==='ADMIN_BOOTSTRAP')return '系统初始化'
  return '未记录操作者'
}
function targetName(row:AuditRow){
  if(row.source==='MODEL'){
    const label=props.modelLabels?.get(row.targetId)
    return label?`模型 ${label}`:`模型 ${shortVersionId(row.targetId)}`
  }
  if(row.action.startsWith('ANNOUNCEMENT_'))return `公告 ${shortVersionId(row.targetId)}`
  const user=props.userLabels?.get(row.targetId)
  return user?`用户 ${user}`:shortVersionId(row.targetId)
}
</script>
<template>
<div class="audit-table-wrap" role="region" aria-label="操作审计结果，可横向滚动" tabindex="0">
<table class="audit-table" data-test="audit-table">
<caption class="sr-only">按时间合并的用户审计与模型审计记录，仅展示服务端白名单字段</caption>
<thead><tr><th scope="col" class="nowrap">时间（上海）</th><th scope="col" class="nowrap">来源</th><th scope="col" class="nowrap">动作</th><th scope="col" class="nowrap">操作者</th><th scope="col">目标</th><th scope="col" class="nowrap">结果</th><th scope="col" class="nowrap">追踪/操作编号</th></tr></thead>
<tbody>
<tr v-for="row in rows" :key="row.key" :data-test="'audit-row-'+row.source">
<td class="nowrap">{{formatAuditTime(row.occurredAt)}}</td>
<td class="nowrap"><span class="source-pill">{{row.sourceLabel}}</span><code class="cell-sub mono" :title="row.recordId">编号 {{shortVersionId(row.recordId)}}</code></td>
<td class="nowrap"><span v-if="row.actionLabel" class="cell-main">{{row.actionLabel}}</span><code class="cell-sub mono">{{row.action}}</code></td>
<td class="nowrap">
 <template v-if="!row.actorId"><span>—</span><span class="cell-sub">{{systemActorNote(row)}}</span></template>
 <template v-else-if="props.userLabels?.has(row.actorId)"><span class="cell-main">{{props.userLabels.get(row.actorId)}}</span><code class="cell-sub mono" :title="row.actorId">{{shortVersionId(row.actorId)}}</code></template>
 <code v-else class="mono" :title="row.actorId">{{shortVersionId(row.actorId)}}</code>
</td>
<td>
 <span class="cell-main">{{targetName(row)}}</span>
 <code v-if="(row.source==='MODEL'&&props.modelLabels?.has(row.targetId))||(row.source==='USER'&&props.userLabels?.has(row.targetId))" class="cell-sub mono" :title="row.targetId">编号 {{shortVersionId(row.targetId)}}</code>
</td>
<td class="nowrap"><span class="result-pill">{{row.resultLabel}}</span></td>
<td class="nowrap"><code v-if="row.traceId" class="mono" :title="row.traceId">{{shortVersionId(row.traceId)}}</code><span v-else>—</span></td>
</tr>
</tbody>
</table>
</div>
</template>
