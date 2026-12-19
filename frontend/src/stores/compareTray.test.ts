import {beforeEach,describe,expect,it} from 'vitest'
import {clearCompareTray,syncCompareTrayOwner,useCompareTray} from './compareTray'

beforeEach(()=>{
  sessionStorage.clear()
  clearCompareTray('u1')
  clearCompareTray('u2')
  syncCompareTrayOwner('')
})

describe('compareTray store',()=>{
  it('enforces 3-stock cap, deduplication, and owner isolation',()=>{
    syncCompareTrayOwner('u1')
    const tray=useCompareTray()
    expect(tray.add('SH600030','中信证券')).toBe(true)
    expect(tray.add('SH600519','贵州茅台')).toBe(true)
    expect(tray.add('SH600030','中信证券')).toBe(true)
    expect(tray.count.value).toBe(2)
    expect(tray.canCompare.value).toBe(true)
    expect(tray.add('SZ000001','平安银行')).toBe(true)
    expect(tray.add('SZ000002','万科A')).toBe(false)
    expect(tray.notice.value).toContain('最多暂存 3 只')

    syncCompareTrayOwner('u2')
    expect(tray.count.value).toBe(0)
    syncCompareTrayOwner('u1')
    expect(tray.count.value).toBe(3)
    expect(tray.compareQuery.value).toBe('SH600030,SH600519,SZ000001')

    clearCompareTray('u1')
    expect(tray.count.value).toBe(0)
  })
})
