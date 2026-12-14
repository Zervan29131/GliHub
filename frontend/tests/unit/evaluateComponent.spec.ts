import { mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { describe, expect, it, vi } from 'vitest'
import EvaluateView from '@/views/system/evaluate/index.vue'

vi.mock('@/api/system/dept', () => ({
  listDept: vi.fn().mockResolvedValue({ data: [{ deptId: 103, parentId: 100, deptName: '采油作业区' }] })
}))

vi.mock('@/api/ehs', () => ({
  getDynamicRiskStatus: vi.fn().mockResolvedValue({ data: { reEvalTriggered: false, warningMessage: '' } }),
  listHazardProfiles: vi.fn().mockResolvedValue({
    data: [{ hazardId: 2, hazardName: '甲醇储罐', chemicalName: '甲醇', combustionHeatKj: 19930 }]
  }),
  queryTntSpatialImpact: vi.fn().mockResolvedValue({
    data: { affectedStaffInR3: 2, affectedEquips: [], spatialNodes: [], centerHazard: null }
  }),
  saveEvalCalc: vi.fn().mockResolvedValue({ code: 200 }),
  requestAiEvalAssist: vi.fn().mockResolvedValue({
    data: {
      eval_method: 'DOW',
      requires_human_confirm: true,
      recommended_params: { mf: 99, f1: 2.0, f2: 1.9, cFactor: 0.72 },
      rationale_items: ['Invalid MF test']
    }
  }),
  generateAiEvalReport: vi.fn().mockResolvedValue({ data: { report_markdown: '# Mock' } }),
  recommendKbLaws: vi.fn().mockResolvedValue({ data: [] })
}))

describe('Evaluate Component Integration', () => {
  it('renders safety boundary banner and deterministic Dow F&EI results', async () => {
    const wrapper = mount(EvaluateView, {
      global: {
        plugins: [ElementPlus]
      }
    })
    await Promise.resolve()
    expect(wrapper.text()).toContain('安全管理决策支持边界声明')
    expect(wrapper.text()).toContain('60.80')
    expect(wrapper.text()).toContain('43.78')
  })
})
