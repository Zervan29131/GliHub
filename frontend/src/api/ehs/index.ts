import type { ApiResponse, IdLike, PageResult } from '@/types/api'
import type {
  AiEvalAssistResponse,
  AiPluginOverview,
  CameraPointItem,
  DynamicRiskStatus,
  EdgeNodeItem,
  EdgeOtaModelItem,
  EvalReportResponse,
  HazardOrderItem,
  HazardProfileItem,
  KbChunkItem,
  KbCitationItem,
  KbDocumentItem,
  OpenVocabDetectResponse,
  SampleImageItem,
  SpatialImpactResult,
  VisionAlertItem,
  VisionDetectResponse,
  VisionModelItem
} from '@/types/ehs'
import request from '@/utils/request'

// ==================== 1. 全域态势指挥舱 ====================
export function getCommandOverview(): Promise<ApiResponse<Record<string, unknown>>> {
  return request({ url: '/ehs/dashboard/overview', method: 'get' })
}

// ==================== 2. 智能视觉监控与 VLM 复核 ====================
export function listVisionModels(params?: Record<string, unknown>): Promise<ApiResponse<VisionModelItem[]>> {
  return request({ url: '/ehs/vision/models', method: 'get', params })
}

export function addVisionModel(data: Record<string, unknown>): Promise<ApiResponse<VisionModelItem>> {
  return request({ url: '/ehs/vision/models', method: 'post', data })
}

export function updateVisionModel(data: Record<string, unknown>): Promise<ApiResponse> {
  return request({ url: '/ehs/vision/models', method: 'put', data })
}

export function delVisionModel(modelId: IdLike): Promise<ApiResponse> {
  return request({ url: `/ehs/vision/models/${modelId}`, method: 'delete' })
}

export function listCameraPoints(params?: Record<string, unknown>): Promise<ApiResponse<CameraPointItem[]>> {
  return request({ url: '/ehs/vision/points', method: 'get', params })
}

export function listBuiltInSamples(): Promise<ApiResponse<SampleImageItem[]>> {
  return request({ url: '/ehs/vision/samples', method: 'get' })
}

export function detectBySample(data: Record<string, unknown>): Promise<ApiResponse<VisionDetectResponse>> {
  return request({ url: '/ehs/vision/detect/sample', method: 'post', data, timeout: 45000 })
}

export function detectByUpload(formData: FormData): Promise<ApiResponse<VisionDetectResponse>> {
  return request({
    url: '/ehs/vision/detect/upload',
    method: 'post',
    data: formData,
    headers: { 'Content-Type': 'multipart/form-data' },
    timeout: 45000
  })
}

export function listVisionAlerts(params?: Record<string, unknown>): Promise<PageResult<VisionAlertItem>> {
  return request({ url: '/ehs/vision/alerts', method: 'get', params })
}

export function convertAlertToOrder(alertId: IdLike): Promise<ApiResponse<HazardOrderItem>> {
  return request({ url: `/ehs/vision/alerts/${alertId}/convert-order`, method: 'put' })
}

export function dismissVisionAlert(alertId: IdLike): Promise<ApiResponse> {
  return request({ url: `/ehs/vision/alerts/${alertId}/dismiss`, method: 'put' })
}

export function reviewVisionAlert(
  alertId: IdLike,
  data: { humanReviewConclusion: string; reviewNote?: string }
): Promise<ApiResponse> {
  return request({ url: `/ehs/vision/alerts/${alertId}/review`, method: 'put', data })
}

// ==================== 3. 隐患排查治理闭环工单 ====================
export function listHazardOrders(params?: Record<string, unknown>): Promise<PageResult<HazardOrderItem>> {
  return request({ url: '/ehs/order/list', method: 'get', params })
}

export function createHazardOrder(data: Record<string, unknown>): Promise<ApiResponse> {
  return request({ url: '/ehs/order', method: 'post', data })
}

