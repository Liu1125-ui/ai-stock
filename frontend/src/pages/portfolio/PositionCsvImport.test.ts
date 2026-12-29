import {afterEach,beforeEach,expect,it,vi} from 'vitest'
import {flushPromises,mount,type VueWrapper} from '@vue/test-utils'
import PositionCsvImport from './PositionCsvImport.vue'
import {ApiError} from '../../api/auth'
import * as api from '../../api/positions'
import {POSITION_CSV_MAX_BYTES,POSITION_CSV_TEMPLATE} from './positionCsv'

vi.mock('../../api/positions',()=>({preflightPositionImport:vi.fn(),applyPositionImport:vi.fn(),positionImportOperation:vi.fn()}))
const mounted:VueWrapper[]=[]
const mountImport=()=>{const wrapper=mount(PositionCsvImport,{props:{owner:'owner',disabled:false}});mounted.push(wrapper);return wrapper}
const receipt:api.PositionImportReceipt={requestId:'req',state:'IMPORTED',message:'持仓导入已保存',expectedBookRevision:'3',previousBookRevision:'3',bookRevision:'4',createdCount:1,updatedCount:1,unchangedCount:0,retainedCount:1,createdAt:'2026-12-16T00:00:00Z'}
function preview(overrides:Partial<api.PositionImportPreview>={}):api.PositionImportPreview{
    return {bookRevision:'3',valid:true,errors:[],rows:[
        {line:2,instrumentId:'SH600030',displayName:'中信证券',quantity:'100',averageCost:'25.860000',action:'UPDATE',currentQuantity:'1',currentAverageCost:'20.000000',errors:[]},
        {line:3,instrumentId:'SH600276',displayName:'恒瑞医药',quantity:'5',averageCost:'40.000000',action:'CREATE',currentQuantity:null,currentAverageCost:null,errors:[]},
    ],retained:[{instrumentId:'SZ000002',quantity:'5',averageCost:'10.000000'}],createCount:1,updateCount:1,unchangedCount:0,retainedCount:1,...overrides}
}
async function choose(w:VueWrapper,content='instrumentId,quantity,averageCost\nSH600030,100,25.86\n'){
    const input=w.get('[data-test="import-file"]'),element=input.element as HTMLInputElement
    Object.defineProperty(element,'files',{value:[new File([content],'positions.csv',{type:'text/csv'})],configurable:true})
    await input.trigger('change')
    await vi.waitFor(()=>expect(w.get('[data-test="import-file-info"]').text()).toContain('positions.csv'))
    await flushPromises()
}
beforeEach(()=>{vi.resetAllMocks();vi.mocked(api.preflightPositionImport).mockResolvedValue(preview());vi.mocked(api.applyPositionImport).mockResolvedValue(receipt)})
afterEach(()=>{for(const wrapper of mounted.splice(0))wrapper.unmount()})

it('keeps the template BOM and does not call the server until explicit preflight',async()=>{
    expect(POSITION_CSV_TEMPLATE).toBe('\uFEFFinstrumentId,quantity,averageCost\r\n')
    const w=mountImport()
    await choose(w)
    expect(api.preflightPositionImport).not.toHaveBeenCalled()
    expect(api.applyPositionImport).not.toHaveBeenCalled()
    expect(w.get('[data-test="import-preflight"]').attributes('disabled')).toBeUndefined()
    expect(w.text()).toContain('仅新增或更新 CSV 中列出的持仓')
})

it('shows current and imported values, requires acknowledgement and emits an imported receipt',async()=>{
    const w=mountImport()
    await choose(w)
    await w.get('[data-test="import-preflight"]').trigger('click')
    await flushPromises()
    expect(api.preflightPositionImport).toHaveBeenCalledWith('instrumentId,quantity,averageCost\nSH600030,100,25.86\n')
    expect(w.text()).toContain('当前持仓版本 3')
    expect(w.text()).toContain('新增 1 · 更新 1 · 不变 0 · 保留 1')
    expect(w.text()).toContain('1 股 / 20.000000 元')
    expect(w.text()).toContain('100 股 / 25.860000 元')
    expect(w.get('[data-test="import-retained"]').text()).toContain('SZ000002')
    expect(w.get('[data-test="import-apply"]').attributes('disabled')).toBeDefined()
    expect(w.emitted('lock')!.at(-1)![0]).toBe(true)
    await w.get('[data-test="import-ack"]').setValue(true)
    expect(w.get('[data-test="import-apply"]').attributes('disabled')).toBeUndefined()
    await w.get('[data-test="import-apply"]').trigger('click')
    await flushPromises()
    const input=vi.mocked(api.applyPositionImport).mock.calls[0][0]
    expect(input).toMatchObject({expectedBookRevision:'3',csv:'instrumentId,quantity,averageCost\nSH600030,100,25.86\n'})
    expect(input.requestId).toBeTruthy()
    expect(w.emitted('imported')![0][0]).toEqual(receipt)
    expect(w.emitted('lock')!.at(-1)![0]).toBe(false)
    expect(w.get('[data-test="import-notice"]').text()).toContain('持仓导入已保存')
    expect(w.find('[data-test="import-preview-box"]').exists()).toBe(false)
})

