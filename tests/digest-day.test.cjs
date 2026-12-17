const {digestDay} = require('../scripts/digest-day.cjs')
const assert = require('node:assert/strict')
for (const [time, day] of [
 ['17T19:59',null],['17T20:00','17'],['18T07:59','17'],['18T08:00',null],
 ['19T07:59','18'],['19T20:00',null],['21T07:59',null],['21T20:00','21']
]) assert.equal(digestDay(new Date('2026-12-'+time+':00+08:00')),day && '2026-12-'+day)
