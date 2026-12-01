import { expect, test, type Locator, type Page } from '@playwright/test'
import type { User } from '../src/shared/api/contracts'

const requestId = 'admin-role-promotion-fixture'
const collegeCode = 'EDUCATION_ARTS'
const collegeName = '教育与艺术学院'
const changedCollegeCode = 'INFORMATION_ENGINEERING'
const changedCollegeName = '信息科学与工程学院'
const catalogColleges = [
  { code: collegeCode, name: collegeName },
  { code: changedCollegeCode, name: changedCollegeName },
]
const promotionPath = '/api/admin/users/70/college-admin'

const schoolAdmin: User = {
  id: '1',
  username: 'admin',
  name: '校级管理员',
  role: 'ADMIN',
  major: null,
  grade: null,
  teacherId: null,
  teacherName: null,
  collegeCode: null,
  collegeName: null,
  active: true,
  mustChangePassword: false,
}

const existingTeacher: User = {
  ...schoolAdmin,
  id: '70',
  username: '007004',
  name: '孙老师',
  role: 'TEACHER',
  major: '音乐学',
  collegeCode,
  collegeName,
}

function envelope(data: unknown) {
  return { data, error: null, requestId }
}

async function selectOption(page: Page, control: Locator, label: string) {
  await control.click()
  const dropdown = page.locator('.ant-select-dropdown:visible')
  await expect(dropdown).toHaveCount(1)
  const options = dropdown.locator('.ant-select-item-option')
  const targetOption = options.filter({ hasText: label })
  await expect(targetOption).toHaveCount(1)
  await expect(targetOption).toBeVisible()
  await expect(targetOption).toHaveText(label)
  const activeOption = dropdown.locator('.ant-select-item-option-active')
  await expect(activeOption).toHaveCount(1)
  await expect(activeOption).toBeVisible()
  const activeText = (await activeOption.innerText()).trim()
  const optionTexts = (await options.allTextContents()).map((text) => text.trim())
  const targetIndex = optionTexts.findIndex((text) => text === label)
  const activeIndex = optionTexts.findIndex((text) => text === activeText)
  expect(targetIndex).toBeGreaterThanOrEqual(0)
  expect(activeIndex).toBeGreaterThanOrEqual(0)

  const direction = targetIndex > activeIndex ? 'ArrowDown' : 'ArrowUp'
  for (let index = 0; index < Math.abs(targetIndex - activeIndex); index += 1) {
    await control.press(direction)
  }
  await expect(activeOption).toHaveText(label)
  await control.press('Enter')
  await expect(control).toHaveAttribute('aria-expanded', 'false')
  const select = control.locator(
    'xpath=ancestor::*[contains(concat(" ", normalize-space(@class), " "), " ant-select ")][1]',
  )
  await expect(select.locator('.ant-select-content')).toHaveText(label)
  await expect(dropdown).toBeHidden()
}

