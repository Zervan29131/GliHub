import { z } from 'zod'

/**
 * Protects JSON integer tokens >= 16 digits (which can exceed IEEE-754 Number.MAX_SAFE_INTEGER = 9007199254740991)
 * outside string literals by turning them into strings prior to JSON.parse.
 */
export function protectLargeIntegersInJson(rawText: string): string {
  if (!rawText || typeof rawText !== 'string') return rawText
  return rawText.replace(
    /("(?:\\.|[^"\\])*")|(:[\s]*)(-?\d{16,})(?=\s*[,}\]])/g,
    (match, strLit: string | undefined, colonPrefix: string | undefined, intToken: string | undefined) => {
      if (strLit) return strLit
      if (!colonPrefix || !intToken) return match
      try {
        const big = BigInt(intToken)
        if (big > 9007199254740991n || big < -9007199254740991n) {
          return `${colonPrefix}"${intToken}"`
        }
      } catch {
        return match
      }
      return match
    }
  )
}

export const ApiEnvelopeSchema = z
  .object({
    code: z.number().default(200),
    msg: z.string().optional(),
    traceId: z.string().optional(),
    data: z.unknown().optional()
  })
  .passthrough()

export const DowAiParamsSchema = z.object({
  mf: z.coerce.number().finite().min(1).max(40),
  f1: z.coerce.number().finite().min(1).max(10),
  f2: z.coerce.number().finite().min(1).max(10),
  cFactor: z.coerce.number().finite().min(0.1).max(1.0)
})

export const LecAiParamsSchema = z.object({
  l: z.coerce.number().finite().min(0.1).max(10),
  e: z.coerce.number().finite().min(0.5).max(10),
  c: z.coerce.number().finite().min(1).max(100)
})

export const AiEvalAssistDataSchema = z
  .object({
    eval_method: z.string().optional(),
    requires_human_confirm: z.boolean().default(true),
    human_review_status: z.string().default('AI_SUGGESTION_UNCONFIRMED'),
    safety_boundary_notice: z.string().optional(),
    recommended_params: z.record(z.string(), z.unknown()).default({}),
    rationale_items: z.array(z.string()).default([])
  })
  .passthrough()

export const CopilotCitationSchema = z
  .object({
    chunk_id: z.union([z.number(), z.string()]).optional(),
    doc_title: z.string().optional(),
    clause_no: z.string().optional(),
    chunk_text: z.string().optional()
  })
  .passthrough()

export const CopilotSseFrameSchema = z
  .object({
    type: z.string(),
    delta: z.string().optional(),
    citations: z.array(CopilotCitationSchema).optional()
  })
  .passthrough()

export const WebSocketAlertPayloadSchema = z
  .object({
    violationType: z.string().optional(),
    deptName: z.string().optional(),
    severity: z.string().default('HIGH'),
    vlmDescription: z.string().optional(),
    tenantId: z.string().optional()
  })
  .passthrough()

export const WebSocketAlertEventSchema = z
  .object({
    event: z.string(),
    tenantId: z.string().optional(),
    timestamp: z.number().optional(),
    data: WebSocketAlertPayloadSchema.optional()
  })
  .passthrough()

export type ValidatedDowAiParams = z.infer<typeof DowAiParamsSchema>
export type ValidatedLecAiParams = z.infer<typeof LecAiParamsSchema>
export type ValidatedAiEvalAssistData = z.infer<typeof AiEvalAssistDataSchema>
