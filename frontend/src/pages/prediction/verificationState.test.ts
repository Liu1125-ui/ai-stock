import {it,expect} from 'vitest'
import {verificationState as label} from './verificationState'

it('uses only the applicable cutoff and keeps absent evidence unknown',()=>{
 const date='2026-12-17'
 expect(label('WAITING',date)).toBe('状态待确认')
 expect(label('WAITING',date,date)).toContain('已到期')
 expect(label('WAITING',date,'2026-12-16',true)).toBe('当时尚未到期')
 expect(label('WAITING',date,'2026-12-16')).toBe('尚未到期')
 expect(label('FAILED',date)).toBe('核验失败')
 expect(label('UNKNOWN',date)).toBe('状态待确认')
})
