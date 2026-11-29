import { expect, test } from '@playwright/test'

const rules = [
  { ruleId: 'BODY-FONT', description: '正文字体', count: 320, affectedStudents: 2 },
  { ruleId: 'PAGE-01', description: '页边距', count: 232, affectedStudents: 2 },
  { ruleId: 'BODY-SIZE', description: '正文字号', count: 210, affectedStudents: 2 },
  { ruleId: 'BODY-INDENT', description: '正文首行缩进', count: 196, affectedStudents: 3 },
  { ruleId: 'REF-04', description: '参考文献著录格式', count: 90, affectedStudents: 2 },
  { ruleId: 'FIG-03', description: '图号与图题格式', count: 59, affectedStudents: 3 },
  { ruleId: 'TOC-ENTRY-FONT', description: '目录条目字体', count: 58, affectedStudents: 2 },
  { ruleId: 'PAGE-04', description: '页码范围与连续性', count: 51, affectedStudents: 3 },
  { ruleId: 'HEADING-FONT', description: '标题字体', count: 42, affectedStudents: 3 },
  { ruleId: 'HEADING-SIZE', description: '标题字号', count: 36, affectedStudents: 2 },
]
const counts = [
  [160, 116, 105, 91, 45, 20, 29, 20, 15, 18],
  [160, 116, 105, 91, 45, 20, 29, 20, 15, 18],
  [0, 0, 0, 14, 0, 19, 0, 11, 12, 0],
  [0, 0, 0, 0, 0, 0, 0, 0, 0, 0],
]
const students = ['李四', '赵六', '肖瑶', '谢才智'].map((name, index) => ({
  studentId: String(index + 20),
  name,
  counts: Object.fromEntries(
    rules.map((rule, ruleIndex) => [rule.ruleId, counts[index][ruleIndex]]),
  ),
}))
// Different orders expose accidental array-index joins between the two charts.
const heatmapRules = [3, 0, 2, 1, 5, 4, 7, 6].map((index) => rules[index])

test('教师统计细则名称无重复且榜单热力图按规则编号对应', async ({ page }, testInfo) => {
  const errors: string[] = []
  let insightRequests = 0
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => {
    if (message.type() === 'error') errors.push(message.text())
  })
  await page.route('**/api/**', async (route) => {
    const path = new URL(route.request().url()).pathname
    if (!path.startsWith('/api/')) {
      await route.continue()
      return
    }
    let data: unknown
    if (path === '/api/auth/me')
      data = {
        id: '10',
        username: 'teacher01',
        name: '教师甲',
        role: 'TEACHER',
        collegeCode: 'INFORMATION_ENGINEERING',
        collegeName: '信息科学与工程学院',
        major: null,
        grade: null,
        teacherId: null,
        teacherName: null,
        active: true,
        mustChangePassword: false,
      }
    else if (path === '/api/teacher/statistics')
      data = {
        totalStudents: 4,
        activeStudents: 4,
        submittedStudents: 4,
        notSubmittedStudents: 0,
        studentsWithSuccessfulReview: 4,
        successfulSubmissions: 4,
        pendingSubmissions: 0,
        processingSubmissions: 0,
        failedSubmissions: 0,
        latestSuccessfulProblemCount: 1294,
      }
    else if (path === '/api/teacher/statistics/insights') {
      insightRequests++
      data = {
        coverage: { eligibleReviews: 4, indexedReviews: 4 },
        topRules: rules,
        problemDistribution: [
          { label: '0', students: 1 },
          { label: '>10', students: 3 },
        ],
        dailySubmissions: [{ date: '2026-11-29', count: 4 }],
        heatmap: { rules: heatmapRules, students },
        students: { items: [], total: 4, page: 1, size: 20 },
      }
    } else throw new Error('Unexpected statistics request: ' + path)
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ data, error: null, requestId: 'rule-label-browser-fixture' }),
    })
  })
  await page.setViewportSize({ width: 1440, height: 1000 })
  await page.goto('/teacher/statistics')
  await expect(page).toHaveURL(/\/teacher\/statistics$/)
  await expect(page.getByRole('heading', { name: '指导统计' })).toBeVisible()
  const ranking = page.getByRole('table', { name: '问题数与触达人数', exact: true })
  for (const rule of rules) {
    const row = ranking
      .getByRole('row')
      .filter({ has: page.getByRole('rowheader', { name: rule.description, exact: true }) })
    await expect(row).toHaveCount(1)
    await expect(row.getByRole('cell', { name: String(rule.count), exact: true })).toBeVisible()
    await expect(
      row.getByRole('cell', { name: rule.affectedStudents + '人', exact: true }),
    ).toBeVisible()
  }
  const heatmap = page
    .locator('.ant-card')
    .filter({ has: page.getByText('学生与规则问题热力图', { exact: true }) })
    .getByRole('table')
  await expect(heatmap.getByRole('columnheader')).toHaveCount(heatmapRules.length + 1)
  for (const [index, rule] of heatmapRules.entries()) {
    await expect(heatmap.getByRole('columnheader').nth(index + 1)).toHaveText(rule.description)
    for (const student of students) {
      const row = heatmap
        .getByRole('row')
        .filter({ has: page.getByRole('rowheader', { name: student.name, exact: true }) })
      await expect(row.getByRole('cell').nth(index)).toHaveText(String(student.counts[rule.ruleId]))
    }
  }
  await expect(page.getByText('正文段落字体、字号、首行缩进和行距', { exact: true })).toHaveCount(0)
  const initialRequests = insightRequests
  await page.getByRole('combobox', { name: '统计时间范围', exact: true }).click()
  await page.getByText('全部时间', { exact: true }).click()
  await expect.poll(() => insightRequests).toBeGreaterThan(initialRequests)
  await expect(ranking.getByRole('rowheader', { name: '正文字体', exact: true })).toHaveCount(1)
  for (const width of [1440, 375]) {
    await page.setViewportSize({ width, height: 1000 })
    await expect
      .poll(() => page.evaluate(() => document.documentElement.scrollWidth))
      .toBeLessThanOrEqual(width)
    await ranking.screenshot({
      path: testInfo.outputPath('distinct-rule-ranking-' + width + '.png'),
      animations: 'disabled',
    })
    await heatmap.screenshot({
      path: testInfo.outputPath('distinct-rule-heatmap-' + width + '.png'),
      animations: 'disabled',
    })
  }
  expect(errors).toEqual([])
})