async function installFixture(
  page: Page,
  options: { currentUser?: User; rejectFirstPromotion?: boolean } = {},
) {
  const currentUser = options.currentUser ?? schoolAdmin
  const accounts: User[] = [
    { ...existingTeacher },
    {
      ...existingTeacher,
      id: '71',
      username: '007005',
      name: '停用老师',
      active: false,
    },
    {
      ...existingTeacher,
      id: '72',
      username: '007006',
      name: '未归属老师',
      collegeCode: null,
      collegeName: null,
    },
    {
      ...schoolAdmin,
      id: '80',
      username: '23000001',
      name: '学生甲',
      role: 'STUDENT',
      major: '音乐学',
      grade: 2023,
      teacherId: existingTeacher.id,
      teacherName: existingTeacher.name,
      collegeCode,
      collegeName,
    },
  ]
  const creations: unknown[] = []
  const promotions: { path: string; body: string | null; csrf: string | undefined }[] = []
  const writes: string[] = []
  const listRequests: { role: string | null; q: string; college: string; page: number }[] = []
  const unexpected: string[] = []
  const runtimeErrors: string[] = []
  const expectedConflictUrls = new Set<string>()
  const expectedUnavailableUrls = new Set<string>()
  page.on('pageerror', (error) => runtimeErrors.push(error.message))
  page.on('console', (message) => {
    if (message.type() !== 'error') return
    if (
      (expectedConflictUrls.has(message.location().url) &&
        /^Failed to load resource: the server responded with a status of 409 \((?:Conflict)?\)$/.test(
          message.text(),
        )) ||
      (expectedUnavailableUrls.has(message.location().url) &&
        /^Failed to load resource: the server responded with a status of 503 \((?:Service Unavailable)?\)$/.test(
          message.text(),
        ))
    )
      return
    runtimeErrors.push(message.text())
  })
  await page.route('**/api/**', async (route) => {
    const request = route.request()
    const url = new URL(request.url())
    const path = url.pathname
    const method = request.method()
    if (!path.startsWith('/api/')) {
      await route.continue()
      return
    }
    if (method !== 'GET') writes.push(method + ' ' + path)
    let data: unknown
    if (path === '/api/auth/me') data = currentUser
    else if (path === '/api/auth/csrf') data = { token: requestId, headerName: 'X-CSRF-TOKEN' }
    else if (path === '/api/admin/catalog')
      data = {
        schoolName: '山东石油化工学院',
        colleges: catalogColleges,
      }
    else if (path === '/api/admin/users' && method === 'GET') {
      const role = url.searchParams.get('role')
      const q = url.searchParams.get('q') ?? ''
      const college = url.searchParams.get('collegeCode') ?? ''
      const pageNumber = Number(url.searchParams.get('page') ?? '1')
      const size = Number(url.searchParams.get('size') ?? '10')
      listRequests.push({ role, q, college, page: pageNumber })
      const selected = accounts.filter(
        (user) =>
          (!role || user.role === role) &&
          (!q || user.username.includes(q) || user.name.includes(q)) &&
          (!college || user.collegeCode === college),
      )
      data = {
        items: selected.slice((pageNumber - 1) * size, pageNumber * size),
        total: selected.length,
        page: pageNumber,
        size,
      }
    } else if (path === '/api/admin/majors' && method === 'GET')
      data = [{ id: '301', collegeCode, name: '音乐学', active: true }]
    else if (path === '/api/admin/teachers' && method === 'GET') {
      const teachers = accounts.filter(
        (user) => user.role === 'TEACHER' && user.active && user.collegeCode === collegeCode,
      )
      data = { items: teachers, total: teachers.length, page: 1, size: 50 }
    } else if (path === '/api/admin/users' && method === 'POST') {
      const input = request.postDataJSON() as {
        username: string
        name: string
        role: User['role']
        collegeCode: string
      }
      creations.push(input)
      if (accounts.some((user) => user.username === input.username)) {
        expectedConflictUrls.add(request.url())
        await route.fulfill({
          status: 409,
          contentType: 'application/json',
          body: JSON.stringify({
            data: null,
            error: {
              code: 'TEACHER_ACCOUNT_EXISTS',
              message: '该工号已是教师账号，请在教师列表中将已有账号设为学院管理员。',
            },
            requestId,
          }),
        })
        return
      }
      const created: User = {
        ...schoolAdmin,
        ...input,
        id: '90',
        collegeName:
          catalogColleges.find((college) => college.code === input.collegeCode)?.name ?? null,
      }
      accounts.push(created)
      data = created
    } else if (path === promotionPath && method === 'POST') {
      promotions.push({
        path,
        body: request.postData(),
        csrf: request.headers()['x-csrf-token'],
      })
      const input = request.postDataJSON() as { expectedCollegeCode: string }
      if (options.rejectFirstPromotion && promotions.length === 1) {
        expectedUnavailableUrls.add(request.url())
        await route.fulfill({
          status: 503,
          contentType: 'application/json',
          body: JSON.stringify({
            data: null,
            error: { code: 'TEMPORARY_UNAVAILABLE', message: '服务暂不可用，请重试。' },
            requestId,
          }),
        })
        return
      }
      if (input.expectedCollegeCode !== accounts[0].collegeCode) {
        expectedConflictUrls.add(request.url())
        await route.fulfill({
          status: 409,
          contentType: 'application/json',
          body: JSON.stringify({
            data: null,
            error: { code: 'ACCOUNT_CHANGED', message: '账号状态已变化，请核对后重试。' },
            requestId,
          }),
        })
        return
      }
      accounts[0] = {
        ...accounts[0],
        role: 'ADMIN',
        major: null,
        collegeName:
          catalogColleges.find((college) => college.code === accounts[0].collegeCode)?.name ?? null,
      }
      data = accounts[0]
    } else {
      unexpected.push(method + ' ' + path)
      await route.fulfill({
        status: 404,
        contentType: 'application/json',
        body: JSON.stringify({
          data: null,
          error: { code: 'NOT_FOUND', message: '测试接口不存在' },
          requestId,
        }),
      })
      return
    }
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify(envelope(data)),
    })
  })
  return {
    accounts,
    creations,
    promotions,
    writes,
    listRequests,
    unexpected,
    runtimeErrors,
    expectedUnavailableUrls,
  }
}

