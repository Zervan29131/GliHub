import type { IdLike, RiskTagType } from './api'

export type PlaceType = 'production' | 'storage' | 'auxiliary'
export type EvalMethod = 'DOW' | 'LEC' | 'TNT' | 'SCL' | 'COMPREHENSIVE'
export type DeployProfile = 'core' | 'ai-lite' | 'cpu-int8' | 'ai-standard' | 'local-q4' | 'gpu' | 'gpu-pro'

export interface SysDeptItem {
  deptId: number
  parentId?: number
  deptName: string
}

export interface SysUserProfile {
  userId: IdLike
  deptId?: IdLike
  userName: string
  nickName?: string
  avatar?: string
}

export interface UserInfoPayload {
  user: SysUserProfile
  roles: string[]
  permissions: string[]
}

export interface LoginPayload {
  username: string
  password: string
  code?: string
  uuid?: string
}

export interface DynamicRiskStatus {
  reEvalTriggered: boolean
  warningMessage: string
  recentAlertsCount?: number
  openOrdersCount?: number
}

export interface DowFormState {
  unitName: string
  mf: number
  f1: number
  f2: number
  cFactor: number
}

export interface DowResultState {
  f3: string
  fei: string
  compensatedFei: string
  radius: string
  area: string
  level: string
  tagType: RiskTagType
  compLevel: string
  compTagType: RiskTagType
}

export interface LecFormState {
  jobName: string
  l: number
  e: number
  c: number
}

export interface LecResultState {
  d: string
  grade: string
  levelText: string
  tagType: RiskTagType
  advice: string
}

export interface TntFormState {
  hazardId?: number
  wf: number
  alpha: number
  qf: number
  qtnt: number
}

export interface TntResultState {
  wtnt: string
  r1: string
  r2: string
  r3: string
  r4: string
}

export interface SclChecklistItem {
  name: string
  standard: string
  result: '符合' | '不符合' | '不适用'
  remark: string
}

export interface SclStats {
  total: number
  pass: number
  fail: number
  rate: number
}

export interface SpatialEquipItem {
  equipId?: IdLike
  postName?: string
  equipName?: string
  equipType?: string
  distanceMeters?: number | string
  riskZone?: string
}

export interface SpatialNodeItem {
  hazardId?: number
  hazardName?: string
  nodeCode?: string
  label?: string
  name?: string
  mapX: number
  mapY: number
  x?: number
  y?: number
  onDutyCount?: number
  impactZone?: string
  zone?: string
}

export interface HazardProfileItem {
  hazardId: number
  hazardCode?: string
  hazardName: string
  chemicalName?: string
  combustionHeatKj?: number | string
  dowMf?: number | string
  majorHazardGrade?: string
  riskLevel?: string
  mapX?: number | string
  mapY?: number | string
  deptId?: number
  tenantId?: string
}

export interface SpatialImpactResult {
  affectedStaffInR3: number
  affectedEquips: SpatialEquipItem[]
  spatialNodes: SpatialNodeItem[]
  centerHazard: HazardProfileItem | null
}

export interface AiEvalAssistResponse {
  eval_method?: string
  requires_human_confirm?: boolean
  human_review_status?: string
  safety_boundary_notice?: string
  recommended_params?: Record<string, unknown>
  rationale_items?: string[]
  dynamic_re_eval_triggered?: boolean
}

export interface EvalReportResponse {
  report_markdown?: string
  generated_by?: string
  ai_content_source?: string
  human_review_status?: string
  savedEvalId?: IdLike
  evalNo?: string
}

export interface VisionDetection {
  label?: string
  class_name?: string
  label_zh?: string
  confidence: number
  bbox?: number[]
  bbox_xyxy?: number[]
}

export interface VisionAnalyzeSubResult {
  model_code?: string
  inference_ms?: number
  annotated_image_url?: string
  detections?: VisionDetection[]
  model_version?: string
  quantization_type?: string
  inference_backend?: string
  note?: string
}