export function updateHazardOrder(data: Record<string, unknown>): Promise<ApiResponse> {
  return request({ url: '/ehs/order', method: 'put', data })
}

export function deleteHazardOrders(orderIds: IdLike | IdLike[]): Promise<ApiResponse> {
  return request({ url: `/ehs/order/${orderIds}`, method: 'delete' })
}

export function submitRectifyUpload(orderId: IdLike, formData: FormData): Promise<ApiResponse> {
  return request({
    url: `/ehs/order/${orderId}/rectify-upload`,
    method: 'post',
    data: formData,
    headers: { 'Content-Type': 'multipart/form-data' },
    timeout: 45000
  })
}

export function submitRectifySample(orderId: IdLike, data: Record<string, unknown>): Promise<ApiResponse> {
  return request({ url: `/ehs/order/${orderId}/rectify-sample`, method: 'post', data, timeout: 45000 })
}

// ==================== 4. AI 动态安全评价引擎 ====================
export function getDynamicRiskStatus(params: Record<string, unknown>): Promise<ApiResponse<DynamicRiskStatus>> {
  return request({ url: '/ehs/evaluate/dynamic-status', method: 'get', params })
}

export function listEvalRecords(params?: Record<string, unknown>): Promise<PageResult<Record<string, unknown>>> {
  return request({ url: '/ehs/evaluate/records', method: 'get', params })
}

export function saveEvalCalc(data: Record<string, unknown>): Promise<ApiResponse> {
  return request({ url: '/ehs/evaluate/calc-and-save', method: 'post', data })
}

export function requestAiEvalAssist(data: Record<string, unknown>): Promise<ApiResponse<AiEvalAssistResponse>> {
  return request({ url: '/ehs/evaluate/ai-assist', method: 'post', data, timeout: 40000 })
}

export function generateAiEvalReport(data: Record<string, unknown>): Promise<ApiResponse<EvalReportResponse>> {
  return request({ url: '/ehs/evaluate/ai-report', method: 'post', data, timeout: 50000 })
}

export function queryTntSpatialImpact(data: {
  hazardId?: number
  r1: number
  r2: number
  r3: number
  r4: number
}): Promise<ApiResponse<SpatialImpactResult>> {
  return request({ url: '/ehs/evaluate/tnt-impact', method: 'post', data })
}

// ==================== 5. 全息危险源图谱与事故推演 ====================
export function listHazardProfiles(params?: Record<string, unknown>): Promise<ApiResponse<HazardProfileItem[]>> {
  return request({ url: '/ehs/hazard/profiles', method: 'get', params })
}

export function getHazardGraph(hazardId: IdLike): Promise<ApiResponse<Record<string, unknown>>> {
  return request({ url: `/ehs/hazard/${hazardId}/graph`, method: 'get' })
}

export function addHazardProfile(data: Record<string, unknown>): Promise<ApiResponse> {
  return request({ url: '/ehs/hazard', method: 'post', data })
}

export function updateHazardProfile(data: Record<string, unknown>): Promise<ApiResponse> {
  return request({ url: '/ehs/hazard', method: 'put', data })
}

export function deleteHazardProfile(hazardId: IdLike): Promise<ApiResponse> {
  return request({ url: `/ehs/hazard/${hazardId}`, method: 'delete' })
}

export function simulateEmergency(data: Record<string, unknown>): Promise<ApiResponse<Record<string, unknown>>> {
  return request({ url: '/ehs/emergency/simulate', method: 'post', data, timeout: 45000 })
}

export function listEmergencyDrills(params?: Record<string, unknown>): Promise<PageResult<Record<string, unknown>>> {
  return request({ url: '/ehs/emergency/drills', method: 'get', params })
}

// ==================== 6. EHS 法规向量知识库 ====================
export function listKbDocs(params?: Record<string, unknown>): Promise<ApiResponse<KbDocumentItem[]>> {
  return request({ url: '/ehs/kb/docs', method: 'get', params })
}