async function expectNoPageOverflow(page: Page) {
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(
    true,
  )
}

async function expectPromotionConfirmation(dialog: Locator, expectedCollegeName = collegeName) {
  await expect(dialog).toBeVisible()
  await expect(dialog).toContainText('孙老师')
  await expect(dialog).toContainText('007004')
  await expect(dialog).toContainText(expectedCollegeName)
  await expect(dialog).toContainText('原密码')
  await expect(dialog).toContainText('指导学生关系')
  await expect(dialog).toContainText(/清空.*专业|专业.*清空/)
}

async function openTeacherPromotion(page: Page) {
  await page.goto('/admin/users')
  await expect(page).toHaveTitle(/账号管理/)
  await page.getByRole('tab', { name: '教师', exact: true }).click()
  await expect(page.getByRole('columnheader', { name: '专业', exact: true })).toHaveCount(0)
  const row = page.getByRole('row', { name: /007004/ })
  await expect(row).toContainText('孙老师')
  await expect(row).toHaveAttribute('data-row-key', '70')
  const button = row.getByRole('button', { name: '将孙老师设为学院管理员', exact: true })
  await button.click()
  const dialog = page.getByRole('dialog', { name: '设为学院管理员', exact: true })
  await expectPromotionConfirmation(dialog)
  return { row, button, dialog }
}

test.afterEach(async ({ page }, testInfo) => {
  await page.screenshot({
    path: testInfo.outputPath('role-promotion-final.png'),
    animations: 'disabled',
  })
})

