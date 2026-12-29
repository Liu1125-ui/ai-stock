import {expect,it} from 'vitest'
import {formatDecimal,formatQuotePrice,formatChangePercent,formatCompactAmount,quoteDirection,quoteDirectionArrow,groupInteger} from './format'

it('formats raw decimal text with HALF_UP without changing value',()=>{expect(formatDecimal('26.650000000000',4)).toBe('26.6500');expect(formatDecimal('-0.078691820510',4)).toBe('-0.0787');expect(formatDecimal('38.243840648425',2)).toBe('38.24');expect(formatDecimal(null,4)).toBe('—')})

it('formats quote prices by instrument unit without losing precision',()=>{
 expect(formatQuotePrice('3634.353','INDEX')).toBe('3634.35')
 expect(formatQuotePrice('26.655','STOCK')).toBe('26.66')
 expect(formatQuotePrice('1.2345','ETF')).toBe('1.235')
 expect(formatQuotePrice('123.4567','HK')).toBe('123.457')
 expect(formatQuotePrice('12.30','HK')).toBe('12.30')
 expect(formatQuotePrice(null,'STOCK')).toBe('—')
})

it('formats change percent with explicit sign and zero-safe rounding',()=>{
 expect(formatChangePercent('1.256')).toBe('+1.26%')
 expect(formatChangePercent('-1.235')).toBe('-1.24%')
 expect(formatChangePercent('-0.001')).toBe('0.00%')
 expect(formatChangePercent('0')).toBe('0.00%')
 expect(formatChangePercent(null)).toBe('—')
})

it('formats compact amounts across 万/亿/万亿 and yuan boundaries',()=>{
 expect(formatCompactAmount('1280000000000')).toBe('1.28 万亿')
 expect(formatCompactAmount('85632000000')).toBe('856.32 亿')
 expect(formatCompactAmount('100000000')).toBe('1.00 亿')
 expect(formatCompactAmount('43215000')).toBe('4,321.50 万')
 expect(formatCompactAmount('12345.67')).toBe('1.23 万')
 expect(formatCompactAmount('1234.56')).toBe('1,234.56 元')
 expect(formatCompactAmount('-100000000')).toBe('-1.00 亿')
 expect(formatCompactAmount(null)).toBe('—')
 expect(formatCompactAmount('abc')).toBe('—')
})

it('derives direction from rounded change and renders arrows for cvd accessibility',()=>{
 expect(quoteDirection('0.004')).toBe('flat')
 expect(quoteDirection('-0.006')).toBe('down')
 expect(quoteDirection('0.02')).toBe('up')
 expect(quoteDirection(null)).toBe('unknown')
 expect(quoteDirectionArrow('1')).toBe('▲')
 expect(quoteDirectionArrow('-1')).toBe('▼')
 expect(quoteDirectionArrow('0')).toBe('')
 expect(groupInteger('1234567')).toBe('1,234,567')
})