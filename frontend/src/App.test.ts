import {beforeEach,expect,it,vi} from 'vitest'
import {mount,flushPromises} from '@vue/test-utils'
import {reactive} from 'vue'
import ElementPlus from 'element-plus'
import App from './App.vue'
import {useAuthStore} from './stores/auth'
const route=vi.hoisted(()=>({value:{path:'/profile',fullPath:'/profile'}}))
vi.mock('./stores/auth',()=>({useAuthStore:vi.fn()}))
vi.mock('./stores/watchlist',()=>({useWatchlistStore:()=>({clear:vi.fn()})}))
vi.mock('./stores/inbox',()=>({useInboxStore:()=>({count:null,refresh:vi.fn()})}))
vi.mock('./stores/investmentPreferences',()=>({useInvestmentPreferencesStore:()=>({forget:vi.fn()})}))
vi.mock('vue-router',()=>({useRouter:()=>({push:vi.fn(),currentRoute:route})}))
beforeEach(()=>{route.value.path='/profile';route.value.fullPath='/profile';localStorage.clear()})
it('clears a stale startup account warning when authenticated identity recovers',async()=>{const auth=reactive({profile:null as unknown,isAdmin:false,refresh:vi.fn().mockRejectedValue(new Error('offline'))});vi.mocked(useAuthStore).mockReturnValue(auth as never);const w=mount(App,{global:{plugins:[ElementPlus],stubs:{RouterLink:true,RouterView:true}}});await flushPromises();expect(w.text()).toContain('账号服务暂时无法连接');auth.profile={userId:'one',nickname:'恢复账号'};await flushPromises();expect(w.text()).not.toContain('账号服务暂时无法连接');w.unmount()})

it('shows a manual page recovery hint without calling it an account failure',async()=>{const auth=reactive({profile:null,isAdmin:false,refresh:vi.fn().mockResolvedValue(undefined)});vi.mocked(useAuthStore).mockReturnValue(auth as never);const w=mount(App,{global:{plugins:[ElementPlus],stubs:{RouterLink:true,RouterView:true}}});await flushPromises();window.dispatchEvent(new Event('aistock:page-unavailable'));await flushPromises();expect(w.text()).toContain('页面资源加载失败');expect(w.text()).not.toContain('账号服务暂时无法连接');w.unmount()})

it('shows task management only for an administrator',async()=>{const auth=reactive({profile:{userId:'admin',nickname:'管理员'},isAdmin:true,refresh:vi.fn().mockResolvedValue(undefined)});vi.mocked(useAuthStore).mockReturnValue(auth as never);const w=mount(App,{global:{plugins:[ElementPlus],stubs:{RouterLink:{props:['to'],template:'<a :href="to"><slot/></a>'},RouterView:true}}});await flushPromises();expect(w.find('a[href="/admin/tasks"]').exists()).toBe(true);auth.isAdmin=false;await flushPromises();expect(w.find('a[href="/admin/tasks"]').exists()).toBe(false);w.unmount()})

it('keeps all user destinations visible and groups admin destinations separately', async () => {
 const auth = reactive({profile:{userId:'admin',nickname:'管理员'},isAdmin:true,refresh:vi.fn().mockResolvedValue(undefined)})
 vi.mocked(useAuthStore).mockReturnValue(auth as never)
 const w = mount(App,{global:{plugins:[ElementPlus],stubs:{RouterLink:{props:['to'],template:'<a :href="to"><slot/></a>'},RouterView:true}}})
 try {
  await flushPromises()
  const primary = w.get('#primary-navigation')
  expect(primary.findAll('a').map(link=>link.attributes('href'))).toEqual(['/', '/watchlist', '/portfolio', '/simulation', '/strategies', '/#scanner', '/comparisons', '/backtest', '/predictions', '/ai', '/messages', '/alerts'])
  expect(primary.text()).toContain('交易')
  expect(primary.text()).toContain('研究')
  expect(primary.text()).toContain('预测与AI')
  const secondLevel = w.get('details.more-menu')
  expect(secondLevel.findAll('a').map(link=>link.attributes('href'))).toEqual(['/learn', '/announcements', '/feedback', '/help'])
  expect(secondLevel.text()).toContain('更多')
  expect(w.find('a[href="/help"]').exists()).toBe(true)
  expect(w.get('a[href="/profile"]').text()).toContain('个人中心')
  expect(w.findAll('.mobile-tabbar a').map(link=>link.attributes('href'))).toEqual(['/', '/watchlist', '/portfolio', '/messages'])
  expect(w.get('.mobile-quality').attributes('href')).toBe('/admin/data-quality')
  const admin = w.get('details.admin-menu')
  expect(admin.get('summary').text()).toContain('管理后台')
  expect(admin.findAll('a').map(link=>link.attributes('href'))).toEqual(['/admin/users','/admin/feedback','/admin/announcements','/admin/audits','/admin/models','/admin/tasks','/admin/data','/admin/data-quality','/admin/statistics'])
  auth.isAdmin = false
  await flushPromises()
  expect(w.find('details.admin-menu').exists()).toBe(false)
  expect(w.find('.mobile-quality').exists()).toBe(false)
  expect(w.text()).not.toContain('使用指南与最近浏览')
 }finally{w.unmount()}
})

