import { expect, test } from '@playwright/test'

const MOCK_ROUTERS = [
  {
    name: 'EhsRoot',
    path: '/ehs-p2',
    hidden: false,
    redirect: 'noRedirect',
    component: 'Layout',
    alwaysShow: true,
    meta: { title: 'EHS安全中心', icon: 'skill' },
    children: [
      {
        name: 'Evaluate',
        path: 'evaluate',
        hidden: false,
        component: 'system/evaluate/index',
        meta: { title: '动态安全评价引擎', icon: 'skill' }
      },
      {
        name: 'VisionWorkbench',
        path: 'workbench',
        hidden: false,
        component: 'ehs/vision/workbench',
        meta: { title: '视觉研判工作台', icon: 'monitor' }
      },
      {
        name: 'EhsEdgeCenter',
        path: 'edge',
        hidden: false,
        component: 'ehs/edge/index',
        meta: { title: '边缘节点与电子围栏', icon: 'tree' }
      },
      {
        name: 'EhsVectorKb',
        path: 'kb',
        hidden: false,
        component: 'ehs/kb/index',
        meta: { title: '法规标准向量知识库', icon: 'clipboard' }
      },
      {
        name: 'EhsAiPluginsCenter',
        path: 'plugins',
        hidden: false,
        component: 'ehs/plugins/index',
        meta: { title: 'AI七大模型选装中心', icon: 'tool' }
      }
    ]
  }
]

async function setupMockBackend(page: import('@playwright/test').Page) {
  await page.context().addCookies([
    {
      name: 'Admin-Token',
      value: 'e2e-mock-jwt-token',
      domain: '127.0.0.1',
      path: '/'
    }
  ])

  await page.route('**/dev-api/**', async (route) => {
    const req = route.request()
    const url = req.url()
    const path = new URL(url).pathname.replace(/^\/dev-api/, '')

    const ok = (data: unknown) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ code: 200, msg: '操作成功', data })
      })

    if (path === '/getInfo') {
      return route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          code: 200,
          msg: '操作成功',
          user: { userId: 1, deptId: 103, userName: 'admin', avatar: '' },
          roles: ['admin'],
          permissions: ['*:*:*']
        })
      })
    }
    if (path === '/getRouters') return ok(MOCK_ROUTERS)
    if (path.startsWith('/system/dept/list')) {
      return ok([{ deptId: 103, parentId: 100, deptName: '采油作业区' }])
    }
    if (path.startsWith('/ehs/evaluate/dynamic-status')) {
      return ok({ reEvalTriggered: false, warningMessage: '' })
    }
    if (path.startsWith('/ehs/hazard/profiles')) {
      return ok([
        {
          hazardId: 2,
          hazardName: '甲醇储罐 T-102',
          chemicalName: '甲醇',
          combustionHeatKj: 19930,
          mapX: 72,
          mapY: 32
        }
      ])
    }
    if (path === '/ehs/evaluate/tnt-impact') {
      return ok({
        affectedStaffInR3: 3,
        affectedEquips: [{ postName: '甲醇输送泵 P-102' }],
        spatialNodes: [
          { hazardId: 2, hazardName: '甲醇储罐 T-102', mapX: 72, mapY: 32, onDutyCount: 3, impactZone: 'R1' }
        ],
        centerHazard: { hazardId: 2, mapX: 72, mapY: 32 }
      })
    }
    if (path === '/ehs/evaluate/ai-assist') {
      return ok({
        eval_method: 'DOW',
        requires_human_confirm: true,
        recommended_params: { mf: 99, f1: 2.0, f2: 1.9, cFactor: 0.72 },
        rationale_items: ['故意超出范围用于验证 Zod / 边界拦截']
      })
    }
    if (path === '/ehs/evaluate/calc-and-save') {
      return ok({ evalId: 9001, evalNo: 'EV-E2E-1' })
    }
    if (path === '/ehs/vision/models') {
      return ok([{ modelCode: 'yolov5_helmet_local', modelName: '安全帽专用模型', adapterType: 'onnx_int8' }])
    }
    if (path === '/ehs/vision/points') {
      return ok([{ pointId: 1, pointName: '1#罐区北门', deptId: 103, deptName: '采油作业区', placeType: 'production' }])
    }
    if (path === '/ehs/vision/samples') {
      return ok([{ title: '安全帽样例', relPath: 'zidane.jpg', url: '/favicon.ico', placeType: 'production' }])
    }
    if (path === '/ehs/vision/detect/sample') {
      return ok({
        alert: {
          alertId: 501,
          alertNo: 'AL-501',
          annotatedImageUrl: '/favicon.ico',
          violationType: '未佩戴安全帽',
          severity: 'HIGH'
        },
        vision: { model_code: 'yolov5_helmet_local', inference_ms: 28, detections: [{ label: 'head', confidence: 0.91 }] },
        vlmReview: { reviewed: true, is_real_hazard: true, severity: 'HIGH', description: '现场作业未戴安全帽' },
        citedLaws: [{ chunk_id: 1, doc_title: '《安全生产法》', clause_no: '第四十五条', chunk_text: '必须正确佩戴劳动防护用品' }],
        autoCreatedOrder: null
      })
    }
    if (path.startsWith('/ehs/vision/alerts')) {
      return route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          code: 200,
          total: 1,
          rows: [{ alertId: 501, alertNo: 'AL-501', violationType: '未佩戴安全帽', severity: 'HIGH', handleStatus: 'PENDING' }]
        })
      })
    }
    if (path === '/ehs/edge/nodes') {
      return ok([
        {
          node_code: 'edge-chem-zone-01',
          node_name: '危化罐区边缘盒子 #01',
          online_status: 'ONLINE',
          chip_model: 'ARM64 NPU/CPU',
          precision_mode: 'int8',
          current_fps: 24,
          mem_mb: 198,
          offline_queue_size: 0,
          active_model_code: 'yolo26n.int8.onnx',
          config_version: 2,
          channels: [{ channel_code: 'cam-tank-01', channel_name: '1#甲醇储罐云台', task_type: 'detect', conf_threshold: 0.35, roiPolygon: [[0.1, 0.1], [0.9, 0.1], [0.9, 0.9]] }],
          otaHistory: []
        }
      ])
    }
    if (path === '/ehs/edge/ota/models') {
      return ok([{ fileName: 'yolo26n.int8.onnx', modelCode: 'yolo26n', modelVersion: '3.0.1', versionSeq: 2 }])
    }
    if (path.startsWith('/ehs/kb/docs')) {
      if (path.endsWith('/chunks')) {
        return ok([{ chunkId: 11, clauseNo: '第四十五条', chunkText: '生产经营单位必须为从业人员提供符合国家标准的劳动防护用品。', applicablePlaces: 'production' }])
      }
      return ok([{ docId: 1, docTitle: '《中华人民共和国安全生产法》', docCategory: 'LAW', chunkCount: 12 }])
    }
    if (path.startsWith('/ehs/kb/recommend')) {
      return ok([{ doc_title: '《安全生产法》', clause_no: '第四十五条', chunk_text: '作业人员进入现场须规范佩戴安全帽。', score: 0.96 }])
    }
    if (path === '/ehs/plugins') {
      return ok({
        deploy_profile: 'cpu-int8',
        hardware: { chip_model: 'CPU INT8', accelerator_tier: 'cpu', available_ort_providers: ['CPUExecutionProvider'], cpu_threads: 4 },
        plugins: [
          {
            plugin_id: 'mod-yolo26',
            layer: 'L2-EdgeVision',
            name: 'YOLO26-End2End',
            description: '无NMS INT8检测',
            enabled: true,
            installed: true,
            status: 'ACTIVE',
            preferred_precision: 'int8',
            min_ram_mb: 120,
            install_command: 'glihub_cli.py install --modules yolo26',
            fallback_behavior: '确定性规则兜底'
          }
        ]
      })
    }
    return ok({})
  })
}

