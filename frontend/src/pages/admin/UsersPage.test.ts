import {expect,it} from 'vitest'
import {canManageUser} from './policy'
it('only offers controls for ordinary accounts to an administrator',()=>{
 expect(canManageUser('USER','USER')).toBe(false)
 expect(canManageUser('ADMIN','ADMIN')).toBe(false)
 expect(canManageUser('ADMIN','USER')).toBe(true)
})
