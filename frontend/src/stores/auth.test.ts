import {beforeEach,expect,it,vi} from 'vitest'
import {createPinia,setActivePinia} from 'pinia'
import {useAuthStore} from './auth'
import * as api from '../api/auth'
vi.mock('../api/auth',()=>({me:vi.fn(),login:vi.fn(),logout:vi.fn(),invalidateAuthenticatedRequests:vi.fn()}))
beforeEach(()=>{setActivePinia(createPinia());vi.resetAllMocks()})
it('uses server identity and clears profile after logout',async()=>{
 vi.mocked(api.me).mockResolvedValue({userId:'one',email:'member@example.com',nickname:'测试',role:'USER',status:'ENABLED',emailVerified:true,experimentAllowed:false,revision:0})
 const store=useAuthStore();await store.refresh();expect(store.isAdmin).toBe(false);expect(store.profile?.email).toBe('member@example.com')
 await store.signOut();expect(store.profile).toBeNull()
})
it('does not mistake service failure for successful anonymous initialization',async()=>{
 vi.mocked(api.me).mockRejectedValue({status:503,message:'暂不可用'})
 const store=useAuthStore();await expect(store.refresh()).rejects.toMatchObject({status:503});expect(store.loaded).toBe(false)
})