test('verifies Evaluate calculators, Vision workbench, Edge ROI/OTA, KB RAG, and AI Plugins pages', async ({ page }) => {
  await setupMockBackend(page)

  // 1. Four deterministic safety evaluators + Zod AI bounds check + archive
  await page.goto('/ehs-p2/evaluate')
  await expect(page.getByText('安全管理决策支持边界声明')).toBeVisible()
  await expect(page.getByText('60.80')).toBeVisible()

  await page.getByRole('button', { name: 'AI 参数依据建议' }).click()
  await expect(page.getByText('AI 智能评价参数推荐（需评价工程师复核确认）')).toBeVisible()
  await page.getByRole('button', { name: '审核通过并填入计算器' }).click()
  await expect(page.getByText('AI 建议的 Dow 参数超出合法物理边界，已拦截')).toBeVisible()
  await page.getByRole('button', { name: '取 消' }).click()

  await page.getByRole('tab', { name: /LEC/ }).click()
  await expect(page.getByText('126.00')).toBeVisible()

  await page.getByRole('tab', { name: /TNT/ }).click()
  await expect(page.getByText('881.86 kg')).toBeVisible()

  await page.getByRole('tab', { name: /SCL/ }).click()
  await expect(page.getByText('合规率：100%')).toBeVisible()

  // 2. Vision Workbench
  await page.goto('/ehs-p2/workbench')
  await expect(page.getByText('智能视觉监控与')).toBeVisible()
  await expect(page.getByText('AL-501')).toBeVisible()

  // 3. Edge Node Management & Polygon ROI Canvas
  await page.goto('/ehs-p2/edge')
  await expect(page.getByText('危化罐区边缘盒子 #01')).toBeVisible()
  const canvas = page.locator('canvas.roi-canvas')
  await expect(canvas).toBeVisible()
  await canvas.click({ position: { x: 100, y: 100 } })
  await expect(page.getByText('4 个顶点')).toBeVisible()

  // 4. Knowledge Base
  await page.goto('/ehs-p2/kb')
  await expect(page.getByText('《中华人民共和国安全生产法》').first()).toBeVisible()
  await expect(page.getByText('第四十五条').first()).toBeVisible()

  // 5. AI Plugin Center
  await page.goto('/ehs-p2/plugins')
  await expect(page.getByText('GliHub 3.0 七层开源 AI 模型选装中心')).toBeVisible()
  await expect(page.getByText('YOLO26-End2End').first()).toBeVisible()
})
