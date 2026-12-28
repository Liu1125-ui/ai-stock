<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { rename, changePassword } from '../../api/auth'
import { useAuthStore } from '../../stores/auth'
import EmailChangeForm from './EmailChangeForm.vue'
import NotificationPreferences from './NotificationPreferences.vue'
import PreferenceSettings from './PreferenceSettings.vue'
import InvestmentPreferences from './InvestmentPreferences.vue'

const auth = useAuthStore()
const router = useRouter()
const nickname = ref('')
const avatarStyle = ref('default')
const avatarDraft = ref<string>()
const avatarError = ref('')
const readingAvatar = ref(false)
let avatarSelection = 0
const savedAvatar = computed(() => auth.profile?.avatarImage ? 'data:image/jpeg;base64,' + auth.profile.avatarImage : '')
const previewAvatar = computed(() => avatarDraft.value ?? savedAvatar.value)

function selectAvatar(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return

  const selection = ++avatarSelection
  readingAvatar.value = false
  avatarError.value = ''
  if (!['image/jpeg', 'image/png'].includes(file.type) || file.size === 0 || file.size > 512 * 1024) {
    avatarError.value = '请选择 512 KB 以内的 JPG 或 PNG 图片'
    return
  }

  readingAvatar.value = true
  const reader = new FileReader()
  reader.onloadend = () => {
    if (selection !== avatarSelection) return
    readingAvatar.value = false
    if (typeof reader.result !== 'string') {
      avatarError.value = '无法读取图片，请重新选择'
      return
    }
    avatarDraft.value = reader.result
    profileSaved.value = false
  }
  reader.readAsDataURL(file)
}

function removeAvatar() {
  avatarSelection++
  readingAvatar.value = false
  avatarError.value = ''
  avatarDraft.value = savedAvatar.value ? '' : undefined
  profileSaved.value = false
}

function invalidPreview() {
  if (!avatarDraft.value) return
  avatarDraft.value = undefined
  avatarError.value = '图片无法预览，请重新选择'
}

onUnmounted(() => { avatarSelection++ })
const oldPassword = ref('')
const newPassword = ref('')
const confirmation = ref('')
const profileError = ref('')
const profileSaved = ref(false)
const savingProfile = ref(false)
const passwordError = ref('')
const changingPassword = ref(false)

function resetProfileFields() {
  nickname.value = auth.profile?.nickname || ''
  avatarStyle.value = auth.profile?.avatarStyle || 'default'
}

onMounted(resetProfileFields)

async function save() {
  if (!auth.profile || savingProfile.value || changingPassword.value || readingAvatar.value) return
  savingProfile.value = true
  profileError.value = ''
  profileSaved.value = false
  try {
    const image = avatarDraft.value?.split(',', 2).at(-1)
    auth.profile = await rename(nickname.value, auth.profile.revision, avatarStyle.value, image)
    avatarDraft.value = undefined
    avatarError.value = ''
    resetProfileFields()
    profileSaved.value = true
  } catch (e) {
    profileError.value = (e as Error).message
    await auth.refresh().catch(() => {})
    resetProfileFields()
  } finally {
    savingProfile.value = false
  }
}

async function password() {
  if (savingProfile.value || changingPassword.value) return
  if (newPassword.value !== confirmation.value) {
    passwordError.value = '两次输入的新密码不一致'
    return
  }
  changingPassword.value = true
  passwordError.value = ''
  try {
    await changePassword(oldPassword.value, newPassword.value)
    auth.forget()
    oldPassword.value = ''
    newPassword.value = ''
    confirmation.value = ''
    await router.push('/login')
  } catch (e) {
    passwordError.value = (e as Error).message
  } finally {
    changingPassword.value = false
  }
}
</script>