for (const width of [1440, 375]) {
  test(`已有教师撞号后定位原账号，取消不写入，确认保留身份与指导关系（${width}px）`, async ({
    page,
  }, testInfo) => {
    await page.setViewportSize({ width, height: 900 })
    const fixture = await installFixture(page)
    await page.goto('/admin/users')
    await expect(page).toHaveTitle(/账号管理/)
    await expect(page.getByRole('columnheader', { name: '专业', exact: true })).toBeVisible()
    await selectOption(page, page.getByLabel('按学院筛选'), '信息科学与工程学院')
    await page.getByPlaceholder('按账号或姓名搜索').fill('无关账号')
    await page.getByPlaceholder('按账号或姓名搜索').press('Enter')
    await page.getByRole('tab', { name: '学院管理员', exact: true }).click()
    await page.getByRole('button', { name: /新建学院管理员$/ }).click()
    const createDialog = page.getByRole('dialog', { name: '新建学院管理员账号', exact: true })
    await createDialog.getByLabel('工号', { exact: true }).fill('007004')
    await createDialog.getByLabel('姓名', { exact: true }).fill('孙老师')
    await selectOption(page, createDialog.getByLabel('学院', { exact: true }), collegeName)
    await createDialog.getByRole('button', { name: '保存', exact: true }).click()
    await expect(createDialog.getByRole('alert')).toContainText('该工号已是教师账号')
    await expect(
      createDialog.getByRole('button', { name: '查看已有教师', exact: true }),
    ).toBeVisible()
    await expectNoPageOverflow(page)
    await page.screenshot({
      path: testInfo.outputPath('existing-teacher-conflict.png'),
      animations: 'disabled',
    })
    await createDialog.getByRole('button', { name: '查看已有教师', exact: true }).click()
    await expect(createDialog).toHaveCount(0)
    await expect(page.getByRole('tab', { name: '教师', exact: true })).toHaveAttribute(
      'aria-selected',
      'true',
    )
    await expect(page.getByPlaceholder('按账号或姓名搜索')).toHaveValue('007004')
    await expect(page.getByRole('columnheader', { name: '专业', exact: true })).toHaveCount(0)
    const teacherRow = page.getByRole('row', { name: /007004/ })
    await expect(teacherRow).toContainText('孙老师')
    await expect(teacherRow).toHaveAttribute('data-row-key', '70')
    expect(fixture.listRequests).toContainEqual({
      role: 'TEACHER',
      q: '007004',
      college: '',
      page: 1,
    })
    const promote = teacherRow.getByRole('button', { name: '将孙老师设为学院管理员', exact: true })
    await promote.click()
    const confirmation = page.getByRole('dialog', { name: '设为学院管理员', exact: true })
    await expectPromotionConfirmation(confirmation)
    await expectNoPageOverflow(page)
    await page.screenshot({
      path: testInfo.outputPath('promotion-confirmation.png'),
      animations: 'disabled',
    })
    const writesBeforeCancel = [...fixture.writes]
    await confirmation.getByRole('button', { name: '取消', exact: true }).click()
    await expect(confirmation).toBeHidden()
    await expect(promote).toBeFocused()
    expect(fixture.writes).toEqual(writesBeforeCancel)
    expect(fixture.promotions).toEqual([])
    await expect(teacherRow).toBeVisible()
    await promote.click()
    await expectPromotionConfirmation(confirmation)
    await confirmation.getByRole('button', { name: '确认设置', exact: true }).click()
    await expect(confirmation).toBeHidden()
    await expect(page.getByRole('tab', { name: '学院管理员', exact: true })).toHaveAttribute(
      'aria-selected',
      'true',
    )
    const adminRow = page.getByRole('row', { name: /007004/ })
    await expect(adminRow).toHaveCount(1)
    await expect(adminRow).toHaveAttribute('data-row-key', '70')
    await expect(adminRow).toContainText('孙老师')
    await expect(adminRow).toContainText(collegeName)
    await expect(page.getByText(/原密码及指导学生关系已保留/)).toBeVisible()
    await expect(page.getByText(/已创建孙老师的账号|初始密码为 123456/)).toHaveCount(0)
    await expectNoPageOverflow(page)
    await page.screenshot({
      path: testInfo.outputPath('same-account-college-admin.png'),
      animations: 'disabled',
    })
    expect(fixture.creations).toEqual([
      { username: '007004', name: '孙老师', role: 'ADMIN', collegeCode },
    ])
    expect(fixture.promotions).toEqual([
      {
        path: promotionPath,
        body: JSON.stringify({ expectedCollegeCode: collegeCode }),
        csrf: requestId,
      },
    ])
    expect(fixture.accounts.filter((user) => user.username === '007004')).toEqual([
      { ...existingTeacher, role: 'ADMIN', major: null },
    ])
    await page.getByRole('tab', { name: '学生', exact: true }).click()
    await page.getByPlaceholder('按账号或姓名搜索').fill('')
    await page.getByPlaceholder('按账号或姓名搜索').press('Enter')
    await expect(page.getByRole('columnheader', { name: '专业', exact: true })).toBeVisible()
    await expect(page.getByRole('row', { name: /23000001/ })).toContainText('孙老师')
    expect(fixture.accounts.find((user) => user.id === '80')?.teacherId).toBe('70')
    expect(fixture.unexpected).toEqual([])
    expect(fixture.runtimeErrors).toEqual([])
  })
}

