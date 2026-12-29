<script setup lang="ts">
import {actionLabel, actorRoleLabel, statusLabel, type FeedbackActionRecord, type FeedbackMessage} from '../../api/feedback'
import {formatFeedbackTime} from './feedbackView'

defineProps<{messages: FeedbackMessage[];actions?: FeedbackActionRecord[]}>()
</script>

<template>
  <div class="feedback-thread">
    <section aria-labelledby="feedback-messages-heading">
      <h3 id="feedback-messages-heading">沟通记录</h3>
      <p v-if="!messages.length" class="empty">暂无消息。</p>
      <ol v-else class="message-list" aria-label="反馈消息">
        <li v-for="message in messages" :key="message.messageId" class="message" :class="message.authorRole === 'ADMIN' ? 'from-admin' : 'from-user'">
          <div class="meta">
            <strong>{{ actorRoleLabel(message.authorRole) }}</strong>
            <time :datetime="message.createdAt">{{ formatFeedbackTime(message.createdAt) }}</time>
          </div>
          <p class="body">{{ message.body }}</p>
        </li>
      </ol>
    </section>
    <section v-if="actions" class="action-history" aria-labelledby="feedback-actions-heading">
      <h3 id="feedback-actions-heading">操作历史</h3>
      <p v-if="!actions.length" class="empty">暂无操作记录。</p>
      <ol v-else class="action-list" aria-label="操作历史">
        <li v-for="entry in actions" :key="entry.actionId" class="action-entry">
          <div class="meta">
            <strong>{{ actionLabel(entry.action) }}</strong>
            <span>{{ actorRoleLabel(entry.actorRole) }} · {{ entry.actorId }}</span>
            <time :datetime="entry.createdAt">{{ formatFeedbackTime(entry.createdAt) }}</time>
          </div>
          <p class="transition">状态：{{ entry.fromStatus ? statusLabel(entry.fromStatus) : '—' }} → {{ statusLabel(entry.toStatus) }}</p>
          <p class="trace">追踪编号：<code>{{ entry.traceId }}</code></p>
        </li>
      </ol>
    </section>
  </div>
</template>

<style scoped>
.feedback-thread{display:grid;gap:14px;min-width:0}
h3{font-size:16px;margin:0 0 8px}
.empty{color:var(--muted);margin:0}
.message-list,.action-list{list-style:none;margin:0;padding:0;display:grid;gap:8px}
.message{min-width:0;border:1px solid var(--border);border-radius:8px;padding:10px 12px;background:var(--surface)}
.message.from-admin{border-inline-start:3px solid var(--accent)}
.message.from-user{border-inline-start:3px solid var(--border)}
.meta{display:flex;flex-wrap:wrap;align-items:center;gap:4px 10px;font-size:13px;color:var(--muted);min-width:0}
.meta strong{color:var(--ink)}
.meta span{overflow-wrap:anywhere}
.meta time{margin-inline-start:auto}
.body{margin:6px 0 0;white-space:pre-wrap;overflow-wrap:anywhere;line-height:1.65}
.action-entry{min-width:0;border:1px dashed var(--border);border-radius:8px;padding:8px 10px}
.transition,.trace{margin:4px 0 0;font-size:13px;color:var(--muted);overflow-wrap:anywhere}
code{font-size:12px;background:light-dark(#eef2f8,#1b2638);padding:1px 4px;border-radius:4px;overflow-wrap:anywhere}
</style>
