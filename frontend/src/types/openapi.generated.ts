/* eslint-disable */
/**
 * AUTO-GENERATED FROM docs/contracts/openapi-v3.json
 * Title: GliHub 3.0 AI-EHS 端云协同智能安全风控平台 API | OpenAPI: 3.1.0 | Version: 3.0.0
 * Re-generate via: `npm run gen:api-types` (inside `frontend/`)
 * DO NOT EDIT MANUALLY.
 */

export interface OpenApiSchemas {
  AjaxResult: {
    empty?: boolean;
    error?: boolean;
    success?: boolean;
    warn?: boolean;
  };
  EhsCameraPoint: {
    createBy?: string;
    createTime?: string;
    defaultModelCode?: string;
    defaultModelId?: number | string;
    deptId?: number | string;
    deptName?: string;
    hazardId?: number | string;
    hazardName?: string;
    mapX?: number;
    mapY?: number;
    params?: Record<string, unknown>;
    placeType?: string;
    pointCode?: string;
    pointId?: number | string;
    pointName?: string;
    remark?: string;
    status?: string;
    streamProtocol?: string;
    streamUrl?: string;
    updateBy?: string;
    updateTime?: string;
  };
  EhsEmergencyDrill: {
    accidentType?: string;
    actionCardMarkdown?: string;
    affectedEquipJson?: string;
    affectedStaffCount?: number;
    aiContentSource?: string;
    alertId?: number | string;
    createBy?: string;
    createTime?: string;
    drillId?: number | string;
    drillNo?: string;
    hazardId?: number | string;
    hazardName?: string;
    humanReviewStatus?: string;
    leakMassKg?: number;
    params?: Record<string, unknown>;
    r1DeathM?: number;
    r2SeriousM?: number;
    r3MinorM?: number;
    r4PropertyM?: number;
    remark?: string;
    tenantId?: string;
    tntEquivalentKg?: number;
    triggerType?: string;
    updateBy?: string;
    updateTime?: string;
    windDirection?: string;
    windSpeedMs?: number;
  };
  EhsEvalRecord: {
    aiContentSource?: string;
    aiParamAdviceJson?: string;
    aiReportMarkdown?: string;
    algorithmVersion?: string;
    areaName?: string;
    calculationStepsJson?: string;
    coefficientVersion?: string;
    createBy?: string;
    createTime?: string;
    deptId?: number | string;
    dynamicAlertCount?: number;
    evalId?: number | string;
    evalMethod?: string;
    evalNo?: string;
    evaluator?: string;
    formulaVersion?: string;
    hazardId?: number | string;
    humanConfirmed?: boolean;
    humanReviewStatus?: string;
    inputParamsJson?: string;
    openOrderCount?: number;
    operatorId?: number | string;
    params?: Record<string, unknown>;
    placeType?: string;
    reEvalRecommended?: boolean;
    remark?: string;
    resultMetricsJson?: string;
    reviewerId?: number | string;
    riskGrade?: string;
    safetyDisclaimerAck?: boolean;
    standardReference?: string;
    tenantId?: string;
    updateBy?: string;
    updateTime?: string;
  };
  EhsHazardOrder: {
    aiRecheckComment?: string;
    aiRecheckPassed?: boolean;
    alertId?: number | string;
    createBy?: string;
    createTime?: string;
    deadline?: string;
    deptId?: number | string;
    deptName?: string;
    equipId?: number | string;
    equipName?: string;
    hazardCategory?: string;
    hazardId?: number | string;
    hazardName?: string;
    hazardTitle?: string;
    legalBasis?: string;
    orderId?: number | string;
    orderNo?: string;
    params?: Record<string, unknown>;
    placeType?: string;
    rectifyImageUrl?: string;
    rectifyMeasure?: string;
    rectifyNote?: string;
    remark?: string;
    responsibleName?: string;
    responsibleUserId?: number | string;
    riskLevel?: string;
    sourceType?: string;
    status?: string;
    tenantId?: string;
    updateBy?: string;
    updateTime?: string;
  };
  EhsHazardProfile: {
    actualQtyTon?: number;
    casNo?: string;
    chemicalName?: string;
    combustionHeatKj?: number;
    createBy?: string;
    createTime?: string;
    criticalQtyTon?: number;
    deptId?: number | string;
    deptName?: string;
    dowMf?: number;
    emergencyMeasures?: string;
    hazardCode?: string;
    hazardId?: number | string;
    hazardName?: string;
    leader?: string;
    majorHazardGrade?: string;
    mapX?: number;
    mapY?: number;
    onDutyCount?: number;
    params?: Record<string, unknown>;
    phone?: string;
    physicochemicalProps?: string;
    placeType?: string;
    ppeRequirements?: string;
    rIndex?: number;
    relatedEquipIds?: string;
    remark?: string;
    riskLevel?: string;
    status?: string;
    tenantId?: string;
    updateBy?: string;
    updateTime?: string;
  };
  EhsKbDocument: {
    applicableIndustry?: string;
    applicableRegion?: string;
    chunkCount?: number;
    createBy?: string;
    createTime?: string;
    docCategory?: string;
    docId?: number | string;
    docTitle?: string;
    docVersion?: string;
    effectiveDate?: string;
    filePath?: string;
    noticeId?: number;
    ocrEngine?: string;
    params?: Record<string, unknown>;
    parseStatus?: string;
    remark?: string;
    repealDate?: string;
    sourceAuthority?: string;
    standardCode?: string;
    tenantId?: string;
    updateBy?: string;
    updateTime?: string;
    validityStatus?: string;
  };
  EhsVisionAlert: {
    ackedAt?: string;
    aiRawResultJson?: string;
    alertId?: number | string;
    alertNo?: string;
    annotatedImageUrl?: string;
    citedLawsJson?: string;
    createBy?: string;
    createTime?: string;
    deptId?: number | string;
    deptName?: string;
    detectionsJson?: string;
    eventId?: string;
    evidenceSha256?: string;
    finalConclusion?: string;
    handleStatus?: string;
    handledAt?: string;
    humanReviewConclusion?: string;
    inferenceBackend?: string;
    inferenceMs?: number;
    isRealHazard?: boolean;
    maxConfidence?: number;
    modelCode?: string;
    modelSha256?: string;
    modelVersion?: string;
    occurredAt?: string;
    orderId?: number | string;
    params?: Record<string, unknown>;
    placeType?: string;
    pointId?: number | string;
    pointName?: string;
    promptText?: string;
    quantizationType?: string;
    rawImageUrl?: string;
    receivedAt?: string;
    remark?: string;
    retentionUntil?: string;
    reviewerId?: number | string;
    severity?: string;
    tenantId?: string;
    thresholdVersion?: string;
    updateBy?: string;
    updateTime?: string;
    violationType?: string;
    vlmDescription?: string;
    vlmModel?: string;
    vlmReviewed?: boolean;
    vlmSuggestion?: string;
  };
  EhsVisionModel: {
    adapterType?: string;
    applicablePlaces?: string;
    confThreshold?: number;
    createBy?: string;
    createTime?: string;
    ioUThreshold?: number;
    iouThreshold?: number;
    isDefault?: boolean;
    labelsJson?: string;
    modelCode?: string;
    modelId?: number | string;
    modelName?: string;
    params?: Record<string, unknown>;
    remark?: string;
    runtimeMessage?: string;
    runtimeReady?: boolean;
    status?: string;
    taskType?: string;
    updateBy?: string;
    updateTime?: string;
    vlmReviewEnabled?: boolean;
    vlmTriggerConf?: number;
    weightsPath?: string;
  };
  JsonMap: {
    empty?: boolean;
  };
  LoginBody: {
    code?: string;
    password?: string;
    username?: string;
    uuid?: string;
  };
  SseEmitter: {
    timeout?: number | string;
  };
  SysConfig: {
    configId?: number | string;
    configKey: string;
    configName: string;
    configType?: string;
    configValue: string;
    createBy?: string;
    createTime?: string;
    params?: Record<string, unknown>;
    remark?: string;
    updateBy?: string;
    updateTime?: string;
  };
  SysDept: {
    ancestors?: string;
    children?: OpenApiSchemas['SysDept'][];
    createBy?: string;
    createTime?: string;
    delFlag?: string;
    deptId?: number | string;
    deptName: string;
    email?: string;
    leader?: string;
    orderNum: number;
    params?: Record<string, unknown>;
    parentId?: number | string;
    parentName?: string;
    phone?: string;
    remark?: string;
    status?: string;
    updateBy?: string;
    updateTime?: string;
  };
  SysDictData: {
    createBy?: string;
    createTime?: string;
    cssClass?: string;
    default?: boolean;
    dictCode?: number | string;
    dictLabel: string;
    dictSort?: number | string;
    dictType: string;
    dictValue: string;
    isDefault?: string;
    listClass?: string;
    params?: Record<string, unknown>;
    remark?: string;
    status?: string;
    updateBy?: string;
    updateTime?: string;
  };
  SysDictType: {
    createBy?: string;
    createTime?: string;
    dictId?: number | string;
    dictName: string;
    dictType: string;
    params?: Record<string, unknown>;
    remark?: string;
    status?: string;
    updateBy?: string;
    updateTime?: string;
  };
  SysMenu: {
    children?: OpenApiSchemas['SysMenu'][];
    component?: string;
    createBy?: string;
    createTime?: string;
    icon?: string;
    isCache?: string;
    isFrame?: string;
    menuId?: number | string;
    menuName: string;
    menuType: string;
    orderNum: number;
    params?: Record<string, unknown>;
    parentId?: number | string;
    parentName?: string;
    path?: string;
    perms?: string;
    query?: string;
    remark?: string;
    status?: string;
    updateBy?: string;
    updateTime?: string;
    visible?: string;
  };
  SysNotice: {
    createBy?: string;
    createTime?: string;
    noticeContent?: string;
    noticeId?: number | string;
    noticeTitle: string;
    noticeType?: string;
    params?: Record<string, unknown>;
    remark?: string;
    status?: string;
    updateBy?: string;
    updateTime?: string;
  };
  SysPost: {
    createBy?: string;
    createTime?: string;
    flag?: boolean;
    params?: Record<string, unknown>;
    postCode: string;
    postId?: number | string;
    postName: string;
    postSort: number;
    remark?: string;
    status?: string;
    updateBy?: string;
    updateTime?: string;
  };
  SysRole: {
    admin?: boolean;
    createBy?: string;
    createTime?: string;
    dataScope?: string;
    delFlag?: string;
    deptCheckStrictly?: boolean;
    deptIds?: Array<number | string>;
    flag?: boolean;
    menuCheckStrictly?: boolean;
    menuIds?: Array<number | string>;
    params?: Record<string, unknown>;
    permissions?: string[];
    remark?: string;
    roleId?: number | string;
    roleKey: string;
    roleName: string;
    roleSort: number;
    status?: string;
    updateBy?: string;
    updateTime?: string;
  };
  SysUser: {
    admin?: boolean;
    avatar?: string;
    createBy?: string;
    createTime?: string;
    delFlag?: string;
    dept?: OpenApiSchemas['SysDept'];
    deptId?: number | string;
    email?: string;
    loginDate?: string;
    loginIp?: string;
    nickName?: string;
    params?: Record<string, unknown>;
    password?: string;
    phonenumber?: string;
    postIds?: Array<number | string>;
    remark?: string;
    roleId?: number | string;
    roleIds?: Array<number | string>;
    roles?: OpenApiSchemas['SysRole'][];
    sex?: string;
    status?: string;
    updateBy?: string;
    updateTime?: string;
    userId?: number | string;
    userName: string;
  };
  SysUserRole: {
    roleId?: number | string;
    userId?: number | string;
  };
  TableDataInfo: {
    code?: number;
    list?: unknown[];
    msg?: string;
    rows?: unknown[];
    total?: number | string;
  };
}