test('设置请求处理中禁止重复确认和关闭，完成后只转换一次原账号', async ({ page }, testInfo) => {
  const fixture = await installFixture(page)
  let promotionRequests = 0
  let releasePromotion!: () => void
  const promotionGate = new Promise<void>((resolve) => {
    releasePromotion = resolve
  })
  await page.route(
    (url) => url.pathname === promotionPath,
    async (route) => {
      if (route.request().method() !== 'POST') {
        await route.fallback()
        return
      }
      promotionRequests += 1
      await promotionGate
      await route.fallback()
    },
  )
  const { dialog } = await openTeacherPromotion(page)
  const confirm = dialog.getByRole('button', { name: '确认设置', exact: true })
  const cancel = dialog.getByRole('button', { name: '取消', exact: true })
  await expect(dialog.locator('.ant-modal-close')).toBeVisible()
  const promotionRequested = page.waitForRequest(
    (request) => request.method() === 'POST' && new URL(request.url()).pathname === promotionPath,
  )
  try {
    await confirm.click()
    await promotionRequested
    await expect(confirm).toBeDisabled()
    await expect(confirm).toHaveAttribute('aria-busy', 'true')
    await expect(cancel).toBeDisabled()
    await expect(dialog.locator('.ant-modal-close')).toHaveCount(0)
    await expectPromotionConfirmation(dialog)
    await page.keyboard.press('Enter')
    await page.keyboard.press('Enter')
    await page.keyboard.press('Escape')
    await expect(dialog).toBeVisible()
    await page.locator('.ant-modal-wrap:visible').click({ position: { x: 5, y: 5 } })
    await expectPromotionConfirmation(dialog)
    await expect(confirm).toBeDisabled()
    await expect(cancel).toBeDisabled()
    expect(promotionRequests).toBe(1)
    expect(fixture.promotions).toEqual([])
    expect(fixture.accounts[0]).toEqual(existingTeacher)
    await page.screenshot({
      path: testInfo.outputPath('promotion-pending.png'),
      animations: 'disabled',
    })
  } finally {
    releasePromotion()
  }
  await expect(dialog).toBeHidden()
  await expect(page.getByRole('tab', { name: '学院管理员', exact: true })).toHaveAttribute(
    'aria-selected',
    'true',
  )
  await expect(page.getByRole('row', { name: /007004/ })).toHaveAttribute('data-row-key', '70')
  await expect(page.getByText(/原密码及指导学生关系已保留/)).toBeVisible()
  expect(promotionRequests).toBe(1)
  expect(fixture.promotions).toEqual([
    {
      path: promotionPath,
      body: JSON.stringify({ expectedCollegeCode: collegeCode }),
      csrf: requestId,
    },
  ])
  expect(fixture.writes).toEqual(['POST ' + promotionPath])
  expect(fixture.accounts[0]).toEqual({ ...existingTeacher, role: 'ADMIN', major: null })
  expect(fixture.accounts.find((user) => user.id === '80')?.teacherId).toBe('70')
  expect(fixture.unexpected).toEqual([])
  expect(fixture.runtimeErrors).toEqual([])
})

test('设置失败保留原教师和确认内容，重试成功后显示同一学院管理员账号', async ({ page }) => {
  const fixture = await installFixture(page, { rejectFirstPromotion: true })
  const { row, dialog } = await openTeacherPromotion(page)
  await dialog.getByRole('button', { name: '确认设置', exact: true }).click()
  await expect(dialog.getByRole('alert')).toContainText('服务暂不可用，请重试。')
  await expectPromotionConfirmation(dialog)
  await expect(dialog.getByRole('button', { name: '确认设置', exact: true })).toHaveAttribute(
    'aria-busy',
    'false',
  )
  await expect(dialog.getByRole('button', { name: '确认设置', exact: true })).toBeEnabled()
  await expect(dialog.getByRole('button', { name: '刷新账号并重新确认', exact: true })).toHaveCount(
    0,
  )
  await expect(page.getByRole('tab', { name: '教师', exact: true })).toHaveAttribute(
    'aria-selected',
    'true',
  )
  await expect(row).toContainText('孙老师')
  await expect(page.getByText(/原密码及指导学生关系已保留/)).toHaveCount(0)
  expect(fixture.accounts[0]).toEqual(existingTeacher)
  expect(fixture.accounts.find((user) => user.id === '80')?.teacherId).toBe('70')
  await dialog.getByRole('button', { name: '确认设置', exact: true }).click()
  await expect(dialog).toBeHidden()
  await expect(page.getByRole('tab', { name: '学院管理员', exact: true })).toHaveAttribute(
    'aria-selected',
    'true',
  )
  await expect(page.getByRole('row', { name: /007004/ })).toContainText('孙老师')
  await expect(page.getByText(/原密码及指导学生关系已保留/)).toBeVisible()
  expect(fixture.accounts[0]).toEqual({ ...existingTeacher, role: 'ADMIN', major: null })
  expect(fixture.promotions).toEqual([
    {
      path: promotionPath,
      body: JSON.stringify({ expectedCollegeCode: collegeCode }),
      csrf: requestId,
    },
    {
      path: promotionPath,
      body: JSON.stringify({ expectedCollegeCode: collegeCode }),
      csrf: requestId,
    },
  ])
  expect(fixture.unexpected).toEqual([])
  expect(fixture.runtimeErrors).toEqual([])
})

