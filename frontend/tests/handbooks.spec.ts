import { expect, test, type Page } from '@playwright/test'

const student = {
  id: '3',
  username: 's003',
  name: '手册学生',
  role: 'STUDENT',
  active: true,
  mustChangePassword: false,
  major: '计算机科学与技术',
  teacherId: '2',
  teacherName: '导师',
}
const longName = '合订手册与任务书开题报告'.repeat(7) + '.docx'
const result = {
  schemaVersion: '1.0',
  rulesetVersion: 'handbook-2026-12-v1',
  overall: 'HAS_ISSUES',
  problemCount: 1,
  reviewCount: 1,
  materials: [
    {
      type: 'TASK_ASSIGNMENT',
      name: '任务书',
      recognition: 'FOUND',
      coverage: 'CHECKED',
      problemCount: 1,
      issues: [
        {
          ruleCode: 'TASK-TITLE',
          ruleName: '论文题目',
          status: 'FAIL',
          message: '论文题目与要求不一致',
          location: '任务书题目栏',
        },
      ],
    },
    {
      type: 'PROPOSAL',
      name: '开题报告',
      recognition: 'FOUND',
      coverage: 'CHECKED',
      problemCount: 0,
      issues: [
        {
          ruleCode: 'PROPOSAL-RECOGNITION',
          ruleName: '材料识别',
          status: 'REVIEW',
          message: '检测到多个开题报告候选，无法确定检查区域。'.repeat(5),
          location: '开题报告标题候选区域',
        },
      ],
    },
  ],
}
const inspection = {
  id: 'h1',
  studentId: '3',
  originalFilename: longName,
  fileSize: 1024,
  sha256: 'a'.repeat(64),
  status: 'SUCCESS',
  canDownloadOriginal: true,
  canDownloadMarked: true,
  createdAt: '2026-12-02T02:00:00Z',
  startedAt: null,
  completedAt: '2026-12-02T02:01:00Z',
  errorCode: null,
  errorMessage: null,
  result,
}

async function installApi(
  page: Page,
  options: {
    role?: string
    upload?: boolean
    failed?: boolean
    forbidden?: boolean
    canDownloadMarked?: boolean
  } = {},
) {
  let details = 0
  let uploads = 0
  let markedDownloads = 0
  const unknown: string[] = []
  await page.route(
    (url) => url.pathname.startsWith('/api/'),
    async (route) => {
      const request = route.request()
      const url = new URL(request.url())
      const path = url.pathname
      const respond = (data: unknown) =>
        route.fulfill({
          contentType: 'application/json',
          body: JSON.stringify({ data, error: null }),
        })
      if (path === '/api/auth/me')
        return respond(
          options.role === 'TEACHER'
            ? { ...student, id: '2', name: '导师', role: 'TEACHER' }
            : student,
        )
      if (path === '/api/auth/csrf') return respond({ token: 'csrf', headerName: 'X-CSRF-TOKEN' })
      if (path === '/api/handbook-inspections' && request.method() === 'POST') {
        uploads++
        expect(request.headers()['content-type']).toContain('multipart/form-data')
        return respond({
          ...inspection,
          status: 'PENDING',
          canDownloadMarked: false,
          result: null,
          completedAt: null,
        })
      }
      if (path === '/api/handbook-inspections')
        return respond({
          items: options.upload && uploads === 0 ? [] : [inspection],
          total: options.upload && uploads === 0 ? 0 : 1,
          page: 1,
          size: 20,
        })
      if (path === '/api/handbook-inspections/h1') {
        details++
        if (options.forbidden)
          return route.fulfill({
            status: 403,
            contentType: 'application/json',
            body: JSON.stringify({
              data: null,
              error: { code: 'FORBIDDEN', message: '无权查看该手册' },
            }),
          })
        if (options.failed)
          return respond({
            ...inspection,
            status: 'FAILED',
            canDownloadMarked: false,
            result: null,
            errorMessage: '文件结构无法解析，请重新上传手册。',
          })
        return respond(
          options.upload && details === 1
            ? {
                ...inspection,
                status: 'PROCESSING',
                canDownloadMarked: false,
                result: null,
                completedAt: null,
              }
            : {
                ...inspection,
                canDownloadMarked: options.canDownloadMarked ?? inspection.canDownloadMarked,
              },
        )
      }
      if (path === '/api/handbook-inspections/h1/original')
        return route.fulfill({
          contentType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
          headers: { 'Content-Disposition': "attachment; filename*=UTF-8''handbook.docx" },
          body: 'original-docx-fixture',
        })
      if (path === '/api/handbook-inspections/h1/marked') {
        markedDownloads++
        return route.fulfill({
          contentType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
          headers: {
            'Content-Disposition':
              "attachment; filename*=UTF-8''handbook_%E6%89%B9%E6%B3%A8%E5%90%8E.docx",
          },
          body: 'marked-docx-fixture',
        })
      }
      if (path === '/api/teacher/students/3') return respond(student)
      if (path === '/api/teacher/students/3/submissions')
        return respond({ items: [], page: 1, size: 20, total: 0 })
      if (path === '/api/teacher/students/3/handbook-inspections')
        return respond({ items: [inspection], page: 1, size: 20, total: 1 })
      unknown.push(`${request.method()} ${path}`)
      return route.fulfill({
        status: 500,
        contentType: 'application/json',
        body: JSON.stringify({
          data: null,
          error: { code: 'UNEXPECTED_TEST_REQUEST', message: '未声明的测试请求' },
        }),
      })
    },
  )
  return {
    details: () => details,
    uploads: () => uploads,
    markedDownloads: () => markedDownloads,
    unknown,
  }
}

