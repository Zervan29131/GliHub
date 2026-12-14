import { describe, expect, it } from 'vitest'
import { calculateDow, calculateLec, calculateSclSummary, calculateTnt } from '@/utils/ehsCalc'

describe('Deterministic EHS Calculators (Dow F&EI / LEC / TNT / SCL)', () => {
  it('computes Dow F&EI with F3 cap at 8.0 and grade thresholds unchanged', () => {
    const res = calculateDow({
      unitName: '甲醇精馏反应单元',
      mf: 16,
      f1: 2.0,
      f2: 1.9,
      cFactor: 0.72
    })
    expect(res.f3).toBe('3.80')
    expect(res.fei).toBe('60.80')
    expect(res.compensatedFei).toBe('43.78')
    expect(res.radius).toBe('15.56')
    expect(res.area).toBe('761.09')
    expect(res.level).toContain('较轻')
    expect(res.compLevel).toContain('最轻')

    const capped = calculateDow({
      unitName: 'HighF3',
      mf: 21,
      f1: 4.0,
      f2: 3.0,
      cFactor: 1.0
    })
    expect(capped.f3).toBe('8.00')
    expect(capped.fei).toBe('168.00')
    expect(capped.level).toContain('非常大')
  })

  it('computes LEC risk score and 5 severity tiers', () => {
    expect(calculateLec({ jobName: 't1', l: 6, e: 6, c: 7 })).toMatchObject({
      d: '252.00',
      tagType: 'danger'
    })
    expect(calculateLec({ jobName: 't2', l: 3, e: 6, c: 7 })).toMatchObject({
      d: '126.00',
      tagType: 'warning'
    })
    expect(calculateLec({ jobName: 't3', l: 1, e: 2, c: 7 })).toMatchObject({
      d: '14.00',
      tagType: 'success'
    })
  })

  it('computes TNT equivalence and R1~R4 spatial radii', () => {
    const res = calculateTnt({ hazardId: 2, wf: 5000, alpha: 0.04, qf: 19930, qtnt: 4520 })
    expect(res.wtnt).toBe('881.86')
    expect(res.r1).toBe('12.98')
    expect(res.r2).toBe('32.60')
    expect(res.r3).toBe('60.41')
    expect(res.r4).toBe('28.43')
  })

  it('computes SCL compliance summary excluding 不适用 items', () => {
    const summary = calculateSclSummary([
      { name: 'item1', standard: 'GB 1', result: '符合', remark: '' },
      { name: 'item2', standard: 'GB 2', result: '不符合', remark: '' },
      { name: 'item3', standard: 'GB 3', result: '不适用', remark: '' }
    ])
    expect(summary).toEqual({ total: 3, pass: 1, fail: 1, rate: 50 })
  })
})