<template>
  <main class="account-wrap">
    <div class="profile-shell">
      <h1>个人中心</h1>

      <template v-if="auth.profile">
        <header class="profile-summary" data-testid="account-summary">
          <span class="profile-avatar summary-avatar" :data-style="auth.profile.avatarStyle" aria-hidden="true">
            <img v-if="savedAvatar" :src="savedAvatar" alt="" />
            <template v-else>{{ Array.from(auth.profile.nickname)[0] || '我' }}</template>
          </span>
          <div class="summary-identity">
            <p class="saved-name">{{ auth.profile.nickname || '未设置昵称' }}</p>
            <p class="account-email">{{ auth.profile.email }}</p>
          </div>
          <dl class="summary-facts">
            <div><dt>账户角色</dt><dd>{{ auth.isAdmin ? '管理员' : '普通用户' }}</dd></div>
          </dl>
        </header>

        <div class="settings-grid">
          <section class="account-card settings-card" aria-labelledby="profile-details-title">
            <h2 id="profile-details-title">个人资料</h2>
            <el-form label-position="top" @submit.prevent="save">
              <el-form-item label="昵称" for="profile-nickname">
                <el-input id="profile-nickname" v-model="nickname" autocomplete="nickname" :disabled="savingProfile" @input="profileSaved = false" />
              </el-form-item>
              <fieldset class="avatar-settings">
                <legend>头像</legend>
                <div class="avatar-field">
                  <span class="profile-avatar" :data-style="avatarStyle" data-testid="avatar-preview" aria-hidden="true">
                    <img v-if="previewAvatar" :src="previewAvatar" alt="" @error="invalidPreview" />
                    <template v-else>{{ Array.from(nickname.trim())[0] || '我' }}</template>
                  </span>
                  <div class="avatar-controls">
                    <label class="avatar-upload">
                      <span>{{ previewAvatar ? '更换图片' : '上传图片' }}</span>
                      <input type="file" accept="image/jpeg,image/png" aria-describedby="avatar-help" :disabled="savingProfile" @change="selectAvatar" />
                    </label>
                    <el-button v-if="previewAvatar" data-testid="remove-avatar" :disabled="savingProfile" @click="removeAvatar">移除图片</el-button>
                  </div>
                </div>
                <p id="avatar-help" class="avatar-hint">支持 JPG、PNG，最大 512 KB。选择后点击保存。</p>
                <p v-if="avatarError" class="avatar-error" role="alert">{{ avatarError }}</p>
                <div v-if="!previewAvatar" class="avatar-field avatar-palette">
                  <label for="profile-avatar-style">头像配色</label>
                  <select id="profile-avatar-style" v-model="avatarStyle" aria-label="头像样式" :disabled="savingProfile" @change="profileSaved = false">
                    <option value="default">默认</option>
                    <option value="ocean">海蓝</option>
                    <option value="jade">青绿</option>
                    <option value="plum">梅紫</option>
                    <option value="amber">琥珀</option>
                  </select>
                </div>
              </fieldset>
              <el-alert v-if="profileError" :title="profileError" type="error" :closable="false" role="alert" />
              <div class="profile-save">
                <el-button type="primary" native-type="submit" :disabled="changingPassword || readingAvatar" :loading="savingProfile">保存个人资料</el-button>
                <span v-if="profileSaved" class="saved-feedback" role="status">个人资料已保存</span>
              </div>
            </el-form>
          </section>

          <section class="account-card settings-card security-card" aria-labelledby="security-title">
            <h2 id="security-title">账号安全</h2>
            <EmailChangeForm :email-verified="auth.profile.emailVerified" />
            <details class="password-section">
              <summary>修改密码</summary>
              <p class="hint small">修改成功后，所有设备都需要重新登录。</p>
              <el-form label-position="top" @submit.prevent="password">
                <el-form-item label="当前密码" for="profile-current-password">
                  <el-input id="profile-current-password" v-model="oldPassword" type="password" show-password autocomplete="current-password" :disabled="changingPassword" />
                </el-form-item>
                <el-form-item label="新密码" for="profile-new-password">
                  <el-input id="profile-new-password" v-model="newPassword" type="password" show-password autocomplete="new-password" :disabled="changingPassword" />
                </el-form-item>
                <el-form-item label="确认新密码" for="profile-confirm-password">
                  <el-input id="profile-confirm-password" v-model="confirmation" type="password" show-password autocomplete="new-password" :disabled="changingPassword" />
                </el-form-item>
                <el-alert v-if="passwordError" :title="passwordError" type="error" :closable="false" role="alert" />
                <el-button native-type="submit" :disabled="savingProfile" :loading="changingPassword">修改密码并重新登录</el-button>
              </el-form>
            </details>
          </section>

          <PreferenceSettings />
          <NotificationPreferences class="account-card settings-card notification-card" />
          <InvestmentPreferences class="account-card settings-card investment-pref-card" show-security-anchor />
        </div>
      </template>
    </div>
  </main>