export interface VlmReviewResult {
  reviewed?: boolean
  vlm_model?: string
  is_real_hazard?: boolean
  violation_type?: string
  severity?: string
  description?: string
  suggestion?: string
}

export interface KbCitationItem {
  chunk_id?: IdLike
  doc_title?: string
  docTitle?: string
  clause_no?: string
  clauseNo?: string
  chunk_text?: string
  chunkText?: string
  score?: number | string
}

export interface VisionAlertItem {
  alertId: IdLike
  alertNo?: string
  deptId?: number
  deptName?: string
  placeType?: string
  modelCode?: string
  rawImageUrl?: string
  annotatedImageUrl?: string
  violationType?: string
  severity?: string
  vlmDescription?: string
  vlmSuggestion?: string
  handleStatus?: string
  humanReviewConclusion?: string
  finalConclusion?: string
  orderId?: IdLike
  isRealHazard?: boolean
  createTime?: string
}

export interface HazardOrderItem {
  orderId: IdLike
  orderNo: string
  status?: string
  riskLevel?: string
  responsibleName?: string
}

export interface VisionDetectResponse {
  alert: VisionAlertItem
  vision: VisionAnalyzeSubResult | null
  vlmReview: VlmReviewResult | null
  citedLaws: KbCitationItem[]
  autoCreatedOrder: HazardOrderItem | null
}

export interface VisionModelItem {
  modelId?: IdLike
  modelCode: string
  modelName: string
  adapterType: string
  runtimeReady?: boolean
  runtimeMessage?: string
}

export interface CameraPointItem {
  pointId: number
  pointName: string
  deptId: number
  deptName?: string
  placeType: PlaceType | string
  defaultModelCode?: string
}

export interface SampleImageItem {
  title: string
  relPath: string
  url: string
  placeType?: PlaceType | string
}

export interface EdgeChannelItem {
  channel_code: string
  channel_name: string
  dept_id?: number
  place_type?: string
  task_type?: 'detect' | 'pose' | 'seg' | 'obb' | string
  conf_threshold?: number
  roiPolygon?: number[][]
}

export interface EdgeOtaHistoryItem {
  ota_id: IdLike
  target_model_file: string
  model_version?: string
  version_seq?: number
  ota_status: string
  create_time?: string
}

export interface EdgeNodeItem {
  node_id?: IdLike
  node_code: string
  node_name: string
  online_status: string
  chip_model?: string
  os_arch?: string
  precision_mode?: string
  current_fps?: number
  mem_mb?: number
  offline_queue_size?: number
  active_model_code?: string
  config_version?: number
  local_debug_url?: string
  channels?: EdgeChannelItem[]
  otaHistory?: EdgeOtaHistoryItem[]
}

export interface EdgeOtaModelItem {
  fileName: string
  modelCode?: string
  modelVersion?: string
  versionSeq?: number
  precision?: string
  sha256?: string
  sizeMb?: number | string
}

export interface KbDocumentItem {
  docId: IdLike
  docTitle: string
  docCategory: string
  standardCode?: string
  chunkCount?: number
  validityStatus?: string
}

export interface KbChunkItem {
  chunkId?: IdLike
  clauseNo: string
  chunkText: string
  applicablePlaces?: string
}

export interface AiPluginItem {
  plugin_id: string
  layer: string
  name: string
  description: string
  enabled: boolean
  installed: boolean
  status: string
  preferred_precision?: string
  min_ram_mb?: number
  install_command?: string
  fallback_behavior?: string
}

export interface AiHardwareSummary {
  chip_model?: string
  accelerator_tier?: string
  available_ort_providers?: string[]
  cpu_threads?: number
}

export interface AiPluginOverview {
  deploy_profile?: string
  hardware?: AiHardwareSummary
  plugins?: AiPluginItem[]
  degraded?: boolean
}

export interface OpenVocabDetectResponse {
  vision?: VisionAnalyzeSubResult
  vlm_review?: VlmReviewResult
  degraded?: boolean
}
