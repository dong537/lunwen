import { expect, test } from '@playwright/test'
import type { Submission, User } from '../src/shared/api/contracts'

const student: User = {
  id: '3',
  username: '22000003',
  name: '学生甲',
  role: 'STUDENT',
  major: '计算机科学与技术',
  grade: 2022,
  teacherId: '2',
  teacherName: '导师',
  collegeCode: 'INFORMATION_ENGINEERING',
  collegeName: '信息科学与工程学院',
  active: true,
  mustChangePassword: false,
}

const submission: Submission = {
  id: 'flow-1',
  studentId: student.id,
  submissionNumber: 1,
  originalFilename: '论文格式检查与修改记录.docx',
  fileSize: 1024,
  status: 'SUCCESS',
  problemCount: 2,
  byScope: { 正文: 2 },
  errorMessage: null,
  createdAt: '2026-12-11T02:00:00Z',
  startedAt: '2026-12-11T02:00:01Z',
  finishedAt: '2026-12-11T02:01:00Z',
  canDownloadOriginal: true,
  canDownloadMarked: true,
  canDownloadReport: true,
}

const viewports = [
  { width: 320, height: 740 },
  { width: 375, height: 812 },
  { width: 768, height: 1024 },
  { width: 1024, height: 768 },
  { width: 1360, height: 900 },
  { width: 1361, height: 900 },
  { width: 1361, height: 1080 },
  { width: 1440, height: 900 },
  { width: 1440, height: 540 },
  // 缩窄布局视口并放大根字号；原生浏览器页面缩放另行验证。
  { width: 720, height: 450, zoom: 2 },
]

for (const viewport of viewports) {
  for (const path of ['/student/submissions', '/submissions/flow-1']) {
    test(`流程说明在${viewport.width}x${viewport.height}${viewport.zoom ? '、文字200%' : ''}可读且可到达：${path}`, async ({
      page,
    }, testInfo) => {
      await page.setViewportSize(viewport)
      const errors: string[] = []
      const unexpected: string[] = []
      page.on('pageerror', (error) => errors.push(error.message))
      page.on('console', (message) => {
        if (message.type() === 'error') errors.push(message.text())
      })
      const origin = new URL(testInfo.project.use.baseURL!).origin
      await page.route(
        (url) => url.origin === origin && url.pathname.startsWith('/api/'),
        async (route) => {
          const pathname = new URL(route.request().url()).pathname
          let data: unknown
          if (pathname === '/api/auth/me') data = student
          else if (pathname === '/api/submissions/transfer-mode') data = { mode: 'proxy' }
          else if (pathname === '/api/submissions')
            data = { items: [submission], total: 1, page: 1, size: 10 }
          else if (pathname === '/api/submissions/flow-1') data = submission
          else {
            unexpected.push(pathname)
            await route.fulfill({ status: 501, body: 'Unexpected test API request' })
            return
          }
          await route.fulfill({
            contentType: 'application/json',
            body: JSON.stringify({ data, error: null, requestId: 'flow-browser-fixture' }),
          })
        },
      )

      await page.goto(path)
      // 等待真实页面收到fixture，避免依赖窄屏下会被压缩的当前版本文件行。
      await expect(
        page.getByText(submission.originalFilename, { exact: true }).first(),
      ).toBeAttached()
      if (viewport.zoom) {
        await page.evaluate(() => {
          document.documentElement.style.fontSize = '200%'
        })
      }
      const flow = page.getByRole('group', { name: '论文提交流程' })
      await flow.scrollIntoViewIfNeeded()
      await expect(flow).toBeInViewport()
      const layout = await flow.evaluate((element) => {
        const flowBounds = element.getBoundingClientRect()
        return {
          viewportWidth: window.innerWidth,
          documentWidth: document.documentElement.scrollWidth,
          text: Array.from(element.querySelectorAll('strong, .mp-flow-lead > span, b, i')).map(
            (node) => {
              const bounds = node.getBoundingClientRect()
              const step = node.closest('.mp-step')
              const container = (step ?? element).getBoundingClientRect()
              const icon = step?.querySelector('.mp-step-icon')?.getBoundingClientRect()
              return {
                text: node.textContent,
                fontSize: parseFloat(getComputedStyle(node).fontSize),
                isTitle: node.matches('strong, b'),
                fits: bounds.left >= flowBounds.left && bounds.right <= flowBounds.right,
                fitsStep:
                  bounds.left >= container.left &&
                  bounds.right <= container.right &&
                  bounds.top >= container.top &&
                  bounds.bottom <= container.bottom &&
                  (!icon || bounds.left >= icon.right),
                unclipped: node.scrollWidth <= node.clientWidth + 1,
              }
            },
          ),
          steps: Array.from(element.querySelectorAll('.mp-step')).map((node) => {
            const bounds = node.getBoundingClientRect()
            return { x: bounds.x, y: bounds.y, right: bounds.right, bottom: bounds.bottom }
          }),
          iconSizes: Array.from(element.querySelectorAll('.mp-step-icon')).map(
            (node) => node.getBoundingClientRect().width,
          ),
        }
      })
      await testInfo.attach('flow-layout.json', {
        body: JSON.stringify(layout, null, 2),
        contentType: 'application/json',
      })
      await page.screenshot({ path: testInfo.outputPath('flow.png') })
      expect.soft(layout.text).toHaveLength(10)
      for (const text of layout.text) {
        expect.soft(text.fontSize, text.text ?? '').toBeGreaterThanOrEqual(text.isTitle ? 14 : 12)
        expect.soft(text.fits, text.text ?? '').toBe(true)
        expect.soft(text.fitsStep, text.text ?? '').toBe(true)
        expect.soft(text.unclipped, text.text ?? '').toBe(true)
      }
      for (const size of layout.iconSizes) expect.soft(size).toBeGreaterThanOrEqual(28)
      for (let i = 0; i < layout.steps.length; i++) {
        for (const other of layout.steps.slice(i + 1)) {
          const step = layout.steps[i]
          expect
            .soft(
              step.right <= other.x + 1 ||
                other.right <= step.x + 1 ||
                step.bottom <= other.y + 1 ||
                other.bottom <= step.y + 1,
            )
            .toBe(true)
        }
      }
      expect.soft(layout.documentWidth).toBeLessThanOrEqual(layout.viewportWidth)
      await flow.getByText('直到格式通过', { exact: true }).scrollIntoViewIfNeeded()
      await expect(flow.getByText('直到格式通过', { exact: true })).toBeInViewport()
      expect(unexpected).toEqual([])
      expect(errors).toEqual([])
    })
  }
}
