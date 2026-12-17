<script setup lang="ts">
import type {AuditRow} from './auditPresentation'
import {formatAuditTime} from './auditPresentation'
defineProps<{rows:AuditRow[]}>()
</script>
<template>
<div class="audit-table-wrap" role="region" aria-label="操作审计结果，可横向滚动" tabindex="0">
<table class="audit-table" data-test="audit-table">
<caption class="sr-only">按时间合并的用户审计与模型审计记录，仅展示服务端白名单字段</caption>
<thead><tr><th scope="col">时间（上海）</th><th scope="col">来源</th><th scope="col">动作</th><th scope="col">操作者</th><th scope="col">目标</th><th scope="col">结果</th><th scope="col">追踪/操作编号</th></tr></thead>
<tbody>
<tr v-for="row in rows" :key="row.key" :data-test="'audit-row-'+row.source">
<td>{{formatAuditTime(row.occurredAt)}}</td>
<td>{{row.sourceLabel}}<br/><code class="mono">{{row.recordId}}</code></td>
<td><span v-if="row.actionLabel">{{row.actionLabel}}<br/></span><code class="mono">{{row.action}}</code></td>
<td class="mono">{{row.actorId||'—'}}</td>
<td class="mono">{{row.targetId}}</td>
<td>{{row.resultLabel}}</td>
<td class="mono">{{row.traceId||'—'}}</td>
</tr>
</tbody>
</table>
</div>
</template>