test('教师学院变化后先刷新账号重新核对，再显式确认新学院并转换同一账号', async ({
  page,
}, testInfo) => {
  const fixture = await installFixture(page)
  const { row, dialog } = await openTeacherPromotion(page)
  fixture.accounts[0] = {
    ...fixture.accounts[0],
    collegeCode: changedCollegeCode,
    collegeName: changedCollegeName,
  }
  await dialog.getByRole('button', { name: '确认设置', exact: true }).click()
  await expect(dialog.getByRole('alert')).toContainText('账号状态已变化，请核对后重试。')
  await expectPromotionConfirmation(dialog)
  await expect(page.getByRole('tab', { name: '教师', exact: true })).toHaveAttribute(
    'aria-selected',
    'true',
  )
  await expect(row).toBeVisible()
  await expect(page.getByText(/原密码及指导学生关系已保留/)).toHaveCount(0)
  expect(fixture.accounts[0]).toEqual({
    ...existingTeacher,
    collegeCode: changedCollegeCode,
    collegeName: changedCollegeName,
  })
  expect(fixture.promotions).toEqual([
    {
      path: promotionPath,
      body: JSON.stringify({ expectedCollegeCode: collegeCode }),
      csrf: requestId,
    },
  ])
  await page.screenshot({
    path: testInfo.outputPath('changed-college-conflict.png'),
    animations: 'disabled',
  })
  const writesBeforeRefresh = [...fixture.writes]
  await dialog.getByRole('button', { name: '刷新账号并重新确认', exact: true }).click()
  await expect(dialog).toBeHidden()
  await expect(row).toContainText(changedCollegeName)
  await expect(row).toHaveAttribute('data-row-key', '70')
  expect(fixture.writes).toEqual(writesBeforeRefresh)
  expect(fixture.promotions).toHaveLength(1)
  await row.getByRole('button', { name: '将孙老师设为学院管理员', exact: true }).click()
  await expectPromotionConfirmation(dialog, changedCollegeName)
  await expect(dialog).not.toContainText(collegeName)
  await expect(dialog.getByRole('alert')).toHaveCount(0)
  expect(fixture.promotions).toHaveLength(1)
  await page.screenshot({
    path: testInfo.outputPath('changed-college-reconfirmation.png'),
    animations: 'disabled',
  })
  await dialog.getByRole('button', { name: '确认设置', exact: true }).click()
  await expect(dialog).toBeHidden()
  await expect(page.getByRole('tab', { name: '学院管理员', exact: true })).toHaveAttribute(
    'aria-selected',
    'true',
  )
  const adminRow = page.getByRole('row', { name: /007004/ })
  await expect(adminRow).toHaveAttribute('data-row-key', '70')
  await expect(adminRow).toContainText(changedCollegeName)
  await expect(page.getByText(/原密码及指导学生关系已保留/)).toBeVisible()
  expect(fixture.accounts[0]).toEqual({
    ...existingTeacher,
    role: 'ADMIN',
    major: null,
    collegeCode: changedCollegeCode,
    collegeName: changedCollegeName,
  })
  expect(fixture.accounts.find((user) => user.id === '80')?.teacherId).toBe('70')
  expect(fixture.promotions).toEqual([
    {
      path: promotionPath,
      body: JSON.stringify({ expectedCollegeCode: collegeCode }),
      csrf: requestId,
    },
    {
      path: promotionPath,
      body: JSON.stringify({ expectedCollegeCode: changedCollegeCode }),
      csrf: requestId,
    },
  ])
  expect(fixture.unexpected).toEqual([])
  expect(fixture.runtimeErrors).toEqual([])
})

