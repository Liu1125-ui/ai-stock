<script setup lang="ts">
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import ReadingTools from './components/ReadingTools.vue'
import PersonalReview from './components/PersonalReview.vue'
import NewUserGuide from './components/NewUserGuide.vue'
import PageState from './components/PageState.vue'
import QuickSearchDialog from './components/QuickSearchDialog.vue'
import CompareTrayBar from './components/CompareTrayBar.vue'
import QuickOrderDrawer from './components/QuickOrderDrawer.vue'
import QuickAlertDrawer from './components/QuickAlertDrawer.vue'
import {clearCompareTray,syncCompareTrayOwner} from './stores/compareTray'
import {restoreGuide} from './components/newUserGuide'
import {computed,onMounted,onUnmounted,ref,watch} from 'vue'
import {useRouter} from 'vue-router'
import {useAuthStore} from './stores/auth'
import {useWatchlistStore} from './stores/watchlist'
import {useInboxStore} from './stores/inbox'
import {useInvestmentPreferencesStore} from './stores/investmentPreferences'
import {darkMode,quotePalette,setDarkMode,setQuotePalette,resetReadingPreferences,clearReadingHistory,initReadingPreferences} from './stores/readingPreferences'
import {quotePaletteLabels,isQuotePalette} from './components/market/quotePalette'
const inbox=useInboxStore()
const investmentPreferences=useInvestmentPreferencesStore()
const auth=useAuthStore(),watchlist=useWatchlistStore(),router=useRouter(),error=ref(''),kind=ref<'error'|'expired'>('error'),recovery=ref<'account'|'page'|null>(null)
const navOpen=ref(false)
const routePath=computed(()=>router.currentRoute.value.path)
const routeFullPath=computed(()=>router.currentRoute.value.fullPath||routePath.value)
watch(()=>router.currentRoute.value.path,()=>{navOpen.value=false;closeMenus();if(auth.profile)void inbox.refresh()})
watch(()=>auth.profile?.userId,owner=>{syncCompareTrayOwner(owner||'');if(owner)initReadingPreferences(owner)},{immediate:true})
watch(()=>auth.profile?.userId,owner=>{if(owner)void inbox.refresh()},{immediate:true})
watch(()=>auth.profile?.userId,owner=>{if(owner&&(kind.value==='expired'||recovery.value==='account'))dismissNotice()})
function pageUnavailable(){kind.value='error';recovery.value='page';error.value='页面资源加载失败，请刷新页面后重试；已保存的数据保留。'}
function onGlobalKeydown(event:KeyboardEvent){if(event.key==='Escape'){navOpen.value=false;closeMenus()}}
onMounted(()=>{window.addEventListener('aistock:page-unavailable',pageUnavailable);window.addEventListener('keydown',onGlobalKeydown)})
onUnmounted(()=>{window.removeEventListener('aistock:page-unavailable',pageUnavailable);window.removeEventListener('keydown',onGlobalKeydown)})
async function checkAccount(){
 try{await auth.refresh();if(recovery.value==='account')dismissNotice()}
 catch{kind.value='error';recovery.value='account';error.value='账号服务暂时无法连接，请稍后重试'}
}
function dismissNotice(){error.value='';recovery.value=null}
function runRecovery(){if(recovery.value==='page')window.location.reload();else if(recovery.value==='account')void checkAccount()}
onMounted(()=>void checkAccount())
function expired(){
 if(auth.profile){clearCompareTray(auth.profile.userId);clearReadingHistory(auth.profile.userId);investmentPreferences.forget();auth.forget();watchlist.clear();resetReadingPreferences();kind.value='expired';recovery.value=null;error.value='登录已失效，请重新登录';void router.push({path:'/login',query:{returnTo:router.currentRoute.value.fullPath}})}
}
onMounted(()=>window.addEventListener('aistock:auth-required',expired))
onUnmounted(()=>window.removeEventListener('aistock:auth-required',expired))
async function logout(){
 const owner=auth.profile?.userId
 try{await auth.signOut();investmentPreferences.forget();watchlist.clear();if(owner){clearCompareTray(owner);clearReadingHistory(owner)}resetReadingPreferences();await router.push('/login')}
 catch(e){kind.value='error';recovery.value=null;error.value=(e as Error).message}
}
function isGroupActive(paths:string[],hash?:string){
 if(hash&&routeFullPath.value.includes(hash))return true
 return paths.some(path=>routePath.value===path||routePath.value.startsWith(path+'/'))
}
function closeMenus(except?:HTMLElement|null){
 document.querySelectorAll<HTMLDetailsElement>('.topbar details[open]').forEach(menu=>{if(menu!==except)menu.open=false})
}
function onMenuToggle(event:Event){
 const target=event.target as HTMLDetailsElement
 if(target.open)closeMenus(target)
}
function openQuickSearch(){window.dispatchEvent(new CustomEvent('aistock:open-quick-search'))}
function changePalette(event:Event){
 const value=(event.target as HTMLSelectElement).value
 if(isQuotePalette(value))setQuotePalette(value)
}
function changeDark(event:Event){setDarkMode((event.target as HTMLInputElement).checked)}
function onHeaderClick(event:MouseEvent){if((event.target as HTMLElement).closest('a'))closeMenus()}
function restoreFirstGuide(){if(!auth.profile)return;restoreGuide(auth.profile.userId);closeMenus();if(routePath.value!=='/')void router.push('/')}
</script>
<template>
  <el-config-provider :locale="zhCn">
  <header class="topbar" @click="onHeaderClick">
    <div class="topbar-main">
      <router-link class="brand" to="/" aria-label="股票时序分析 首页">股票时序分析</router-link>
      <template v-if="auth.profile">
        <button type="button" class="nav-toggle" aria-controls="primary-navigation" :aria-expanded="navOpen" @click="navOpen=!navOpen">导航</button>
      </template>
      <div v-if="auth.profile" class="topbar-navigation">
        <nav id="primary-navigation" aria-label="主导航" :class="{open:navOpen}">
          <router-link to="/" class="nav-link" :class="{active:isGroupActive(['/'])}">行情</router-link>
          <router-link to="/watchlist" class="nav-link" :class="{active:isGroupActive(['/watchlist'])}">自选</router-link>
          <details class="nav-dropdown" :class="{active:isGroupActive(['/portfolio','/simulation','/strategies'])}" @toggle="onMenuToggle">
            <summary>交易</summary>
            <div class="nav-menu" role="group" aria-label="交易">
              <router-link to="/portfolio">我的持仓</router-link>
              <router-link to="/simulation">模拟账户</router-link>
              <router-link to="/strategies">我的投资策略</router-link>
            </div>
          </details>
          <details class="nav-dropdown" :class="{active:isGroupActive(['/comparisons','/backtest'],'#scanner')}" @toggle="onMenuToggle">
            <summary>研究</summary>
            <div class="nav-menu" role="group" aria-label="研究">
              <router-link to="/#scanner">全市场选股</router-link>
              <router-link to="/comparisons">股票对比</router-link>
              <router-link to="/backtest">策略回测</router-link>
            </div>
          </details>
          <details class="nav-dropdown" :class="{active:isGroupActive(['/predictions','/ai'])}" @toggle="onMenuToggle">
            <summary>预测与AI</summary>
            <div class="nav-menu" role="group" aria-label="预测与AI">
              <router-link to="/predictions">预测记录</router-link>
              <router-link to="/ai">AI 问答</router-link>
            </div>
          </details>
          <div class="nav-pair" :class="{active:isGroupActive(['/messages','/alerts'])}">
            <router-link to="/messages" class="nav-link">消息<span v-if="inbox.count!==null&&inbox.count>0" class="unread-badge" :aria-label="inbox.count+'条未读消息'">{{ inbox.count>99?'99+':inbox.count }}</span></router-link>
            <router-link to="/alerts" class="nav-link nav-sub-link">预警</router-link>
          </div>
        </nav>
            <router-link v-if="auth.isAdmin" to="/admin/data-quality" class="nav-link mobile-quality">数据质量</router-link>
        <div class="mobile-drawer-extras" aria-label="移动端扩展操作">
          <button type="button" class="drawer-action" @click="navOpen=false;openQuickSearch()">全局快搜（/ 或 Ctrl+K）</button>
          <details class="nav-dropdown" @toggle="onMenuToggle">
            <summary>更多</summary>
            <div class="nav-menu" role="group" aria-label="移动端更多">
              <router-link to="/learn">学习中心</router-link>
              <router-link to="/announcements">公告</router-link>
              <router-link to="/feedback">用户反馈</router-link>
              <router-link to="/help">使用说明</router-link>
              <button type="button" class="menu-button" @click="navOpen=false;restoreFirstGuide()">重新显示新手引导</button>
            </div>
          </details>
          <details v-if="auth.isAdmin" class="nav-dropdown admin-drawer" @toggle="onMenuToggle">
            <summary>管理后台</summary>
            <nav class="nav-menu" aria-label="移动端管理导航">
              <router-link to="/admin/users">用户管理</router-link>
              <router-link to="/admin/feedback">反馈管理</router-link>
              <router-link to="/admin/announcements">公告管理</router-link>
              <router-link to="/admin/audits">操作审计</router-link>
              <router-link to="/admin/models">模型管理</router-link>
              <router-link to="/admin/tasks">任务管理</router-link>
              <router-link to="/admin/data">行情数据</router-link>
              <router-link to="/admin/data-quality">数据质量</router-link>
              <router-link to="/admin/statistics">运营统计</router-link>
            </nav>
          </details>
          <details class="nav-dropdown" @toggle="onMenuToggle">
            <summary>账户与显示（{{auth.profile.nickname}}）</summary>
            <div class="nav-menu account-menu" role="group" aria-label="移动端账户操作">
              <router-link to="/profile" class="profile-link">个人中心</router-link>
              <label class="menu-toggle"><input type="checkbox" :checked="darkMode" @change="changeDark"/>深色模式</label>
              <label class="menu-select">涨跌配色
                <select :value="quotePalette" aria-label="涨跌配色" @change="changePalette">
                  <option v-for="(label,key) in quotePaletteLabels" :key="key" :value="key">{{label}}</option>
                </select>
              </label>
              <button type="button" class="menu-button" @click="navOpen=false;logout()">退出登录</button>
            </div>
          </details>
        </div>
      </div>
      <div class="topbar-right" :class="{guest:!auth.profile}">
        <template v-if="auth.profile">
          <button type="button" class="quick-search-trigger" aria-label="打开全局快搜" title="全局快搜：/ 或 Ctrl+K" @click="openQuickSearch">快搜 <kbd>/</kbd></button>
          <label class="topbar-toggle"><input type="checkbox" :checked="darkMode" @change="changeDark"/>深色</label>
          <select class="topbar-palette" data-test="quote-palette" :value="quotePalette" aria-label="涨跌配色" @change="changePalette">
            <option v-for="(label,key) in quotePaletteLabels" :key="key" :value="key">{{label}}</option>
          </select>
          <details class="nav-dropdown more-menu" @toggle="onMenuToggle">
            <summary>更多</summary>
            <div class="nav-menu" role="group" aria-label="更多">
              <router-link to="/learn">学习中心</router-link>
              <router-link to="/announcements">公告</router-link>
              <router-link to="/feedback">用户反馈</router-link>
              <router-link to="/help">使用说明</router-link>
              <button type="button" class="menu-button" data-test="restore-new-user-guide" @click="restoreFirstGuide">重新显示新手引导</button>
            </div>
          </details>
          <details v-if="auth.isAdmin" class="admin-menu" @toggle="onMenuToggle">
            <summary>管理后台</summary>
            <nav class="nav-menu" aria-label="管理导航">
              <router-link to="/admin/users">用户管理</router-link>
              <router-link to="/admin/feedback">反馈管理</router-link>
              <router-link to="/admin/announcements">公告管理</router-link>
              <router-link to="/admin/audits">操作审计</router-link>
              <router-link to="/admin/models">模型管理</router-link>
              <router-link to="/admin/tasks">任务管理</router-link>
              <router-link to="/admin/data">行情数据</router-link>
              <router-link to="/admin/data-quality">数据质量</router-link>
              <router-link to="/admin/statistics">运营统计</router-link>
            </nav>
          </details>
          <details class="avatar-menu" @toggle="onMenuToggle">
            <summary aria-label="账户菜单">
              <span class="profile-avatar" :data-style="auth.profile.avatarStyle" aria-hidden="true">
                <img v-if="auth.profile.avatarImage" :src="'data:image/jpeg;base64,' + auth.profile.avatarImage" alt="" />
                <template v-else>{{ Array.from(auth.profile.nickname)[0] || '我' }}</template>
              </span>
              <span class="avatar-name">{{auth.profile.nickname}}</span>
            </summary>
            <div class="nav-menu account-menu" role="group" aria-label="账户操作">
              <router-link to="/profile" class="profile-link">个人中心</router-link>
              <button type="button" class="menu-button" @click="logout">退出登录</button>
            </div>
          </details>
        </template>
        <template v-else>
          <router-link to="/help" class="login-help">使用说明</router-link>
          <router-link to="/login">登录</router-link>
          <router-link to="/register">注册</router-link>
        </template>
      </div>
    </div>
  </header>
  <nav v-if="auth.profile" class="mobile-tabbar" aria-label="移动端快捷导航">
    <router-link to="/" :class="{active:isGroupActive(['/'])}"><span aria-hidden="true">⌂</span>行情</router-link>
    <router-link to="/watchlist" :class="{active:isGroupActive(['/watchlist'])}"><span aria-hidden="true">★</span>自选</router-link>
    <router-link to="/portfolio" :class="{active:isGroupActive(['/portfolio','/simulation','/strategies'])}"><span aria-hidden="true">¥</span>交易</router-link>
    <router-link to="/messages" :class="{active:isGroupActive(['/messages','/alerts'])}"><span aria-hidden="true">✉</span>消息<span v-if="inbox.count!==null&&inbox.count>0" class="unread-dot" :aria-label="inbox.count+'条未读消息'"></span></router-link>
  </nav>
  <NewUserGuide v-if="auth.profile && routePath==='/'" :key="auth.profile.userId" :user-id="auth.profile.userId"/>
  <PageState v-if="error" :kind="kind" :message="error" :action-label="recovery==='page'?'刷新页面':recovery==='account'?'重试连接':undefined" dismissible @action="runRecovery" @dismiss="dismissNotice"/>
  <div v-if="auth.profile&&routePath==='/'" style="max-width:1180px;margin:auto;padding:0 20px"><PersonalReview :key="auth.profile.userId"/></div>
  <router-view/>
  <ReadingTools v-if="auth.profile" :key="auth.profile.userId" :owner="auth.profile.userId"/>
  <CompareTrayBar v-if="auth.profile"/>
  <QuickOrderDrawer v-if="auth.profile"/>
  <QuickAlertDrawer v-if="auth.profile"/>
  <QuickSearchDialog :enabled="!!auth.profile"/>
  </el-config-provider>
