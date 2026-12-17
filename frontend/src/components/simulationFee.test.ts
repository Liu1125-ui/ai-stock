import {expect,it} from 'vitest'
import {calculateFee} from './simulationFee'

const rates={commissionWan:'2.5',minimumYuan:'5',stampWan:'5',transferWan:'0.1'}

it('calculates commission minimum, transfer fee and sell-only stamp duty',()=>{
 expect(calculateFee(1,100,1000,rates)).toEqual({feeFen:501,commissionFen:500,stampFen:0,transferFen:1})
 expect(calculateFee(-1,100,1000,rates)).toEqual({feeFen:551,commissionFen:500,stampFen:50,transferFen:1})
 expect(calculateFee(1,1000,4000,rates)).toEqual({feeFen:1040,commissionFen:1000,stampFen:0,transferFen:40})
 expect(calculateFee(-1,1000,4000,rates)).toEqual({feeFen:3040,commissionFen:1000,stampFen:2000,transferFen:40})
})

it('rounds each component to fen and rejects invalid inputs',()=>{
 const rounded=calculateFee(1,1,1005,{commissionWan:'1',minimumYuan:'0',stampWan:'0',transferWan:'0'})
 expect(rounded.commissionFen).toBe(0)
 const one=calculateFee(1,1,10000,{commissionWan:'1',minimumYuan:'0',stampWan:'0',transferWan:'0'})
 expect(one.commissionFen).toBe(1)
 expect(()=>calculateFee(1,0,1000,rates)).toThrow()
 expect(()=>calculateFee(1,100,0,rates)).toThrow()
 expect(()=>calculateFee(1,100,1000,{...rates,commissionWan:'-1'})).toThrow()
 expect(()=>calculateFee(1,100,1000,{...rates,minimumYuan:'-1'})).toThrow()
 expect(()=>calculateFee(1,100,1000,{...rates,stampWan:'1.23456'})).toThrow()
})
