<script setup lang="ts">
import {onUnmounted,ref} from 'vue'
import {useRouter} from 'vue-router'
import * as api from '../../api/auth'
import {useAuthStore} from '../../stores/auth'
import {useWatchlistStore} from '../../stores/watchlist'
import {validEmail,validPassword} from './validation'

type Field='email'|'code'|'password'|'confirmation'
const router=useRouter(),auth=useAuthStore(),watchlist=useWatchlistStore()
const email=ref(''),code=ref(''),password=ref(''),confirmation=ref('')
const challenge=ref<api.PasswordResetChallenge|null>(null)
const errors=ref<Partial<Record<Field,string>>>({})
const error=ref(''),notice=ref(''),sending=ref(false),busy=ref(false),resendLocked=ref(false)
let resendTimer:ReturnType<typeof setTimeout>|undefined
function message(e:unknown){return e instanceof Error?e.message:'操作未完成，请稍后再试。'}
function lockResend(until:string){
 if(resendTimer)clearTimeout(resendTimer)
 const wait=Date.parse(until)-Date.now()
 resendLocked.value=wait>0
 if(wait>0)resendTimer=setTimeout(()=>{resendLocked.value=false;resendTimer=undefined},wait)
}
async function request(){
 if(sending.value)return
 errors.value={}
 if(!validEmail(email.value)){errors.value={email:'请输入有效邮箱'};return}
 sending.value=true;error.value=''
 try{
  const issued=await api.requestPasswordReset(email.value.trim())
  challenge.value=issued
  code.value=''
  notice.value='如果该邮箱已注册且账号可用，验证码将发送至邮箱。请检查收件箱和垃圾邮件；验证码10分钟内有效。'
  lockResend(issued.resendAfter)
 }catch(e){error.value=message(e)}finally{sending.value=false}
}
function changeEmail(){
 if(sending.value||busy.value)return
 challenge.value=null;code.value='';password.value='';confirmation.value=''
 errors.value={};error.value='';notice.value='';resendLocked.value=false
 if(resendTimer)clearTimeout(resendTimer)
 resendTimer=undefined
}
async function submit(){
 if(busy.value)return
 errors.value={}
 if(!/^\d{6}$/.test(code.value))errors.value.code='请输入邮件中的6位验证码'
 if(!validPassword(password.value))errors.value.password='密码须为12至64个字符且不超过72字节'
 if(confirmation.value!==password.value)errors.value.confirmation='两次输入的密码不一致'
 if(Object.keys(errors.value).length)return
 if(!challenge.value){error.value='请先申请验证码';return}
 busy.value=true;error.value=''
 try{
  await api.confirmPasswordReset(challenge.value.challengeId,code.value,password.value)
  code.value='';password.value='';confirmation.value=''
  auth.forget();watchlist.clear()
  await router.push({path:'/login',query:{passwordReset:'1'}})
 }catch(e){error.value=message(e)}finally{busy.value=false}
}
onUnmounted(()=>{if(resendTimer)clearTimeout(resendTimer)})
</script>

<template>
 <main class="account-wrap">
  <section class="account-card narrow">
   <p class="eyebrow">账户访问</p>
   <h1>找回密码</h1>
   <p class="hint">通过已验证邮箱设置新密码。邮箱未注册或账号不可用时不会发送邮件，但页面提示相同。</p>
   <el-alert v-if="error" :title="error" type="error" :closable="false" role="alert"/>
   <template v-if="!challenge">
    <el-form label-position="top" @submit.prevent="request">
     <el-form-item label="注册邮箱">
      <el-input v-model="email" type="email" autocomplete="email" :disabled="sending"/>
      <p v-if="errors.email" class="field-error" role="alert">{{ errors.email }}</p>
     </el-form-item>
     <el-button type="primary" native-type="submit" :loading="sending" class="full">发送重置验证码</el-button>
    </el-form>
    <p class="footnote"><router-link to="/login">返回登录</router-link> · <router-link to="/help#email-code">邮件与验证码说明</router-link></p>
   </template>
   <template v-else>
    <el-alert v-if="notice" :title="notice" type="info" :closable="false"/>
    <p class="email-note">当前邮箱：{{ email.trim() }} <button class="link-button" type="button" :disabled="sending||busy" @click="changeEmail">更换邮箱</button></p>
    <el-form label-position="top" @submit.prevent="submit">
     <el-form-item label="邮箱验证码">
      <el-input id="reset-code" v-model="code" maxlength="6" inputmode="numeric" autocomplete="one-time-code" :disabled="busy"/>
      <p v-if="errors.code" class="field-error" role="alert">{{ errors.code }}</p>
     </el-form-item>
     <el-form-item label="新密码">
      <el-input id="reset-password" v-model="password" type="password" show-password autocomplete="new-password" :disabled="busy"/>
      <span class="hint small">12至64个字符，不超过72字节；空格也属于密码。</span>
      <p v-if="errors.password" class="field-error" role="alert">{{ errors.password }}</p>
     </el-form-item>
     <el-form-item label="确认新密码">
      <el-input id="reset-confirm" v-model="confirmation" type="password" show-password autocomplete="new-password" :disabled="busy"/>
      <p v-if="errors.confirmation" class="field-error" role="alert">{{ errors.confirmation }}</p>
     </el-form-item>
     <div class="actions">
      <el-button type="primary" native-type="submit" :loading="busy">设置新密码</el-button>
      <el-button native-type="button" :loading="sending" :disabled="resendLocked||busy" @click="request">重新发送验证码</el-button>
     </div>
    </el-form>
    <p v-if="resendLocked" class="hint small">发送后约 60 秒才能再次申请；请先检查垃圾邮件。</p>
    <p class="footnote"><router-link to="/help#email-code">收不到验证码？查看邮件与验证码说明</router-link></p>
   </template>
  </section>
 </main>
</template>

<style scoped>
.email-note{display:flex;align-items:center;flex-wrap:wrap;gap:8px 12px;margin:16px 0;font-size:14px;color:var(--muted);overflow-wrap:anywhere}
.link-button{min-height:44px;padding:4px 0;border:0;background:transparent;color:var(--accent);font:inherit;cursor:pointer;text-decoration:underline}
.link-button:disabled{opacity:.55;cursor:default}
.actions{display:flex;flex-wrap:wrap;align-items:center;gap:10px}
.actions .el-button{margin-left:0}
.hint.small{display:block;font-size:13px;line-height:1.6}
.field-error{margin:6px 0 0;color:light-dark(#a32e32,#ffabab);font-size:13px;line-height:1.5}
.footnote{line-height:1.8}
</style>