test('学生上传到两项结果，终态停止轮询，支持原稿下载和长内容窄屏', async ({ page }, testInfo) => {
  const errors: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => {
    if (message.type() === 'error') errors.push(message.text())
  })
  await page.clock.install()
  await page.setViewportSize({ width: 1440, height: 1000 })
  const api = await installApi(page, { upload: true })
  await page.goto('/student/handbooks')
  await expect(page.getByRole('heading', { name: '论文手册' })).toBeVisible()
  await page.screenshot({
    path: testInfo.outputPath('handbook-initial-desktop.png'),
    fullPage: true,
  })
  await page.getByLabel('选择合订手册').setInputFiles({
    name: longName,
    mimeType: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
    buffer: Buffer.from('docx-fixture'),
  })
  const submit = page.getByRole('button', { name: '检查手册' })
  await submit.focus()
  await page.keyboard.press('Enter')
  await expect(page.getByText('正在检查', { exact: true })).toBeVisible()
  await page.clock.fastForward(3100)
  await expect(page.getByRole('heading', { name: '发现 1 个错误' })).toBeVisible()
  await expect(page.getByRole('article')).toHaveCount(0)
  await expect(page.getByText('论文题目与要求不一致')).toHaveCount(0)
  await expect(page.getByText('任务书题目栏')).toHaveCount(0)
  await expect(page.getByText(/无法确认|待核验|REVIEW/)).toHaveCount(0)
  const completedGets = api.details()
  await page.clock.fastForward(10000)
  expect(api.details()).toBe(completedGets)
  expect(api.uploads()).toBe(1)
  const pending = page.waitForEvent('download')
  await page.getByRole('button', { name: '下载原始手册' }).click()
  expect((await pending).suggestedFilename()).toBe('handbook.docx')
  await page.screenshot({
    path: testInfo.outputPath('handbook-results-desktop.png'),
    fullPage: true,
  })
  await page.setViewportSize({ width: 375, height: 812 })
  await expect
    .poll(() => page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
    .toBeLessThanOrEqual(0)
  await page.screenshot({
    path: testInfo.outputPath('handbook-results-mobile.png'),
    fullPage: true,
  })
  await page.setViewportSize({ width: 1440, height: 1000 })
  await page.evaluate(() => {
    document.documentElement.style.zoom = '2'
  })
  await expect
    .poll(() => page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth))
    .toBeLessThanOrEqual(0)
  const refreshLines = await page
    .getByRole('button', { name: '刷新手册状态' })
    .evaluate((button) => {
      const walker = document.createTreeWalker(button, NodeFilter.SHOW_TEXT)
      const lineTops = new Set<number>()
      while (walker.nextNode()) {
        if (!walker.currentNode.textContent?.trim()) continue
        const range = document.createRange()
        range.selectNodeContents(walker.currentNode)
        for (const rect of range.getClientRects()) lineTops.add(Math.round(rect.top))
      }
      return lineTops.size
    })
  expect(refreshLines).toBe(1)
  await expect(page.getByRole('button', { name: '下载原始手册' })).toBeVisible()
  await page.screenshot({
    path: testInfo.outputPath('handbook-results-css-zoom-200.png'),
    fullPage: true,
  })
  expect(api.unknown).toEqual([])
  expect(errors).toEqual([])
})