it('keeps the online training workbench entry hidden from navigation for all accounts',async()=>{
 const auth=reactive({profile:{userId:'member',nickname:'普通用户',experimentAllowed:false},isAdmin:false,refresh:vi.fn().mockResolvedValue(undefined)})
 vi.mocked(useAuthStore).mockReturnValue(auth as never)
 const w=mount(App,{global:{plugins:[ElementPlus],stubs:{RouterLink:{props:['to'],template:'<a :href="to"><slot/></a>'},RouterView:true,ReadingTools:true,PersonalReview:true}}})
 try{
  await flushPromises()
  expect(w.find('a[href="/training"]').exists()).toBe(false)
  auth.profile.experimentAllowed=true
  await flushPromises()
  expect(w.find('a[href="/training"]').exists()).toBe(false)
 }finally{w.unmount()}
})

it('shows the first-use guide on the home route only',async()=>{
 const auth=reactive({profile:{userId:'member',nickname:'用户',experimentAllowed:false},isAdmin:false,refresh:vi.fn().mockResolvedValue(undefined)})
 vi.mocked(useAuthStore).mockReturnValue(auth as never)
 const stubs={RouterLink:true,RouterView:true,ReadingTools:true,PersonalReview:true,NewUserGuide:{template:'<div data-testid="guide-stub"/>'}}
 const mountHome=()=>mount(App,{global:{plugins:[ElementPlus],stubs}})
 route.value.path='/'
 const home=mountHome()
 try{await flushPromises();expect(home.find('[data-testid="guide-stub"]').exists()).toBe(true)}finally{home.unmount()}
 route.value.path='/profile'
 const profile=mountHome()
 try{await flushPromises();expect(profile.find('[data-testid="guide-stub"]').exists()).toBe(false)}finally{profile.unmount()}
})

it('toggles the compact navigation for small screens',async()=>{
 const auth=reactive({profile:{userId:'member',nickname:'用户',experimentAllowed:false},isAdmin:false,refresh:vi.fn().mockResolvedValue(undefined)})
 vi.mocked(useAuthStore).mockReturnValue(auth as never)
 const w=mount(App,{global:{plugins:[ElementPlus],stubs:{RouterLink:{props:['to'],template:'<a :href="to"><slot/></a>'},RouterView:true,ReadingTools:true,PersonalReview:true}}})
 try{
  await flushPromises()
  expect(w.get('#primary-navigation').classes()).not.toContain('open')
  expect(w.get('button.nav-toggle').attributes('aria-expanded')).toBe('false')
  await w.get('button.nav-toggle').trigger('click')
  expect(w.get('#primary-navigation').classes()).toContain('open')
  expect(w.get('button.nav-toggle').attributes('aria-expanded')).toBe('true')
  await w.get('button.nav-toggle').trigger('click')
  expect(w.get('#primary-navigation').classes()).not.toContain('open')
 }finally{w.unmount()}
})

it('keeps the help entry available before login and keeps guest topbar visible on mobile',async()=>{
 const auth=reactive({profile:null,isAdmin:false,refresh:vi.fn().mockResolvedValue(undefined)})
 vi.mocked(useAuthStore).mockReturnValue(auth as never)
 const w=mount(App,{global:{plugins:[ElementPlus],stubs:{RouterLink:{props:['to'],template:'<a :href="to"><slot/></a>'},RouterView:true}}})
 try{
  await flushPromises()
  expect(w.get('a[href="/help"]').text()).toBe('使用说明')
  expect(w.get('.topbar-right').classes()).toContain('guest')
  expect(w.find('a[href="/login"]').exists()).toBe(true)
 }finally{w.unmount()}
})

it('includes mobile drawer extras for quick search, account, dark mode, palette and admin links',async()=>{
 const auth=reactive({profile:{userId:'admin',nickname:'管理员',experimentAllowed:false},isAdmin:true,refresh:vi.fn().mockResolvedValue(undefined)})
 vi.mocked(useAuthStore).mockReturnValue(auth as never)
 const w=mount(App,{global:{plugins:[ElementPlus],stubs:{RouterLink:{props:['to'],template:'<a :href="to"><slot/></a>'},RouterView:true,ReadingTools:true,PersonalReview:true}}})
 try{
  await flushPromises()
  const drawer=w.get('.mobile-drawer-extras')
  expect(drawer.text()).toContain('全局快搜')
  expect(drawer.text()).toContain('深色模式')
  expect(drawer.text()).toContain('涨跌配色')
  expect(drawer.text()).toContain('退出登录')
  expect(drawer.find('a[href="/admin/tasks"]').exists()).toBe(true)
  expect(drawer.find('a[href="/learn"]').exists()).toBe(true)
  expect(w.findAll('[data-test="quote-palette"]')).toHaveLength(1)
  expect(w.findAll('[data-test="restore-new-user-guide"]')).toHaveLength(1)
 }finally{w.unmount()}
})
