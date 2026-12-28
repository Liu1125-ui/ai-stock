<script setup lang="ts">
import { onMounted } from 'vue'
import { useEngineeringStore } from '../stores/engineering'

const engineering = useEngineeringStore()
onMounted(() => { void engineering.load() })
</script>

<template>
  <main class="page">
    <el-card class="panel" shadow="never">
      <h1>系统运行与连接检查</h1>
      <el-tag type="success">网关连接检查</el-tag>
      <p>当前页面用于检查网关与基础服务连接状态。行情、自选股、五日预测和 AI 解释请从对应业务页面使用；连接正常不代表所有外部数据源与模型均已就绪。</p>
      <el-button :loading="engineering.loading" @click="engineering.load">重新检查</el-button>
      <el-alert v-if="engineering.error" type="error" :title="engineering.error" :closable="false" show-icon />
      <el-descriptions v-if="engineering.status" :column="1" border>
        <el-descriptions-item label="组件">{{ engineering.status.component === 'stock-gateway' ? 'API 网关' : engineering.status.component }}</el-descriptions-item>
        <el-descriptions-item label="运行状态">{{ engineering.status.phase === 'ENGINEERING_SCAFFOLD' ? '运行正常（基础检查）' : engineering.status.phase }}</el-descriptions-item>
        <el-descriptions-item label="追踪编号"><span :title="engineering.traceId">{{ engineering.traceId.slice(0, 8) }}</span></el-descriptions-item>
      </el-descriptions>
    </el-card>
  </main>
</template>

<style scoped>
.page { min-height: 100vh; padding: 56px 24px; background:light-dark(#f4f7fb,#172231); color:light-dark(#17253d,#dbe7f7); }
.panel { max-width: 760px; margin: 0 auto; border-radius: 16px; }
h1 { margin: 0 0 18px; font-size: 28px; }
p { line-height: 1.8; color:light-dark(#526179,#dbe7f7); }
.el-button { margin: 12px 0 18px; }
.el-alert { margin-bottom: 16px; }
</style>