export function listKbDocChunks(docId: IdLike): Promise<ApiResponse<KbChunkItem[]>> {
  return request({ url: `/ehs/kb/docs/${docId}/chunks`, method: 'get' })
}

export function ingestKbText(data: Record<string, unknown>): Promise<ApiResponse<{ chunk_count?: number }>> {
  return request({ url: '/ehs/kb/ingest', method: 'post', data, timeout: 45000 })
}

export function uploadKbFile(formData: FormData): Promise<ApiResponse<{ chunk_count?: number }>> {
  return request({
    url: '/ehs/kb/upload',
    method: 'post',
    data: formData,
    headers: { 'Content-Type': 'multipart/form-data' },
    timeout: 60000
  })
}

export function deleteKbDoc(docId: IdLike): Promise<ApiResponse> {
  return request({ url: `/ehs/kb/docs/${docId}`, method: 'delete' })
}

export function recommendKbLaws(params: {
  query: string
  placeType?: string
  topK?: number
}): Promise<ApiResponse<KbCitationItem[]>> {
  return request({ url: '/ehs/kb/recommend', method: 'get', params })
}

// ==================== 7. GliHub 3.0 边缘计算网关与 OTA ====================
export function listEdgeNodes(): Promise<ApiResponse<EdgeNodeItem[]>> {
  return request({ url: '/ehs/edge/nodes', method: 'get' })
}

export function updateEdgeChannelRoi(data: {
  nodeCode: string
  channelCode: string
  taskType: string
  confThreshold: number
  roiPolygon: number[][]
}): Promise<ApiResponse<{ configVersion?: number }>> {
  return request({ url: '/ehs/edge/channels/roi', method: 'put', data })
}

export function listEdgeOtaModels(): Promise<ApiResponse<EdgeOtaModelItem[]>> {
  return request({ url: '/ehs/edge/ota/models', method: 'get' })
}

export function pushEdgeOtaModel(data: {
  nodeCode: string
  targetModelFile: string
}): Promise<ApiResponse<{ otaId?: IdLike }>> {
  return request({ url: '/ehs/edge/ota/push', method: 'post', data })
}

// ==================== 8. GliHub 3.0 七大 AI 模型选装中心 ====================
export function listAiPlugins(): Promise<ApiResponse<AiPluginOverview>> {
  return request({ url: '/ehs/plugins', method: 'get' })
}

export function toggleAiPlugin(pluginId: string, data: Record<string, unknown>): Promise<ApiResponse> {
  return request({ url: `/ehs/plugins/${pluginId}/toggle`, method: 'post', data })
}

export function switchPrecisionProfile(data: { deploy_profile: string }): Promise<ApiResponse> {
  return request({ url: '/ehs/plugins/profile', method: 'post', data })
}

export function runOpenVocabDetect(data: Record<string, unknown>): Promise<ApiResponse<OpenVocabDetectResponse>> {
  return request({ url: '/ehs/plugins/open-vocab', method: 'post', data, timeout: 45000 })
}

// ==================== 9. P1/P2 异步任务与不可变审计 ====================
export function listAsyncTasks(params?: Record<string, unknown>): Promise<ApiResponse<Record<string, unknown>>> {
  return request({ url: '/ehs/tasks', method: 'get', params })
}

export function listAuditLogs(params?: Record<string, unknown>): Promise<ApiResponse<Record<string, unknown>>> {
  return request({ url: '/ehs/audit/logs', method: 'get', params })
}

export function verifyAuditChain(tenantId?: string): Promise<ApiResponse<{ valid: boolean }>> {
  return request({ url: '/ehs/audit/verify-chain', method: 'get', params: { tenantId } })
}

export function resolveBackendAssetUrl(relPath?: string | null): string {
  if (!relPath) return ''
  if (relPath.startsWith('http://') || relPath.startsWith('https://')) return relPath
  const base = import.meta.env.VITE_APP_BASE_API || '/dev-api'
  return base + (relPath.startsWith('/') ? relPath : `/${relPath}`)
}