export interface OpenApiOperationSpec {
  method: 'GET' | 'POST' | 'PUT' | 'DELETE' | 'PATCH';
  operationId: string;
  request: unknown;
  response: unknown;
}

export interface OpenApiPaths {
  "/": {
    get: {
      operationId: "index";
      request: undefined;
      response: string;
    };
    post: {
      operationId: "index_1";
      request: undefined;
      response: string;
    };
    put: {
      operationId: "index_2";
      request: undefined;
      response: string;
    };
    delete: {
      operationId: "index_3";
      request: undefined;
      response: string;
    };
    patch: {
      operationId: "index_4";
      request: undefined;
      response: string;
    };
  };
  "/captchaImage": {
    get: {
      operationId: "getCode";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/common/download": {
    get: {
      operationId: "fileDownload";
      request: undefined;
      response: unknown;
    };
  };
  "/common/download/resource": {
    get: {
      operationId: "resourceDownload";
      request: undefined;
      response: unknown;
    };
  };
  "/common/upload": {
    post: {
      operationId: "uploadFile";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/common/uploads": {
    post: {
      operationId: "uploadFiles";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/audit/logs": {
    get: {
      operationId: "listLogs";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/audit/verify-chain": {
    get: {
      operationId: "verifyChain";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/dashboard/overview": {
    get: {
      operationId: "dashboardOverview";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/edge/alerts/batch": {
    post: {
      operationId: "receiveEdgeAlertsBatch";
      request: string;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/edge/channels/roi": {
    put: {
      operationId: "updateChannelRoi";
      request: Record<string, unknown>;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/edge/config/{nodeCode}": {
    get: {
      operationId: "getNodeConfig";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/edge/dlq": {
    get: {
      operationId: "listDlq";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/edge/dlq/{dlqId}/replay": {
    post: {
      operationId: "replayDlq";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/edge/enroll": {
    post: {
      operationId: "enrollDevice";
      request: Record<string, unknown>;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/edge/heartbeat": {
    post: {
      operationId: "heartbeat";
      request: string;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/edge/nodes": {
    get: {
      operationId: "listNodes";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/edge/nodes/{nodeCode}/bootstrap": {
    post: {
      operationId: "issueBootstrap";
      request: Record<string, unknown>;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/edge/nodes/{nodeCode}/provision": {
    post: {
      operationId: "provisionNode";
      request: Record<string, unknown>;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/edge/nodes/{nodeCode}/rotate-credential": {
    post: {
      operationId: "rotateCredential";
      request: Record<string, unknown>;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/edge/nodes/{nodeCode}/status": {
    put: {
      operationId: "updateNodeStatus";
      request: Record<string, unknown>;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/edge/ota/download/{modelFile}": {
    get: {
      operationId: "downloadOtaModel";
      request: undefined;
      response: string;
    };
  };
  "/ehs/edge/ota/models": {
    get: {
      operationId: "listOtaModels";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/edge/ota/push": {
    post: {
      operationId: "pushOtaModel";
      request: Record<string, unknown>;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/edge/register": {
    post: {
      operationId: "registerNode";
      request: string;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/emergency/drills": {
    get: {
      operationId: "listDrills";
      request: undefined;
      response: OpenApiSchemas['TableDataInfo'];
    };
  };
  "/ehs/emergency/simulate": {
    post: {
      operationId: "simulateEmergency";
      request: Record<string, unknown>;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/evaluate/ai-assist": {
    post: {
      operationId: "aiParamAssist";
      request: Record<string, unknown>;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/evaluate/ai-report": {
    post: {
      operationId: "generateAndSaveReport";
      request: Record<string, unknown>;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/evaluate/calc-and-save": {
    post: {
      operationId: "archiveCalc";
      request: OpenApiSchemas['EhsEvalRecord'];
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/evaluate/compute": {
    post: {
      operationId: "computeDeterministic";
      request: Record<string, unknown>;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/evaluate/dynamic-status": {
    get: {
      operationId: "dynamicStatus";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/evaluate/records": {
    get: {
      operationId: "listRecords";
      request: undefined;
      response: OpenApiSchemas['TableDataInfo'];
    };
  };
  "/ehs/evaluate/tnt-impact": {
    post: {
      operationId: "tntImpact";
      request: Record<string, unknown>;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/hazard": {
    post: {
      operationId: "addHazard";
      request: OpenApiSchemas['EhsHazardProfile'];
      response: OpenApiSchemas['AjaxResult'];
    };
    put: {
      operationId: "editHazard";
      request: OpenApiSchemas['EhsHazardProfile'];
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/hazard/profiles": {
    get: {
      operationId: "listHazardProfiles";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/hazard/{hazardId}": {
    delete: {
      operationId: "deleteHazard";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/hazard/{hazardId}/graph": {
    get: {
      operationId: "hazardGraph";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/kb/chat/stream": {
    post: {
      operationId: "streamComplianceChat";
      request: Record<string, unknown>;
      response: OpenApiSchemas['SseEmitter'];
    };
  };
  "/ehs/kb/docs": {
    get: {
      operationId: "listDocs";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/kb/docs/{docId}": {
    delete: {
      operationId: "deleteDoc";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/kb/docs/{docId}/chunks": {
    get: {
      operationId: "listDocChunks";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/kb/ingest": {
    post: {
      operationId: "ingestText";
      request: Record<string, unknown>;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/kb/recommend": {
    get: {
      operationId: "recommendLaws";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/kb/upload": {
    post: {
      operationId: "uploadAndIngestDoc";
      request: {
      file: string;
    };
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/order": {
    post: {
      operationId: "create";
      request: OpenApiSchemas['EhsHazardOrder'];
      response: OpenApiSchemas['AjaxResult'];
    };
    put: {
      operationId: "modify";
      request: OpenApiSchemas['EhsHazardOrder'];
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/order/list": {
    get: {
      operationId: "list_10";
      request: undefined;
      response: OpenApiSchemas['TableDataInfo'];
    };
  };
  "/ehs/order/{orderIds}": {
    delete: {
      operationId: "remove_9";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/order/{orderId}": {
    get: {
      operationId: "detail";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/order/{orderId}/rectify-sample": {
    post: {
      operationId: "rectifyWithSample";
      request: Record<string, unknown>;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/order/{orderId}/rectify-upload": {
    post: {
      operationId: "uploadRectifyAndRecheck";
      request: {
      file: string;
    };
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/plugins": {
    get: {
      operationId: "listPlugins";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/plugins/open-vocab": {
    post: {
      operationId: "testOpenVocab";
      request: Record<string, unknown>;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/plugins/profile": {
    post: {
      operationId: "switchPrecisionProfile";
      request: Record<string, unknown>;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/plugins/{pluginId}/toggle": {
    post: {
      operationId: "togglePlugin";
      request: Record<string, unknown>;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/tasks": {
    get: {
      operationId: "list";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
    post: {
      operationId: "submit";
      request: OpenApiSchemas['JsonMap'];
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/tasks/{taskId}/retry": {
    post: {
      operationId: "retryDeadLetter";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/vision/alerts": {
    get: {
      operationId: "listAlerts";
      request: undefined;
      response: OpenApiSchemas['TableDataInfo'];
    };
  };
  "/ehs/vision/alerts/{alertId}/convert-order": {
    put: {
      operationId: "convertAlertToOrder";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/vision/alerts/{alertId}/dismiss": {
    put: {
      operationId: "dismissAlert";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/vision/alerts/{alertId}/evidence": {
    get: {
      operationId: "downloadVerifiedEvidence";
      request: undefined;
      response: string;
    };
  };
  "/ehs/vision/alerts/{alertId}/review": {
    put: {
      operationId: "reviewAlert";
      request: Record<string, unknown>;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/vision/detect/sample": {
    post: {
      operationId: "detectSampleImage";
      request: Record<string, unknown>;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/vision/detect/upload": {
    post: {
      operationId: "detectUploadedImage";
      request: {
      file: string;
    };
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/vision/models": {
    get: {
      operationId: "listModels";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
    post: {
      operationId: "saveNewModel";
      request: OpenApiSchemas['EhsVisionModel'];
      response: OpenApiSchemas['AjaxResult'];
    };
    put: {
      operationId: "editModel";
      request: OpenApiSchemas['EhsVisionModel'];
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/vision/models/{modelId}": {
    delete: {
      operationId: "removeModel";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/vision/points": {
    get: {
      operationId: "listPoints";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/ehs/vision/samples": {
    get: {
      operationId: "builtInSamples";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/getInfo": {
    get: {
      operationId: "getInfo_10";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/getRouters": {
    get: {
      operationId: "getRouters";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/login": {
    post: {
      operationId: "login";
      request: OpenApiSchemas['LoginBody'];
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/config": {
    post: {
      operationId: "add_8";
      request: OpenApiSchemas['SysConfig'];
      response: OpenApiSchemas['AjaxResult'];
    };
    put: {
      operationId: "edit_8";
      request: OpenApiSchemas['SysConfig'];
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/config/configKey/{configKey}": {
    get: {
      operationId: "getConfigKey";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/config/export": {
    post: {
      operationId: "export_5";
      request: undefined;
      response: unknown;
    };
  };
  "/system/config/list": {
    get: {
      operationId: "list_9";
      request: undefined;
      response: OpenApiSchemas['TableDataInfo'];
    };
  };
  "/system/config/refreshCache": {
    delete: {
      operationId: "refreshCache_1";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/config/{configIds}": {
    delete: {
      operationId: "remove_8";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/config/{configId}": {
    get: {
      operationId: "getInfo_9";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/dept": {
    post: {
      operationId: "add_7";
      request: OpenApiSchemas['SysDept'];
      response: OpenApiSchemas['AjaxResult'];
    };
    put: {
      operationId: "edit_7";
      request: OpenApiSchemas['SysDept'];
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/dept/list": {
    get: {
      operationId: "list_8";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/dept/list/exclude/{deptId}": {
    get: {
      operationId: "excludeChild";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/dept/{deptId}": {
    get: {
      operationId: "getInfo_8";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
    delete: {
      operationId: "remove_1";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/dict/data": {
    post: {
      operationId: "add_6";
      request: OpenApiSchemas['SysDictData'];
      response: OpenApiSchemas['AjaxResult'];
    };
    put: {
      operationId: "edit_6";
      request: OpenApiSchemas['SysDictData'];
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/dict/data/export": {
    post: {
      operationId: "export_4";
      request: undefined;
      response: unknown;
    };
  };
  "/system/dict/data/list": {
    get: {
      operationId: "list_7";
      request: undefined;
      response: OpenApiSchemas['TableDataInfo'];
    };
  };
  "/system/dict/data/type/{dictType}": {
    get: {
      operationId: "dictType";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/dict/data/{dictCodes}": {
    delete: {
      operationId: "remove_7";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/dict/data/{dictCode}": {
    get: {
      operationId: "getInfo_7";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/dict/type": {
    post: {
      operationId: "add_5";
      request: OpenApiSchemas['SysDictType'];
      response: OpenApiSchemas['AjaxResult'];
    };
    put: {
      operationId: "edit_5";
      request: OpenApiSchemas['SysDictType'];
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/dict/type/export": {
    post: {
      operationId: "export_3";
      request: undefined;
      response: unknown;
    };
  };
  "/system/dict/type/list": {
    get: {
      operationId: "list_6";
      request: undefined;
      response: OpenApiSchemas['TableDataInfo'];
    };
  };
  "/system/dict/type/optionselect": {
    get: {
      operationId: "optionselect_2";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/dict/type/refreshCache": {
    delete: {
      operationId: "refreshCache";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/dict/type/{dictIds}": {
    delete: {
      operationId: "remove_6";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/dict/type/{dictId}": {
    get: {
      operationId: "getInfo_6";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/menu": {
    post: {
      operationId: "add_4";
      request: OpenApiSchemas['SysMenu'];
      response: OpenApiSchemas['AjaxResult'];
    };
    put: {
      operationId: "edit_4";
      request: OpenApiSchemas['SysMenu'];
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/menu/list": {
    get: {
      operationId: "list_5";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/menu/roleMenuTreeselect/{roleId}": {
    get: {
      operationId: "roleMenuTreeselect";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/menu/treeselect": {
    get: {
      operationId: "treeselect";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/menu/{menuId}": {
    get: {
      operationId: "getInfo_5";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
    delete: {
      operationId: "remove";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/notice": {
    post: {
      operationId: "add_3";
      request: OpenApiSchemas['SysNotice'];
      response: OpenApiSchemas['AjaxResult'];
    };
    put: {
      operationId: "edit_3";
      request: OpenApiSchemas['SysNotice'];
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/notice/list": {
    get: {
      operationId: "list_4";
      request: undefined;
      response: OpenApiSchemas['TableDataInfo'];
    };
  };
  "/system/notice/{noticeIds}": {
    delete: {
      operationId: "remove_5";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/notice/{noticeId}": {
    get: {
      operationId: "getInfo_4";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/post": {
    post: {
      operationId: "add_2";
      request: OpenApiSchemas['SysPost'];
      response: OpenApiSchemas['AjaxResult'];
    };
    put: {
      operationId: "edit_2";
      request: OpenApiSchemas['SysPost'];
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/post/export": {
    post: {
      operationId: "export_2";
      request: undefined;
      response: unknown;
    };
  };
  "/system/post/list": {
    get: {
      operationId: "list_3";
      request: undefined;
      response: OpenApiSchemas['TableDataInfo'];
    };
  };
  "/system/post/optionselect": {
    get: {
      operationId: "optionselect_1";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/post/{postIds}": {
    delete: {
      operationId: "remove_4";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/post/{postId}": {
    get: {
      operationId: "getInfo_3";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/role": {
    post: {
      operationId: "add_1";
      request: OpenApiSchemas['SysRole'];
      response: OpenApiSchemas['AjaxResult'];
    };
    put: {
      operationId: "edit_1";
      request: OpenApiSchemas['SysRole'];
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/role/authUser/allocatedList": {
    get: {
      operationId: "allocatedList";
      request: undefined;
      response: OpenApiSchemas['TableDataInfo'];
    };
  };
  "/system/role/authUser/cancel": {
    put: {
      operationId: "cancelAuthUser";
      request: OpenApiSchemas['SysUserRole'];
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/role/authUser/cancelAll": {
    put: {
      operationId: "cancelAuthUserAll";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/role/authUser/selectAll": {
    put: {
      operationId: "selectAuthUserAll";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/role/authUser/unallocatedList": {
    get: {
      operationId: "unallocatedList";
      request: undefined;
      response: OpenApiSchemas['TableDataInfo'];
    };
  };
  "/system/role/changeStatus": {
    put: {
      operationId: "changeStatus_1";
      request: OpenApiSchemas['SysRole'];
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/role/dataScope": {
    put: {
      operationId: "dataScope";
      request: OpenApiSchemas['SysRole'];
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/role/deptTree/{roleId}": {
    get: {
      operationId: "deptTree_1";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/role/export": {
    post: {
      operationId: "export_1";
      request: undefined;
      response: unknown;
    };
  };
  "/system/role/list": {
    get: {
      operationId: "list_2";
      request: undefined;
      response: OpenApiSchemas['TableDataInfo'];
    };
  };
  "/system/role/optionselect": {
    get: {
      operationId: "optionselect";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/role/{roleIds}": {
    delete: {
      operationId: "remove_3";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/role/{roleId}": {
    get: {
      operationId: "getInfo_2";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/user": {
    post: {
      operationId: "add";
      request: OpenApiSchemas['SysUser'];
      response: OpenApiSchemas['AjaxResult'];
    };
    put: {
      operationId: "edit";
      request: OpenApiSchemas['SysUser'];
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/user/": {
    get: {
      operationId: "getInfo_1";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/user/authRole": {
    put: {
      operationId: "insertAuthRole";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/user/authRole/{userId}": {
    get: {
      operationId: "authRole";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/user/changeStatus": {
    put: {
      operationId: "changeStatus";
      request: OpenApiSchemas['SysUser'];
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/user/deptTree": {
    get: {
      operationId: "deptTree";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/user/export": {
    post: {
      operationId: "export";
      request: undefined;
      response: unknown;
    };
  };
  "/system/user/importData": {
    post: {
      operationId: "importData";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/user/importTemplate": {
    post: {
      operationId: "importTemplate";
      request: undefined;
      response: unknown;
    };
  };
  "/system/user/list": {
    get: {
      operationId: "list_1";
      request: undefined;
      response: OpenApiSchemas['TableDataInfo'];
    };
  };
  "/system/user/profile": {
    get: {
      operationId: "profile";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
    put: {
      operationId: "updateProfile";
      request: OpenApiSchemas['SysUser'];
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/user/profile/avatar": {
    post: {
      operationId: "avatar";
      request: {
      avatarfile: string;
    };
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/user/profile/updatePwd": {
    put: {
      operationId: "updatePwd";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/user/resetPwd": {
    put: {
      operationId: "resetPwd";
      request: OpenApiSchemas['SysUser'];
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/user/{userIds}": {
    delete: {
      operationId: "remove_2";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
  "/system/user/{userId}": {
    get: {
      operationId: "getInfo";
      request: undefined;
      response: OpenApiSchemas['AjaxResult'];
    };
  };
}