test('刷新账号慢响应或失败时禁用旧教师入口，列表重试成功后才能按新学院重新确认', async ({
  page,
}, testInfo) => {
  const fixture = await installFixture(page)
  let failRefresh = false
  let refreshGetCount = 0
  let releaseRefresh!: () => void
  const refreshGate = new Promise<void>((resolve) => {
    releaseRefresh = resolve
  })
  await page.route(
    (url) => url.pathname === '/api/admin/users',
    async (route) => {
      const request = route.request()
      if (request.method() !== 'GET' || !failRefresh) {
        await route.fallback()
        return
      }
      refreshGetCount += 1
      if (refreshGetCount > 2) {
        await route.fallback()
        return
      }
      fixture.expectedUnavailableUrls.add(request.url())
      if (refreshGetCount === 1) await refreshGate
      await route.fulfill({
        status: 503,
        contentType: 'application/json',
        body: JSON.stringify({
          data: null,
          error: { code: 'TEMPORARY_UNAVAILABLE', message: '账号列表暂不可用，请重试。' },
          requestId,
        }),
      })
    },
  )
  const { row, button, dialog } = await openTeacherPromotion(page)
  fixture.accounts[0] = {
    ...fixture.accounts[0],
    collegeCode: changedCollegeCode,
    collegeName: changedCollegeName,
  }
  await dialog.getByRole('button', { name: '确认设置', exact: true }).click()
  await expect(dialog.getByRole('alert')).toContainText('账号状态已变化，请核对后重试。')
  failRefresh = true
  const refreshRequested = page.waitForRequest(
    (request) =>
      request.method() === 'GET' && new URL(request.url()).pathname === '/api/admin/users',
  )
  await dialog.getByRole('button', { name: '刷新账号并重新确认', exact: true }).click()
  await refreshRequested
  try {
    await expect(dialog).toBeHidden()
    await expect(row).toContainText(collegeName)
    await expect(button).toBeDisabled()
    expect(fixture.promotions).toHaveLength(1)
    await page.screenshot({
      path: testInfo.outputPath('account-refresh-pending.png'),
      animations: 'disabled',
    })
  } finally {
    releaseRefresh()
  }
  const listError = page.getByRole('alert').filter({ hasText: '账号列表暂不可用，请重试。' })
  await expect(listError).toBeVisible()
  expect(refreshGetCount).toBe(2)
  await expect(row).toContainText(collegeName)
  await expect(button).toBeDisabled()
  await expect(dialog).toBeHidden()
  expect(fixture.promotions).toHaveLength(1)
  await page.screenshot({
    path: testInfo.outputPath('account-refresh-failed.png'),
    animations: 'disabled',
  })
  await listError.getByRole('button', { name: '重试', exact: true }).click()
  await expect(listError).toHaveCount(0)
  await expect(row).toContainText(changedCollegeName)
  await expect(row).toHaveAttribute('data-row-key', '70')
  await expect(button).toBeEnabled()
  expect(refreshGetCount).toBe(3)
  expect(fixture.promotions).toHaveLength(1)
  await button.click()
  await expectPromotionConfirmation(dialog, changedCollegeName)
  await expect(dialog).not.toContainText(collegeName)
  await expect(dialog.getByRole('alert')).toHaveCount(0)
  expect(fixture.accounts[0].role).toBe('TEACHER')
  expect(fixture.promotions).toEqual([
    {
      path: promotionPath,
      body: JSON.stringify({ expectedCollegeCode: collegeCode }),
      csrf: requestId,
    },
  ])
  expect(fixture.unexpected).toEqual([])
  expect(fixture.runtimeErrors).toEqual([])
})

test('学院管理员查看本院教师时完全没有设为学院管理员入口', async ({ page }) => {
  const fixture = await installFixture(page, {
    currentUser: { ...schoolAdmin, id: '2', username: 'college_admin', collegeCode, collegeName },
  })
  await page.goto('/admin/users')
  await page.getByRole('tab', { name: '教师', exact: true }).click()
  await expect(page.getByRole('row', { name: /007004/ })).toContainText('孙老师')
  await expect(page.getByRole('tab', { name: '学院管理员', exact: true })).toHaveCount(0)
  await expect(page.getByRole('button', { name: /设为学院管理员/ })).toHaveCount(0)
  await expect(page.getByRole('columnheader', { name: '专业', exact: true })).toHaveCount(0)
  expect(fixture.promotions).toEqual([])
  expect(fixture.writes).toEqual([])
  expect(fixture.unexpected).toEqual([])
  expect(fixture.runtimeErrors).toEqual([])
})