test('教师通过学生详情查看两项结果，无上传入口', async ({ page }, testInfo) => {
  const api = await installApi(page, { role: 'TEACHER' })
  await page.goto('/teacher/students/3')
  const history = page.getByRole('region', { name: '手册检查记录', exact: true })
  await expect(history.getByText(longName)).toBeVisible()
  await history.getByRole('link', { name: `查看手册 ${longName}` }).click()
  await expect(page.getByRole('heading', { name: '发现 1 个错误' })).toBeVisible()
  await expect(page.getByRole('link', { name: '返回手册记录' })).toHaveAttribute(
    'href',
    '/teacher/students/3',
  )
  await expect(page.getByLabel('选择合订手册')).toHaveCount(0)
  await page.screenshot({
    path: testInfo.outputPath('handbook-teacher-results.png'),
    fullPage: true,
  })
  expect(api.unknown).toEqual([])
})

test('成功记录详情可下载批注后的手册并使用服务端文件名', async ({ page }) => {
  const api = await installApi(page)
  await page.goto('/handbooks/h1')
  await expect(page.getByRole('heading', { name: '手册检查详情' })).toBeVisible()
  const download = page.waitForEvent('download')
  await page.getByRole('button', { name: '下载批注后的手册' }).click()
  expect((await download).suggestedFilename()).toBe('handbook_批注后.docx')
  expect(api.markedDownloads()).toBe(1)
  expect(api.unknown).toEqual([])
})

test('成功记录 canDownloadMarked 为 false 时隐藏批注后手册下载', async ({ page }) => {
  await installApi(page, { canDownloadMarked: false })
  await page.goto('/handbooks/h1')
  await expect(page.getByRole('heading', { name: '手册检查详情' })).toBeVisible()
  await expect(page.getByRole('button', { name: '下载原始手册' })).toBeVisible()
  await expect(page.getByRole('button', { name: '下载批注后的手册' })).toHaveCount(0)
})

test('技术失败可以重新上传且保留原稿，403不展示详情', async ({ page }) => {
  await installApi(page, { failed: true })
  await page.goto('/handbooks/h1')
  await expect(page.getByText('文件结构无法解析，请重新上传手册。')).toBeVisible()
  await expect(page.getByRole('link', { name: '重新上传手册' })).toBeVisible()
  await expect(page.getByRole('button', { name: '下载原始手册' })).toBeVisible()
  await expect(page.getByRole('button', { name: '下载批注后的手册' })).toHaveCount(0)
  await expect(page.getByRole('article')).toHaveCount(0)
  const denied = await page.context().newPage()
  await installApi(denied, { forbidden: true })
  await denied.goto('/handbooks/h1')
  await expect(denied.getByText('无权查看该手册')).toBeVisible()
  await expect(denied.getByText(longName)).toHaveCount(0)
  await expect(denied.getByRole('button', { name: '下载原始手册' })).toHaveCount(0)
})