</template>

<style scoped>
.profile-shell { max-width: 1040px; margin: auto }
.profile-shell h1 { margin: 0 0 20px; font-size: clamp(24px, 4vw, 30px); line-height: 1.3 }
.profile-summary {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 16px;
  padding: clamp(16px, 4vw, 26px);
  margin-bottom: 16px;
  border: 1px solid var(--border);
  border-radius: 14px;
  background: linear-gradient(112deg, color-mix(in srgb, var(--accent) 9%, var(--surface)), var(--surface) 68%);
}
.summary-avatar { width: 56px; height: 56px; font-size: 24px }
.summary-identity { flex: 1 1 180px; min-width: 0; overflow-wrap: anywhere }
.saved-name { margin: 0; font-size: 21px; font-weight: 700 }
.account-email { margin: 4px 0 0; color: var(--muted); font-size: 14px }
.summary-facts { display: flex; flex-wrap: wrap; gap: 12px 26px; margin: 0 }
.summary-facts dt { color: var(--muted); font-size: 13px }
.summary-facts dd { margin: 4px 0 0; font-size: 14px; font-weight: 600 }
.settings-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); align-items: start; gap: 16px }
.settings-card { width: 100%; min-width: 0; margin: 0; padding: clamp(16px, 3vw, 24px) }
.settings-card h2 { margin: 0 0 16px }
.notification-card { grid-column: 1 / -1 }
.investment-pref-card { grid-column: 1 / -1 }
.avatar-field,.profile-save { display: flex; align-items: center; flex-wrap: wrap; gap: 12px }
.avatar-field .profile-avatar { width: 52px; height: 52px; font-size: 20px }
.avatar-settings { padding: 0; margin: 0 0 18px; border: 0; min-inline-size: 0 }
.avatar-settings legend { margin-bottom: 8px; color: var(--muted); font-size: 14px }
.avatar-controls { display: flex; align-items: center; flex-wrap: wrap; gap: 8px }
.avatar-controls .el-button { margin: 0 }
.avatar-upload {
  position: relative;
  display: inline-flex;
  align-items: center;
  min-height: 44px;
  padding-inline: 14px;
  border: 1px solid var(--border);
  border-radius: 8px;
  color: var(--accent);
  font-size: 14px;
}
.avatar-upload input { position: absolute; inset: 0; width: 100%; opacity: 0; cursor: pointer }
.avatar-upload:focus-within { outline: 2px solid var(--accent); outline-offset: 3px }
.avatar-upload:has(input:disabled) { opacity: .65 }
.avatar-hint, .avatar-error { margin: 6px 0 0; font-size: 13px; color: var(--muted) }
.avatar-error { color:light-dark(#a32e32,#ffabab) }
.avatar-palette { margin-top: 12px; color: var(--muted); font-size: 14px }
.avatar-field select {
  min-height: 44px;
  min-width: 120px;
  padding-inline: 12px;
  border: 1px solid var(--border);
  border-radius: 8px;
  color: var(--ink);
  background: var(--surface);
  font: inherit;
}
.avatar-field select:focus-visible, .password-section summary:focus-visible { outline: 2px solid var(--accent); outline-offset: 3px }
.saved-feedback { color: var(--muted); font-size: 14px }
.password-section { margin-top: 14px; border-top: 1px solid var(--border) }
.password-section summary { min-height: 44px; padding-block: 11px; color: var(--accent); cursor: pointer }
.password-section .hint { margin: 0 0 16px }
.settings-card :deep(.el-button) { min-height: 44px; max-width: 100% }
@media (max-width: 760px) {
  .settings-grid { grid-template-columns: minmax(0, 1fr) }
}
@media (max-width: 480px) {
  .summary-identity { flex-basis: 0 }
  .summary-facts { flex-basis: 100%; padding-top: 12px; border-top: 1px solid var(--border) }
}
</style>
