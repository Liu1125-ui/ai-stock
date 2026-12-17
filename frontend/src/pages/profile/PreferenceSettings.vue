<script setup lang="ts">
import {computed, ref, watch} from 'vue'
import {
  EXPLANATION_STYLE_OPTIONS,
  HOME_MODE_OPTIONS,
  explanationStyleLabel,
  homeModeLabel,
  type ExplanationStyle,
  type HomeMode,
} from '../../api/learning'
import {useAuthStore} from '../../stores/auth'
import {usePreferencesStore} from '../../stores/preferences'

const auth = useAuthStore()
const prefs = usePreferencesStore()
const selectedHome = ref<HomeMode>('BEGINNER')
const selectedStyle = ref<ExplanationStyle>('PLAIN')
const busy = ref(false)
const status = ref('')
const error = ref('')
const owner = computed(() => auth.profile?.userId || '')
const loaded = computed(() => !!prefs.value)

function syncFromStore() {
  selectedHome.value = prefs.value?.homeMode || 'BEGINNER'
  selectedStyle.value = prefs.value?.explanationStyle || 'PLAIN'
}

watch(owner, id => {
  status.value = ''
  error.value = ''
  syncFromStore()
  if (id) void prefs.ensure(id).catch(() => {})
}, {immediate: true})

watch(() => prefs.value, syncFromStore)

async function save() {
  if (busy.value || !owner.value) return
  busy.value = true
  status.value = ''
  error.value = ''
  try {
    const saved = await prefs.save(selectedHome.value, selectedStyle.value, owner.value)
    selectedHome.value = saved.homeMode
    selectedStyle.value = saved.explanationStyle
    status.value = '使用偏好已保存，刷新后继续生效'
  } catch (cause) {
    error.value = (cause as Error).message || '偏好保存失败，请稍后重试'
  } finally {
    busy.value = false
  }
}

async function restore() {
  if (busy.value || !owner.value) return
  busy.value = true
  status.value = ''
  error.value = ''
  try {
    const reset = await prefs.reset(owner.value)
    selectedHome.value = reset.homeMode
    selectedStyle.value = reset.explanationStyle
    status.value = '已恢复默认偏好（新手优先学习 · 通俗解读）'
  } catch (cause) {
    error.value = (cause as Error).message || '恢复默认失败，请稍后重试'
  } finally {
    busy.value = false
  }
}

async function retry() {
  if (!owner.value || prefs.loading) return
  error.value = ''
  try {
    await prefs.ensure(owner.value, true)
    syncFromStore()
  } catch (cause) {
    error.value = (cause as Error).message || '偏好读取失败，请稍后重试'
  }
}
</script>

<template>
  <section class="account-card settings-card preference-settings" data-test="preference-settings" aria-labelledby="preference-settings-title">
    <h2 id="preference-settings-title">使用偏好</h2>
    <p class="hint small">偏好只影响首页卡片顺序、默认解读口径与学习推荐，不改变历史数据、账号角色或权限。</p>
    <p v-if="!loaded && prefs.loading" role="status">正在读取使用偏好…</p>
    <div v-else-if="!loaded && prefs.error" class="load-error">
      <p role="alert">{{ prefs.error }}</p>
      <button type="button" data-test="preference-retry" @click="retry">重新读取偏好</button>
    </div>
    <template v-else-if="loaded">
      <p class="current">当前偏好：{{ homeModeLabel(selectedHome) }} · {{ explanationStyleLabel(selectedStyle) }}（默认：新手优先学习 · 通俗）</p>
      <fieldset class="preference-group" :disabled="busy">
        <legend>首页优先模式</legend>
        <label v-for="option in HOME_MODE_OPTIONS" :key="option.value" class="option-row" :class="{chosen: selectedHome === option.value}">
          <input v-model="selectedHome" type="radio" name="preference-home-mode" :value="option.value" />
          <span><strong>{{ option.label }}</strong><small>{{ option.description }}</small></span>
        </label>
      </fieldset>
      <fieldset class="preference-group" :disabled="busy">
        <legend>默认解读口径（行情页仍可随时切换）</legend>
        <label v-for="option in EXPLANATION_STYLE_OPTIONS" :key="option.value" class="option-row inline" :class="{chosen: selectedStyle === option.value}">
          <input v-model="selectedStyle" type="radio" name="preference-explanation-style" :value="option.value" />
          <span><strong>{{ option.label }}</strong><small>{{ option.description }}</small></span>
        </label>
      </fieldset>
      <p v-if="error" class="error" role="alert" data-test="preference-error">{{ error }}</p>
      <p v-if="status" class="status" role="status" data-test="preference-status">{{ status }}</p>
      <div class="actions">
        <button type="button" class="primary" data-test="preference-save" :disabled="busy" @click="save">{{ busy ? '正在保存…' : '保存使用偏好' }}</button>
        <button type="button" data-test="preference-reset" :disabled="busy" @click="restore">恢复默认</button>
      </div>
    </template>
  </section>
</template>

<style scoped>
.preference-settings{min-width:0}
.preference-settings h2{font-size:20px;margin:0 0 8px}
.hint{margin:0 0 12px;line-height:1.6}
.current{font-size:14px;color:var(--muted);margin:0 0 12px;overflow-wrap:anywhere}
.preference-group{border:0;padding:0;margin:0 0 14px;min-width:0}
.preference-group legend{font-weight:600;font-size:14px;margin-bottom:8px;padding:0}
.option-row{display:flex;gap:8px;align-items:flex-start;padding:8px 10px;border:1px solid var(--border);border-radius:8px;margin-bottom:8px;cursor:pointer;background:var(--surface);min-width:0}
.option-row.chosen{border-color:var(--accent);background:color-mix(in srgb,var(--accent) 7%,var(--surface))}
.option-row input{margin-top:3px;width:16px;height:16px;flex:none;accent-color:var(--accent)}
.option-row span{min-width:0}
.option-row strong,.option-row small{display:block;overflow-wrap:anywhere}
.option-row small{font-size:13px;color:var(--muted);line-height:1.5}
.actions{display:flex;gap:10px;flex-wrap:wrap;margin-top:10px}
button{font:inherit;min-height:44px;padding:8px 14px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:var(--ink);cursor:pointer}
button.primary{background:var(--action-bg,var(--accent));border-color:transparent;color:#fff;font-weight:600}
button:disabled{opacity:.6;cursor:default}
button:focus-visible,input:focus-visible{outline:3px solid var(--accent);outline-offset:2px}
.error{color:#b42318;font-size:14px;margin:8px 0 0;overflow-wrap:anywhere}
.status{color:var(--accent);font-size:14px;margin:8px 0 0;overflow-wrap:anywhere}
.load-error p{color:#b42318;font-size:14px;margin:0 0 8px}
</style>
