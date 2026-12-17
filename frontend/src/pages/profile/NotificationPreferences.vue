<script setup lang="ts">
import {ref,watch,onUnmounted} from 'vue'
import {useAuthStore} from '../../stores/auth'
import {getPreferences,patchPreferences,type NotificationPreference} from '../../api/alerts'
import {ApiError} from '../../api/auth'
const auth=useAuthStore(),preference=ref<NotificationPreference|null>(null),busy=ref(false),loading=ref(false),error=ref(''),success=ref('')
let epoch=0,sequence=0
const deliveryLabels: Record<NotificationPreference['deliveryAvailability'], string> = {
  ENABLED: '邮件服务可用',
  NOT_CONFIGURED: '邮件配置尚未就绪',
  NOT_ENABLED: '价格与涨跌幅预警邮件投递尚未启用，技术信号邮件请在预警规则页单独设置',
}

async function load(clearError = true) {
  if (loading.value) return
  const generation = epoch, request = ++sequence
  loading.value = true
  if (clearError) error.value = ''
  try {
    const value = await getPreferences()
    if (generation === epoch && request === sequence) preference.value = value
  } catch (e) {
    if (generation === epoch && request === sequence) error.value = (e as Error).message
  } finally {
    if (generation === epoch && request === sequence) loading.value = false
  }
}
async function toggle(){if(!preference.value||busy.value||!auth.profile)return;const generation=epoch;busy.value=true;error.value='';success.value='';try{const value=await patchPreferences(preference.value.revision,!preference.value.emailEnabled);if(generation!==epoch)return;preference.value=value;success.value='通知偏好已保存'}catch(e){if(generation!==epoch)return;error.value=(e as Error).message;if(e instanceof ApiError&&e.code==='ALERT_REVISION_CONFLICT')await load(false)}finally{if(generation===epoch)busy.value=false}}
watch(()=>auth.profile?.userId,owner=>{epoch++;sequence++;preference.value=null;busy.value=false;loading.value=false;error.value='';success.value='';if(owner)void load()},{immediate:true,flush:'sync'})
onUnmounted(()=>{epoch++;sequence++})
</script>
<template>
  <section class="notification-preferences" aria-labelledby="notification-title">
    <h2 id="notification-title">通知偏好</h2>
    <el-alert v-if="error" :title="error" type="error" :closable="false" role="alert" />
    <p v-if="loading && !preference" class="hint" role="status">正在读取通知偏好…</p>
    <template v-else-if="preference">
      <div class="preference-row">
        <div>
          <h3>预警邮件</h3>
          <p class="preference-state">
            <span class="preference-badge" :class="{ 'is-enabled': preference.emailEnabled }">
              {{ preference.emailEnabled ? '当前已开启接收意愿' : '当前关闭' }}
            </span>
            <span>{{ preference.emailVerified ? '邮箱已验证' : '邮箱未验证' }}</span>
          </p>
        </div>
        <el-button data-testid="toggle-email" :disabled="busy || loading || (!preference.emailVerified && !preference.emailEnabled)" :loading="busy" @click="toggle">
          {{ preference.emailEnabled ? '关闭预警邮件接收' : '开启预警邮件接收意愿' }}
        </el-button>
      </div>
      <div class="delivery-note">
        <strong>{{ deliveryLabels[preference.deliveryAvailability] }}</strong>
        <p v-if="preference.deliveryAvailability === 'ENABLED'">开启后，仅对新触发且通过发送前核验的预警投递邮件。</p>
        <p v-else>可以保存接收意愿。站内提醒仍可查看。</p>
        <p>关闭后重新开启不会补发旧提醒。已经进入发送的邮件无法保证撤回。此设置不影响注册验证码。</p>
      </div>
      <p v-if="success" class="saved-feedback" role="status">{{ success }}</p>
    </template>
    <el-button v-else @click="load()">重新读取通知偏好</el-button>
  </section>
</template>

<style scoped>
.notification-preferences h2 { margin: 0 0 16px }
.notification-preferences > .hint { margin: 0 }
.preference-row, .preference-state { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px }
.preference-row { justify-content: space-between }
.preference-row h3 { margin: 0; font-size: 16px }
.preference-state { margin: 8px 0 0; color: var(--muted); font-size: 14px }
.preference-badge { padding: 3px 10px; border-radius: 999px; background: var(--canvas); color: var(--muted) }
.preference-badge.is-enabled { background:light-dark(#e7f5ec,#193832); color:light-dark(#236348,#80e3b4) }
.delivery-note { margin-top: 16px; padding: 12px 14px; border-radius: 8px; background: var(--canvas); line-height: 1.6; font-size: 14px }
.delivery-note p { margin: 4px 0 0; color: var(--muted) }
.saved-feedback { margin: 12px 0 0; color: var(--muted); font-size: 14px }
</style>