</template>
<style>
.profile-link{display:inline-flex;align-items:center;gap:6px;min-height:44px}.profile-avatar{width:28px;height:28px;display:inline-grid;place-items:center;flex:none;border-radius:50%;background:light-dark(#e3ebf7,#22334b);color:light-dark(#213c67,#a8cfff);font-weight:700;overflow:hidden}.profile-avatar img{width:100%;height:100%;object-fit:cover}.profile-avatar[data-style=ocean]{background:light-dark(#d7ebff,#22334b);color:light-dark(#123d66,#a8cfff)}.profile-avatar[data-style=jade]{background:light-dark(#d7f3e4,#193832);color:light-dark(#154b36,#80e3b4)}.profile-avatar[data-style=plum]{background:light-dark(#eee2f6,#22334b);color:light-dark(#532a66,#dbe7f7)}.profile-avatar[data-style=amber]{background:light-dark(#fff0cc,#392731);color:light-dark(#5f3a0a,#ffda95)}
.unread-badge{display:inline-block;background:var(--action-bg,var(--accent));color:#fff;font-size:11px;line-height:18px;min-width:18px;text-align:center;border-radius:9px;padding:0 5px;margin-left:4px}
.unread-dot{display:inline-block;width:7px;height:7px;margin-left:3px;border-radius:50%;background:var(--rise-color)}
:root{color-scheme:light;--action-bg:#315ed0;--surface:#fff;--canvas:#f4f7fb;--ink:#17253d;--muted:#526179;--border:#dbe3ed;--accent:#315ed0;--el-color-primary:var(--accent);--rise-color:#c93b4b;--fall-color:#1f8a5b;--flat-color:#5f6f85;--rise-bg:rgba(201,59,75,.11);--fall-bg:rgba(31,138,91,.12)}
:root[data-quote-palette="intl"]{--rise-color:#1f8a5b;--fall-color:#c93b4b;--flat-color:#5f6f85;--rise-bg:rgba(31,138,91,.12);--fall-bg:rgba(201,59,75,.11)}
:root[data-quote-palette="cvd"]{--rise-color:#c25700;--fall-color:#1b5ec7;--flat-color:#5f6f85;--rise-bg:rgba(194,87,0,.13);--fall-bg:rgba(27,94,199,.12)}
html.dark{--rise-color:#ff8f8f;--fall-color:#6ed8a6;--flat-color:#b6c6db;--rise-bg:rgba(201,59,75,.25);--fall-bg:rgba(31,138,91,.24)}
html.dark:root[data-quote-palette="intl"]{--rise-color:#6ed8a6;--fall-color:#ff8f8f;--rise-bg:rgba(31,138,91,.24);--fall-bg:rgba(201,59,75,.25)}
html.dark:root[data-quote-palette="cvd"]{--rise-color:#ff9f4a;--fall-color:#7db4ff;--rise-bg:rgba(194,87,0,.25);--fall-bg:rgba(27,94,199,.28)}
:root[data-quote-palette="cvd"] .quote-change[data-direction="up"]::before{content:"▲ "}
:root[data-quote-palette="cvd"] .quote-change[data-direction="down"]::before{content:"▼ "}
:root[data-quote-palette="cvd"] .count[data-direction="up"] span::before{content:"▲ "}
:root[data-quote-palette="cvd"] .count[data-direction="down"] span::before{content:"▼ "}
*{box-sizing:border-box}body{margin:0;background:var(--canvas);color:var(--ink);font:16px/1.6 "Microsoft YaHei",system-ui,sans-serif}a{color:var(--accent);text-decoration:none}a:focus-visible,button:focus-visible,summary:focus-visible,input:focus-visible,select:focus-visible,textarea:focus-visible{outline:3px solid var(--accent);outline-offset:2px}
.topbar{background:var(--surface);border-bottom:1px solid var(--border);padding:0 max(24px,calc((100vw - 1180px)/2))}
.topbar-main{display:flex;align-items:center;gap:12px;min-height:64px;flex-wrap:nowrap}
.brand{font-size:19px;font-weight:700;color:var(--ink);white-space:nowrap;flex:none;min-height:44px;display:inline-flex;align-items:center}
.topbar-navigation{flex:1 1 auto;min-width:0}
.topbar nav[aria-label="主导航"]{display:flex;align-items:center;gap:2px;flex-wrap:nowrap}
.topbar-right{display:flex;align-items:center;gap:4px;flex:none;min-width:0}
.nav-link,.nav-dropdown>summary,.more-menu>summary,.admin-menu>summary,.avatar-menu>summary{display:inline-flex;align-items:center;gap:3px;min-height:44px;padding:4px 9px;border-radius:7px;color:var(--ink);white-space:nowrap;cursor:pointer;font:inherit;font-size:14px}
.nav-link:hover,.nav-dropdown>summary:hover,.more-menu>summary:hover,.admin-menu>summary:hover,.avatar-menu>summary:hover{background:var(--canvas)}
.nav-link.active,.nav-dropdown.active>summary,.nav-pair.active .nav-link:first-child{background:light-dark(#e9effb,#22334b);color:var(--ink);font-weight:700}
.nav-dropdown,.more-menu,.admin-menu,.avatar-menu{position:relative}
.nav-dropdown>summary,.more-menu>summary,.admin-menu>summary,.avatar-menu>summary{list-style:none}
.nav-dropdown>summary::-webkit-details-marker,.more-menu>summary::-webkit-details-marker,.admin-menu>summary::-webkit-details-marker,.avatar-menu>summary::-webkit-details-marker{display:none}
.nav-dropdown>summary::after,.more-menu>summary::after,.admin-menu>summary::after{content:"▾";font-size:10px;color:var(--muted);margin-left:1px}
.nav-menu{position:absolute;left:0;top:calc(100% + 2px);z-index:70;display:grid;min-width:150px;background:var(--surface);border:1px solid var(--border);border-radius:10px;padding:5px;box-shadow:0 8px 20px #17253d1a}
.nav-menu a,.nav-menu .menu-button,.nav-menu .menu-toggle,.nav-menu .menu-select{display:flex;align-items:center;justify-content:flex-start;gap:6px;min-height:42px;padding:4px 9px;border:0;border-radius:6px;background:transparent;color:var(--ink);font:inherit;font-size:14px;text-align:left;white-space:nowrap;cursor:pointer;width:100%}
.nav-menu :is(a,.menu-button,.menu-toggle,.menu-select):hover{background:var(--canvas)}
.nav-menu a.router-link-exact-active,.nav-menu a.router-link-active{background:light-dark(#e9effb,#22334b);font-weight:700}
.nav-menu select{min-height:34px;max-width:130px;margin-left:auto;border:1px solid var(--border);border-radius:6px;background:var(--surface);color:var(--ink);font:inherit}
.nav-pair{display:flex;align-items:center;gap:0}
.nav-sub-link{font-size:13px;color:var(--muted);padding-inline:6px}
.quick-search-trigger{display:inline-flex;align-items:center;gap:4px;min-height:44px;padding:4px 7px;border:1px solid var(--border);border-radius:8px;background:transparent;color:var(--muted);font:inherit;font-size:13px;cursor:pointer;white-space:nowrap}
.quick-search-trigger kbd{font:inherit;font-size:11px;padding:0 4px;border:1px solid var(--border);border-radius:4px;background:var(--canvas)}
.quick-search-trigger:hover{color:var(--accent);border-color:var(--accent)}
.topbar-toggle{display:inline-flex;align-items:center;gap:3px;min-height:44px;font-size:13px;color:var(--muted);cursor:pointer;white-space:nowrap}
.topbar-palette{min-height:34px;max-width:96px;border:1px solid var(--border);border-radius:7px;background:var(--surface);color:var(--ink);font:inherit;font-size:12px}
.mobile-drawer-extras{display:none}
.drawer-action{display:flex;align-items:center;width:100%;min-height:44px;padding:4px 9px;border:0;border-radius:7px;background:transparent;color:var(--accent);font:inherit;font-size:14px;font-weight:600;text-align:left;cursor:pointer}
.drawer-action:hover{background:var(--canvas)}
.avatar-menu>summary{padding-inline:5px}
.avatar-name{max-width:68px;overflow:hidden;text-overflow:ellipsis}
.avatar-menu .nav-menu{left:auto;right:0;min-width:190px}
.admin-menu>summary{color:var(--accent)}
.nav-link.mobile-quality{display:none}
@media(max-width:768px){.nav-link.mobile-quality{display:inline-flex}}
.admin-menu .nav-menu{min-width:150px}
.more-menu .nav-menu{left:auto;right:0}
.nav-toggle{display:none;min-height:44px;padding:6px 12px;border:1px solid var(--border);border-radius:8px;background:var(--surface);color:var(--accent);font:inherit;cursor:pointer;flex:none}
.login-help{display:inline-flex;align-items:center;min-height:44px;padding:4px 8px;color:var(--ink)}
.topbar-right>a:not(.login-help){display:inline-flex;align-items:center;min-height:44px;padding:4px 8px}
.account-wrap{padding:48px 24px 72px}.account-card{background:var(--surface);border:1px solid var(--border);border-radius:12px;padding:32px;margin:auto}.narrow{max-width:480px}.wide{max-width:1100px}.account-card h1{font-size:28px;line-height:1.3;margin:6px 0 12px}.account-card h2{font-size:20px;margin:0 0 20px}.eyebrow{font-size:13px;font-weight:600;color:var(--accent);margin:0}.hint{color:var(--muted);margin-bottom:24px}.small{font-size:13px}.full{width:100%}.footnote{text-align:center;color:var(--muted);margin:24px 0 0}.inline-field{display:flex;gap:12px;width:100%}.account-card .el-alert{margin-bottom:18px}.el-form-item{margin-bottom:22px}.el-input__wrapper{min-height:44px}.el-button{min-height:40px}.profile-grid{display:grid;grid-template-columns:1fr 1fr;gap:64px}.filter-row{display:flex;align-items:center;flex-wrap:wrap;gap:16px}.filter-row .el-form-item{margin:0}.el-pagination{margin-top:24px}
.mobile-tabbar{display:none}
@media(max-width:1100px){.topbar{padding-inline:12px;gap:6px}.topbar-main{gap:4px}.brand{font-size:17px}.nav-link,.nav-dropdown>summary,.more-menu>summary,.admin-menu>summary{font-size:13px;padding-inline:5px}.nav-sub-link{padding-inline:4px}.topbar-palette,.avatar-name,.quick-search-trigger kbd{display:none}.topbar-toggle{font-size:0;gap:0}.topbar-toggle input{margin:0}}
@media(max-width:920px){.topbar-toggle{display:none}.brand{font-size:16px}.nav-link,.nav-dropdown>summary,.more-menu>summary,.admin-menu>summary{font-size:12.5px;padding-inline:4px}.quick-search-trigger{padding-inline:6px;font-size:12px}}
@media(max-width:768px){
 .topbar{padding:0 12px}.topbar-main{min-height:56px;flex-wrap:wrap}.brand{font-size:17px}.nav-toggle{display:inline-flex;align-items:center;margin-inline-start:auto}.topbar-navigation{order:5;flex-basis:100%;display:none}.topbar-navigation:has(nav.open){display:block;padding-bottom:8px}.topbar nav[aria-label="主导航"]{display:none;flex-direction:column;align-items:stretch;gap:2px;border-top:1px solid var(--border);padding-top:6px}.topbar nav[aria-label="主导航"].open{display:flex}
 .topbar-navigation:has(nav.open) .mobile-drawer-extras{display:flex;flex-direction:column;gap:2px;margin-top:6px;padding-top:6px;border-top:1px solid var(--border)}
 .admin-drawer>summary{color:var(--accent)}
 .nav-link,.nav-dropdown>summary,.more-menu>summary,.admin-menu>summary,.avatar-menu>summary{width:100%;justify-content:space-between}
 .nav-dropdown,.more-menu,.admin-menu,.avatar-menu{width:100%}
 .nav-dropdown .nav-menu,.more-menu .nav-menu,.admin-menu .nav-menu,.avatar-menu .nav-menu{position:static;box-shadow:none;border:0;padding:0 0 0 10px;min-width:0}
 .topbar-right:not(.guest){display:none}.topbar-right.guest{margin-inline-start:auto;gap:2px}.topbar-right.guest a{font-size:13px;padding-inline:6px}
 .mobile-tabbar{display:grid;grid-template-columns:repeat(4,1fr);position:fixed;left:0;right:0;bottom:0;z-index:80;min-height:56px;background:var(--surface);border-top:1px solid var(--border);padding-bottom:env(safe-area-inset-bottom)}
 .mobile-tabbar a{display:flex;flex-direction:column;align-items:center;justify-content:center;gap:1px;min-height:56px;color:var(--muted);font-size:12px}
 .mobile-tabbar a.active{color:var(--accent);font-weight:700}
 body{padding-bottom:60px}.account-wrap{padding:24px 16px}.account-card{padding:24px 18px}.profile-grid{grid-template-columns:1fr;gap:40px}.account-card h1{font-size:24px}.filter-row{align-items:stretch;flex-direction:column}.inline-field{gap:8px}
}
@media(prefers-reduced-motion:reduce){*{scroll-behavior:auto!important;transition:none!important}}
</style>