import { describe, expect, it } from 'vitest'
import {
  AiEvalAssistDataSchema,
  ApiEnvelopeSchema,
  CopilotSseFrameSchema,
  DowAiParamsSchema,
  LecAiParamsSchema,
  protectLargeIntegersInJson,
  WebSocketAlertEventSchema
} from '@/schemas/ehsSchemas'

describe('Cross-Language Contract & Zod Runtime Validation', () => {
  it('protects >53-bit integer IDs while keeping safe integers numeric', () => {
    const raw =
      '{"smallId":103,"maxSafe":9007199254740991,"overflowId":9007199254740993,"textVal":"9007199254740995"}'
    const protectedJson = protectLargeIntegersInJson(raw)
    const parsed = JSON.parse(protectedJson) as {
      smallId: number
      maxSafe: number
      overflowId: string
      textVal: string
    }
    expect(parsed.smallId).toBe(103)
    expect(parsed.maxSafe).toBe(9007199254740991)
    expect(parsed.overflowId).toBe('9007199254740993')
    expect(parsed.textVal).toBe('9007199254740995')
  })

  it('rejects physically out-of-range AI recommendations via Zod', () => {
    expect(DowAiParamsSchema.safeParse({ mf: 16, f1: 2.0, f2: 1.9, cFactor: 0.72 }).success).toBe(true)
    expect(DowAiParamsSchema.safeParse({ mf: 999, f1: 2.0, f2: 1.9, cFactor: 0.72 }).success).toBe(false)
    expect(LecAiParamsSchema.safeParse({ l: 3, e: 6, c: 15 }).success).toBe(true)
    expect(LecAiParamsSchema.safeParse({ l: -1, e: 6, c: 15 }).success).toBe(false)
  })

  it('validates unified API error envelope, SSE citations, and WebSocket alert frames', () => {
    const err = ApiEnvelopeSchema.parse({ code: 403, msg: 'Cross-tenant denied', traceId: 'abc123' })
    expect(err.code).toBe(403)
    expect(err.traceId).toBe('abc123')

    const assist = AiEvalAssistDataSchema.parse({
      eval_method: 'LEC',
      recommended_params: { l: 3, e: 6, c: 7 },
      rationale_items: ['Mock rationale']
    })
    expect(assist.requires_human_confirm).toBe(true)

    expect(
      CopilotSseFrameSchema.safeParse({
        type: 'citations',
        citations: [{ doc_title: '安全生产法', clause_no: '第四十五条', chunk_text: '佩戴安全帽' }]
      }).success
    ).toBe(true)

    expect(
      WebSocketAlertEventSchema.safeParse({
        event: 'VISION_ALERT',
        tenantId: 'default-enterprise',
        data: { violationType: '未戴安全帽', severity: 'HIGH' }
      }).success
    ).toBe(true)
  })
})
