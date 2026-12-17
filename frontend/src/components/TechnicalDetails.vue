<script setup lang="ts">
defineProps<{value:string;label?:string}>()
</script>

<template>
 <details class="technical-detail" data-testid="technical-details">
  <summary>{{ label || '技术详情' }}</summary>
  <p><code>{{ value }}</code></p>
 </details>
</template>

<style scoped>
.technical-detail{margin:8px 0;font-size:13px;color:var(--muted)}
.technical-detail summary{display:inline-flex;min-height:44px;align-items:center;cursor:pointer}
.technical-detail p{margin:0;padding:8px 10px;border:1px solid var(--border);border-radius:6px;background:var(--canvas);overflow-wrap:anywhere}
.technical-detail code{font-family:ui-monospace,monospace}
</style>
