<script setup lang="ts">
import NotificationPreferences from './NotificationPreferences.vue'
import {onMounted,ref} from 'vue'
import {useRouter} from 'vue-router'
import {useAuthStore} from '../../stores/auth'
import {rename,changePassword} from '../../api/auth'
const auth=useAuthStore(),router=useRouter(),nickname=ref(''),oldPassword=ref(''),newPassword=ref(''),confirmation=ref(''),error=ref(''),success=ref(''),busy=ref(false)
onMounted(()=>{nickname.value=auth.profile?.nickname||''})
async function save(){if(!auth.profile)return;busy.value=true;error.value='';success.value='';try{auth.profile=await rename(nickname.value,auth.profile.revision);success.value='昵称已保存'}catch(e){error.value=(e as Error).message;await auth.refresh().catch(()=>{})}finally{busy.value=false}}
async function password(){if(newPassword.value!==confirmation.value){error.value='两次输入的新密码不一致';return}busy.value=true;error.value='';try{await changePassword(oldPassword.value,newPassword.value);auth.forget();oldPassword.value='';newPassword.value='';confirmation.value='';await router.push('/login')}catch(e){error.value=(e as Error).message}finally{busy.value=false}}
</script>
<template><main class="account-wrap"><section class="account-card wide"><p class="eyebrow">我的账户</p><h1>个人中心</h1><p class="hint">管理个人资料与登录安全。</p>
<el-alert v-if="error" :title="error" type="error" :closable="false" role="alert"/><el-alert v-if="success" :title="success" type="success" :closable="false"/>
<div v-if="auth.profile" class="profile-grid"><section><h2>账户资料</h2><el-descriptions :column="1"><el-descriptions-item label="邮箱">{{auth.profile.email}}</el-descriptions-item><el-descriptions-item label="邮箱状态">{{auth.profile.emailVerified?'已验证':'未验证'}}</el-descriptions-item><el-descriptions-item label="角色">{{auth.isAdmin?'管理员':'普通用户'}}</el-descriptions-item><el-descriptions-item label="实验权限">{{auth.profile.experimentAllowed?'已授予':'未授予'}}</el-descriptions-item></el-descriptions>
<el-form label-position="top" @submit.prevent="save"><el-form-item label="昵称"><el-input v-model="nickname" :disabled="busy"/></el-form-item><el-button type="primary" native-type="submit" :loading="busy">保存昵称</el-button></el-form></section>
<section><h2>修改密码</h2><p class="hint small">修改成功后，所有设备的登录会话都会失效，需要重新登录。</p><el-form label-position="top" @submit.prevent="password"><el-form-item label="当前密码"><el-input v-model="oldPassword" type="password" show-password autocomplete="current-password" :disabled="busy"/></el-form-item><el-form-item label="新密码"><el-input v-model="newPassword" type="password" show-password autocomplete="new-password" :disabled="busy"/></el-form-item><el-form-item label="确认新密码"><el-input v-model="confirmation" type="password" show-password autocomplete="new-password" :disabled="busy"/></el-form-item><el-button native-type="submit" :loading="busy">修改密码并重新登录</el-button></el-form></section></div><NotificationPreferences v-if="auth.profile"/></section></main></template>
