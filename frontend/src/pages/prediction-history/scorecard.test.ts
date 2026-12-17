import {it,expect} from 'vitest'
import {collect, summarize, summarizeByStep, cutoff} from './scorecard'
import type {PredictionRecord} from '../../api/predictions'
import type {VerificationPoint} from '../../api/verifications'

const rec = {predictionId:'a',instrumentId:'SH600030',modelId:'m',modelSnapshot:{artifactId:'v',revision:2},
  state:'SUCCEEDED',hidden:false,horizon:5,snapshot:{input:{originRawClose:'100'}}} as PredictionRecord
const p:VerificationPoint={targetDate:'2026-12-01',step:1,state:'VERIFIED',actualPrice:'110',referencePrice:'108',directionHit:true}
it('uses the identical verified points and separates ties and missing directions',()=>{
 const rows=collect(rec,[p,p,{...p,step:2,referencePrice:'120',directionHit:null},{...p,step:3,state:'WAITING'}])
 const result=summarize(rows)
 expect(result).toMatchObject({count:2,wins:1,hits:1,directions:1})
 expect(result.model).toBeCloseTo(.06)
 expect(result.base).toBeCloseTo(.10)
})
it('rejects missing evidence, hidden records and invalid prices',()=>{
 expect(collect(rec,[{...p,actualPrice:null},{...p,referencePrice:'NaN'}])).toEqual([])
 expect(collect({...rec,hidden:true},[p])).toEqual([])
 expect(collect({...rec,snapshot:null},[p])).toEqual([])
 expect(summarize([]).model).toBeNull()
})
it('uses Shanghai calendar days including today',()=>{
 expect(cutoff(30,new Date('2026-12-31T16:01:00Z'))).toBe('2026-12-03')
})
it('does not count a decimal tie as a win',()=>{
 expect(summarize(collect(rec,[{...p,actualPrice:'100.1',referencePrice:'100.2'}])).wins).toBe(0)
})

it('breaks results down by T+1..T+5 with valid sample counts and only pairs complete errors',()=>{
 const first=collect(rec,[
  {...p,step:1,referencePrice:'108',actualPrice:'110',directionHit:true},
  {...p,step:1,targetDate:'2026-12-02',referencePrice:'120',actualPrice:'110'},
  {...p,step:3,referencePrice:'105',actualPrice:'110',directionHit:false},
  {...p,step:4,state:'MISSING'},{...p,step:5,state:'WAITING'},
 ])
 const second=collect(rec,[{...p,step:1,targetDate:'2026-12-02',referencePrice:'110',actualPrice:'110',directionHit:null}])
 const steps=summarizeByStep([...first,...second,{...first[0]!,step:2,model:Number.NaN,base:0.02} as any])
 expect(steps).toHaveLength(5)
 expect(steps[0]).toMatchObject({step:1,count:2,directions:1,hits:1,wins:2})
 expect(steps[0]!.model).toBeCloseTo(0.01)
 expect(steps[0]!.base).toBeCloseTo(0.10)
 expect(steps[2]).toMatchObject({step:3,count:1,wins:1})
 // 只有一个误差缺失的点不计入同批有效样本
 expect(steps[1]).toMatchObject({step:2,count:0})
 expect(steps[1]!.model).toBeNull()
 expect(steps[3]).toMatchObject({step:4,count:0})
 expect(steps[4]).toMatchObject({step:5,count:0})
})
