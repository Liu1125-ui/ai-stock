import {expect,it} from 'vitest'
import {supportsFiveDayPrediction,type PublishedModel} from './predictions'
it('keeps native coverage separate from experimental coverage',()=>{
 const m={instruments:['SH600036'],horizon:5,experimentalInstruments:['SH600004']} as unknown as PublishedModel
 expect(supportsFiveDayPrediction(m,'SH600004')).toBe(true)
 expect(supportsFiveDayPrediction(m,'SH600036')).toBe(true)
 expect(supportsFiveDayPrediction(m,'SH000001')).toBe(false)
 expect(supportsFiveDayPrediction({...m,horizon:10},'SH600004')).toBe(false)
})