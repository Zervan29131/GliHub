import type { RiskTagType } from '@/types/api'
import type {
  DowFormState,
  DowResultState,
  LecFormState,
  LecResultState,
  SclChecklistItem,
  SclStats,
  TntFormState,
  TntResultState
} from '@/types/ehs'

export function evalDowGrade(v: number): { level: string; tagType: RiskTagType } {
  if (v <= 60) return { level: '最轻（1~60）', tagType: 'success' }
  if (v <= 96) return { level: '较轻（61~96）', tagType: 'info' }
  if (v <= 127) return { level: '中等（97~127）', tagType: 'warning' }
  if (v <= 158) return { level: '很大（128~158）', tagType: 'danger' }
  return { level: '非常大（>158）', tagType: 'danger' }
}

export function calculateDow(form: DowFormState): DowResultState {
  const f3 = Math.min(Number(form.f1) * Number(form.f2), 8.0)
  const fei = Number(form.mf) * f3
  const compFei = fei * Number(form.cFactor)
  const r = 0.256 * fei
  const s = Math.PI * r * r
  const g1 = evalDowGrade(fei)
  const g2 = evalDowGrade(compFei)
  return {
    f3: f3.toFixed(2),
    fei: fei.toFixed(2),
    compensatedFei: compFei.toFixed(2),
    radius: r.toFixed(2),
    area: s.toFixed(2),
    level: g1.level,
    tagType: g1.tagType,
    compLevel: g2.level,
    compTagType: g2.tagType
  }
}

export function calculateLec(form: LecFormState): LecResultState {
  const d = Number(form.l) * Number(form.e) * Number(form.c)
  const dStr = d.toFixed(2)
  if (d > 320) {
    return {
      d: dStr,
      grade: '1级风险（极其危险）',
      levelText: '立即停止作业',
      tagType: 'danger',
      advice: '必须立即停产整顿，彻底消除重大隐患后方可恢复。'
    }
  }
  if (d >= 160) {
    return {
      d: dStr,
      grade: '2级风险（高度危险）',
      levelText: '需立即整改',
      tagType: 'danger',
      advice: '立即采取工程联锁与专项防护措施降低风险。'
    }
  }
  if (d >= 70) {
    return {
      d: dStr,
      grade: '3级风险（显著危险）',
      levelText: '限期整改',
      tagType: 'warning',
      advice: '严格落实特殊作业许可票证与专人现场监护。'
    }
  }
  if (d >= 20) {
    return {
      d: dStr,
      grade: '4级风险（一般危险）',
      levelText: '需要注意',
      tagType: 'info',
      advice: '加强日常岗位规程抽查与个体防护穿戴检查。'
    }
  }
  return {
    d: dStr,
    grade: '5级风险（稍有危险）',
    levelText: '风险可接受',
    tagType: 'success',
    advice: '维持常态化安全巡检。'
  }
}

export function calculateTnt(form: TntFormState): TntResultState {
  const wtnt = (Number(form.alpha) * Number(form.wf) * Number(form.qf)) / Number(form.qtnt)
  const boundedW = Math.max(wtnt, 0.001)
  const cbrt = Math.cbrt(boundedW)
  const r1 = 13.6 * Math.pow(boundedW / 1000, 0.37)
  const r2 = 3.4 * cbrt
  const r3 = 6.3 * cbrt
  const r4 = (4.6 * cbrt) / Math.pow(1 + Math.pow(3175 / boundedW, 2), 1 / 6)
  return {
    wtnt: wtnt.toFixed(2),
    r1: r1.toFixed(2),
    r2: r2.toFixed(2),
    r3: r3.toFixed(2),
    r4: r4.toFixed(2)
  }
}

export function calculateSclSummary(items: SclChecklistItem[]): SclStats {
  const applicable = items.filter((i) => i.result !== '不适用')
  const pass = applicable.filter((i) => i.result === '符合').length
  const fail = applicable.filter((i) => i.result === '不符合').length
  const rate = applicable.length ? Math.round((pass / applicable.length) * 100) : 100
  return { total: items.length, pass, fail, rate }
}