test('学生访问账号管理时无权且不展示教师提升入口，也不请求账号列表', async ({ page }) => {
  const fixture = await installFixture(page, {
    currentUser: {
      ...schoolAdmin,
      id: '80',
      username: '23000001',
      name: '学生甲',
      role: 'STUDENT',
      collegeCode,
      collegeName,
      grade: 2023,
      teacherId: '70',
      teacherName: '孙老师',
    },
  })
  await page.goto('/admin/users')
  await expect(page.getByRole('heading', { name: '无权访问', exact: true })).toBeVisible()
  await expect(page.getByRole('menuitem', { name: /账号管理/ })).toHaveCount(0)
  await expect(page.getByRole('button', { name: /设为学院管理员/ })).toHaveCount(0)
  await expect(page.getByRole('tab', { name: '教师', exact: true })).toHaveCount(0)
  expect(fixture.listRequests).toEqual([])
  expect(fixture.writes).toEqual([])
  expect(fixture.unexpected).toEqual([])
  expect(fixture.runtimeErrors).toEqual([])
})

test('停用或没有学院的教师保留按钮但不可设置，启用且有学院的教师可操作', async ({ page }) => {
  const fixture = await installFixture(page)
  await page.goto('/admin/users')
  await page.getByRole('tab', { name: '教师', exact: true }).click()
  await expect(page.getByRole('row', { name: /007004/ })).toContainText('孙老师')
  await expect(
    page
      .getByRole('row', { name: /007004/ })
      .getByRole('button', { name: '将孙老师设为学院管理员', exact: true }),
  ).toBeEnabled()
  await expect(
    page
      .getByRole('row', { name: /007005/ })
      .getByRole('button', { name: '将停用老师设为学院管理员', exact: true }),
  ).toBeDisabled()
  await expect(
    page
      .getByRole('row', { name: /007006/ })
      .getByRole('button', { name: '将未归属老师设为学院管理员', exact: true }),
  ).toBeDisabled()
  await expect(page.getByRole('columnheader', { name: '专业', exact: true })).toHaveCount(0)
  expect(fixture.promotions).toEqual([])
  expect(fixture.writes).toEqual([])
  expect(fixture.unexpected).toEqual([])
  expect(fixture.runtimeErrors).toEqual([])
})

test('新工号仍可直接创建学院管理员并显示初始密码，不走已有教师转换', async ({ page }) => {
  const fixture = await installFixture(page)
  await page.goto('/admin/users')
  await page.getByRole('tab', { name: '学院管理员', exact: true }).click()
  await page.getByRole('button', { name: /新建学院管理员$/ }).click()
  const dialog = page.getByRole('dialog', { name: '新建学院管理员账号', exact: true })
  await dialog.getByLabel('工号', { exact: true }).fill('008008')
  await dialog.getByLabel('姓名', { exact: true }).fill('新院管')
  await selectOption(page, dialog.getByLabel('学院', { exact: true }), collegeName)
  await expect(dialog.getByRole('button', { name: '查看已有教师', exact: true })).toHaveCount(0)
  await dialog.getByRole('button', { name: '保存', exact: true }).click()
  await expect(dialog).toHaveCount(0)
  const createdRow = page.getByRole('row', { name: /008008/ })
  await expect(createdRow).toHaveAttribute('data-row-key', '90')
  await expect(createdRow).toContainText('新院管')
  await expect(createdRow).toContainText(collegeName)
  await expect(page.getByText(/已创建新院管的账号，初始密码为 123456/)).toBeVisible()
  await expect(page.getByText(/原密码及指导学生关系已保留/)).toHaveCount(0)
  expect(fixture.creations).toEqual([
    { username: '008008', name: '新院管', role: 'ADMIN', collegeCode },
  ])
  expect(fixture.accounts.filter((user) => user.username === '008008')).toEqual([
    {
      ...schoolAdmin,
      id: '90',
      username: '008008',
      name: '新院管',
      collegeCode,
      collegeName,
    },
  ])
  expect(fixture.promotions).toEqual([])
  expect(fixture.unexpected).toEqual([])
  expect(fixture.runtimeErrors).toEqual([])
})