it('shows global and row errors and never enables confirmation',async()=>{
    vi.mocked(api.preflightPositionImport).mockResolvedValue(preview({valid:false,errors:['表头或行数据有误'],rows:[
        {line:2,instrumentId:'SH600030',displayName:null,quantity:'0',averageCost:'20',action:'INVALID',currentQuantity:'1',currentAverageCost:'20.000000',errors:['持仓股数须为正整数且不超过上限']},
        {line:3,instrumentId:'BAD',displayName:null,quantity:'5',averageCost:'10',action:'INVALID',currentQuantity:null,currentAverageCost:null,errors:['股票代码须为 SH/SZ 加 6 位数字']},
    ],retained:[],createCount:0,updateCount:0,unchangedCount:0,retainedCount:0}))
    const w=mountImport()
    await choose(w)
    await w.get('[data-test="import-preflight"]').trigger('click')
    await flushPromises()
    expect(w.text()).toContain('表头或行数据有误')
    expect(w.text()).toContain('持仓股数须为正整数且不超过上限')
    expect(w.text()).toContain('股票代码须为 SH/SZ 加 6 位数字')
    expect(w.find('[data-test="import-ack"]').exists()).toBe(false)
    expect(w.get('[data-test="import-apply"]').attributes('disabled')).toBeDefined()
    expect(api.applyPositionImport).not.toHaveBeenCalled()
    await w.get('[data-test="import-cancel"]').trigger('click')
    expect(w.find('[data-test="import-preview-box"]').exists()).toBe(false)
    expect(w.emitted('lock')!.at(-1)![0]).toBe(false)
})

it('recovers an uncertain apply, checks the original receipt and retries only with the original payload',async()=>{
    vi.mocked(api.applyPositionImport).mockRejectedValueOnce(new ApiError('NETWORK_UNAVAILABLE','连接失败',0))
    vi.mocked(api.positionImportOperation).mockRejectedValueOnce(new ApiError('RESOURCE_NOT_FOUND','尚无回执',404))
    const w=mountImport()
    await choose(w)
    await w.get('[data-test="import-preflight"]').trigger('click')
    await flushPromises()
    await w.get('[data-test="import-ack"]').setValue(true)
    await w.get('[data-test="import-apply"]').trigger('click')
    await flushPromises()
    const original=vi.mocked(api.applyPositionImport).mock.calls[0][0]
    expect(w.find('[data-test="import-recovery"]').exists()).toBe(true)
    expect(w.text()).toContain('操作结果尚未确认')
    expect(w.emitted('lock')!.at(-1)![0]).toBe(true)
    await w.get('[data-test="import-recover"]').trigger('click')
    await flushPromises()
    expect(api.positionImportOperation).toHaveBeenCalledWith(original.requestId)
    expect(w.find('[data-test="import-retry"]').exists()).toBe(true)
    await w.get('[data-test="import-retry"]').trigger('click')
    await flushPromises()
    expect(api.applyPositionImport).toHaveBeenCalledTimes(2)
    expect(api.applyPositionImport).toHaveBeenNthCalledWith(2,original)
    expect(w.emitted('imported')!.length).toBe(1)
    expect(w.emitted('lock')!.at(-1)![0]).toBe(false)
})

it('restores a found receipt without submitting again',async()=>{
    vi.mocked(api.applyPositionImport).mockRejectedValueOnce(new ApiError('NETWORK_UNAVAILABLE','连接失败',0))
    vi.mocked(api.positionImportOperation).mockResolvedValue(receipt)
    const w=mountImport()
    await choose(w)
    await w.get('[data-test="import-preflight"]').trigger('click')
    await flushPromises()
    await w.get('[data-test="import-ack"]').setValue(true)
    await w.get('[data-test="import-apply"]').trigger('click')
    await flushPromises()
    await w.get('[data-test="import-recover"]').trigger('click')
    await flushPromises()
    expect(api.applyPositionImport).toHaveBeenCalledTimes(1)
    expect(w.emitted('imported')!.length).toBe(1)
    expect(w.find('[data-test="import-retry"]').exists()).toBe(false)
})

it('clears a stale preview on 409 and emits stale without writing a second time',async()=>{
    vi.mocked(api.applyPositionImport).mockRejectedValueOnce(new ApiError('POSITION_IMPORT_CONFLICT','持仓已变化',409))
    const w=mountImport()
    await choose(w)
    await w.get('[data-test="import-preflight"]').trigger('click')
    await flushPromises()
    await w.get('[data-test="import-ack"]').setValue(true)
    await w.get('[data-test="import-apply"]').trigger('click')
    await flushPromises()
    expect(w.emitted('stale')!.length).toBe(1)
    expect(w.find('[data-test="import-preview-box"]').exists()).toBe(false)
    expect(w.text()).toContain('持仓已变化')
    expect(w.emitted('lock')!.at(-1)![0]).toBe(false)
    expect(api.applyPositionImport).toHaveBeenCalledTimes(1)
})

it('ignores a preflight response that arrives after the account changes',async()=>{
    let resolve!:(value:api.PositionImportPreview)=>void
    vi.mocked(api.preflightPositionImport).mockReturnValue(new Promise(done=>{resolve=done}))
    const w=mountImport()
    await choose(w)
    await w.get('[data-test="import-preflight"]').trigger('click')
    await flushPromises()
    await w.setProps({owner:'another'})
    resolve(preview())
    await flushPromises()
    expect(w.find('[data-test="import-preview-box"]').exists()).toBe(false)
    expect(w.find('[data-test="import-file-info"]').exists()).toBe(false)
    expect(w.emitted('lock')!.at(-1)![0]).toBe(false)
})

it('rejects an oversized local file without calling the server',async()=>{
    const w=mountImport()
    const input=w.get('[data-test="import-file"]'),element=input.element as HTMLInputElement
    Object.defineProperty(element,'files',{value:[new File(['x'.repeat(POSITION_CSV_MAX_BYTES+1)],'too-large.csv',{type:'text/csv'})],configurable:true})
    await input.trigger('change')
    await flushPromises()
    expect(w.text()).toContain('CSV 文件不能超过 64 KiB')
    expect(api.preflightPositionImport).not.toHaveBeenCalled()
    expect(w.get('[data-test="import-preflight"]').attributes('disabled')).toBeDefined()
})
