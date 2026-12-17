<script setup lang="ts">
import {computed, ref, watch} from 'vue'
import {HOME_MODE_OPTIONS, type HomeMode} from '../api/learning'
import {useAuthStore} from '../stores/auth'
import {usePreferencesStore} from '../stores/preferences'

const auth = useAuthStore()
const prefs = usePreferencesStore()
const selected = ref<HomeMode>('BEGINNER')
const touched = ref(false)
const busy = ref(false)
const error = ref('')
const owner = computed(() => auth.profile?.userId || '')
const visible = computed(() => !!auth.profile && prefs.value?.onboardingState === 'PENDING')

watch(owner, id => {
  touched.value = false
  error.value = ''
  selected.value = prefs.value?.homeMode || 'BEGINNER'
  if (id) void prefs.ensure(id).catch(() => {})
}, {immediate: true})

watch(() => prefs.value?.homeMode, mode => {
  if (!touched.value && mode) selected.value = mode
})

function choose(mode: HomeMode) {
  touched.value = true
  selected.value = mode
}

async function save() {
  if (busy.value || !owner.value) return
  busy.value = true
  error.value = ''
  try {
    await prefs.save(selected.value, prefs.value?.explanationStyle || 'PLAIN', owner.value)
  } catch (cause) {
    error.value = (cause as Error).message || '偏好保存失败，请稍后重试'
  } finally {
    busy.value = false
  }
}

async function skip() {
  if (busy.value || !owner.value) return
  busy.value = true
  error.value = ''
  try {
    await prefs.skip(owner.value)
  } catch (cause) {
    error.value = (cause as Error).message || '跳过失败，请稍后重试'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <section v-if="visible" class="preference-onboarding" data-test="preference-onboarding" aria-labelledby="preference-onboarding-title">
    <div class="heading">
      <div>
        <p class="eyebrow">首次使用偏好</p>
        <h2 id="preference-onboarding-title">先选一个首页优先级，也可以稍后再设置</h2>
      </div>
      <router-link to="/learn" class="text-link">先去学习中心</router-link>
    </div>
    <p class="hint">偏好只影响首页卡片顺序、默认解读口径与学习推荐，不改变账号权限、历史持仓、预测或模拟记录。可随时在个人中心修改或恢复默认。</p>
    <fieldset class="mode-grid" :disabled="busy">
      <legend class="sr-only">选择首页优先模式</legend>
      <label v-for="option in HOME_MODE_OPTIONS" :key="option.value" class="mode-option" :class="{chosen: selected === option.value}">
        <input type="radio" name="onboarding-home-mode" :value="option.value" :checked="selected === option.value" @change="choose(option.value)" />
        <span><strong>{{ option.label }}</strong><small>{{ option.description }}</small></span>
      </label>
    </fieldset>
    <p v-if="error" class="error" role="alert" data-test="onboarding-error">{{ error }}</p>
    <div class="actions">
      <button type="button" class="primary" data-test="onboarding-save" :disabled="busy" @click="save">{{ busy ? '正在保存…' : '保存偏好' }}</button>
      <button type="button" data-test="onboarding-skip" :disabled="busy" @click="skip">先跳过，使用默认</button>
      <span>默认：新手优先学习 · 通俗解读</span>
    </div>
  </section>
</template>

<style scoped>
.preference-onboarding{border:1px solid var(--border);border-radius:16px;background:var(--surface);padding:20px;margin-bottom:18px;box-shadow:0 4px 16px rgb(24 45 80 / 4%)}
.heading{display:flex;justify-content:space-between;align-items:flex-start;gap:12px;flex-wrap:wrap}
.eyebrow{font-size:13px;font-weight:600;color:var(--accent);margin:0}
h2{font-size:19px;line-height:1.4;margin:4px 0 8px}
.hint{font-size:14px;color:var(--muted);line-height:1.6;margin:0 0 12px;overflow-wrap:anywhere}
.text-link{display:inline-flex;align-items:center;min-height:44px;font-size:14px}
.mode-grid{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:10px;border:0;padding:0;margin:0;min-width:0}
.mode-option{display:flex;gap:8px;align-items:flex-start;border:1px solid var(--border);border-radius:10px;padding:10px 12px;min-width:0;cursor:pointer;background:var(--canvas)}
.mode-option.chosen{border-color:var(--accent);background:color-mix(in srgb,var(--accent) 8%,var(--surface))}
.mode-option input{margin-top:4px;flex:none;width:16px;height:16px;accent-color:var(--accent)}
.mode-option span{min-width:0}
.mode-option strong,.mode-option small{display:block;overflow-wrap:anywhere}
.mode-option small{font-size:13px;color:var(--muted);line-height:1.5;margin-top:2px}
.error{color:#b42318;font-size:14px;margin:10px 0 0}
.actions{display:flex;align-items:center;gap:10px;flex-wrap:wrap;margin-top:12px}
button{font:inherit;min-height:44px;padding:8px 14px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:var(--ink);cursor:pointer}
button.primary{background:var(--action-bg,var(--accent));border-color:transparent;color:#fff;font-weight:600}
button:disabled{opacity:.6;cursor:default}
button:focus-visible,a:focus-visible,input:focus-visible{outline:3px solid var(--accent);outline-offset:2px}
.actions span{font-size:13px;color:var(--muted)}
.sr-only{position:absolute;width:1px;height:1px;overflow:hidden;clip-path:inset(50%)}
@media(max-width:760px){.mode-grid{grid-template-columns:1fr 1fr}}
@media(max-width:480px){.mode-grid{grid-template-columns:1fr}.preference-onboarding{padding:14px}}
</style>
