import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, expect, it, vi } from 'vitest'
import { App } from '../../app/App'
import type { HandbookInspection } from './contracts'

const student = {
  id: '3',
  username: 's003',
  name: '手册学生',
  role: 'STUDENT',
  active: true,
  mustChangePassword: false,
  major: null,
  teacherId: '2',
  teacherName: '导师',
}
const inspection: HandbookInspection = {
  id: 'h1',
  studentId: '3',
  originalFilename: '手册.docx',
  fileSize: 100,
  sha256: 'a'.repeat(64),
  status: 'PENDING',
  canDownloadOriginal: true,
  canDownloadMarked: false,
  createdAt: '2026-12-02T02:00:00Z',
  startedAt: null,
  completedAt: null,
  errorCode: null,
  errorMessage: null,
  result: null,
}
const ok = (data: unknown) => new Response(JSON.stringify({ data, error: null }))
function setup(path: string) {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, refetchOnWindowFocus: false } },
  })
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[path]}>
        <App />
      </MemoryRouter>
    </QueryClientProvider>,
  )
  return client
}
afterEach(() => vi.unstubAllGlobals())

it('成功记录可下载批注后的手册，失败可重试且处理中不会重复请求', async () => {
  const browser = userEvent.setup()
  const markedInspection = { ...inspection, status: 'SUCCESS', canDownloadMarked: true }
  let resolveMarked: ((response: Response) => void) | undefined
  let markedRequests = 0
  const fetcher = vi.fn(async (url: string) => {
    if (url === '/api/auth/me') return ok(student)
    if (url === '/api/handbook-inspections/h1') return ok(markedInspection)
    if (url === '/api/handbook-inspections/h1/marked') {
      markedRequests += 1
      if (markedRequests === 1) {
        return new Response(
          JSON.stringify({
            data: null,
            error: {
              code: 'MARKED_DOWNLOAD_FAILED',
              message: '批注后的手册暂时无法生成，请稍后重试',
            },
          }),
          { status: 503 },
        )
      }
      return new Promise<Response>((resolve) => {
        resolveMarked = resolve
      })
    }
    throw new Error(`未声明请求 ${url}`)
  })
  let downloadedFilename = ''
  const anchorClick = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (
    this: HTMLAnchorElement,
  ) {
    downloadedFilename = this.download
  })
  const BaseURL = URL
  class URLWithBlob extends BaseURL {
    static createObjectURL = vi.fn(() => 'blob:marked-docx')
    static revokeObjectURL = vi.fn()
  }
  vi.stubGlobal('URL', URLWithBlob)
  vi.stubGlobal('fetch', fetcher)

  setup('/handbooks/h1')
  const button = await screen.findByRole('button', { name: '下载批注后的手册' })
  await browser.click(button)
  expect(await screen.findByText('批注后的手册暂时无法生成，请稍后重试')).toBeInTheDocument()
  expect(markedRequests).toBe(1)

  await browser.click(button)
  await waitFor(() => expect(button).toBeDisabled())
  fireEvent.click(button)
  expect(markedRequests).toBe(2)

  await act(async () => {
    resolveMarked?.(new Response(new TextEncoder().encode('marked-docx')))
  })
  await waitFor(() => expect(anchorClick).toHaveBeenCalledTimes(1))
  expect(downloadedFilename).toBe('手册_批注后.docx')
  expect(fetcher).toHaveBeenCalledWith('/api/handbook-inspections/h1/marked', expect.anything())
})

it('处理中和失败记录不显示批注后手册下载入口', async () => {
  const browser = userEvent.setup()
  let currentInspection = { ...inspection, canDownloadMarked: false }
  vi.stubGlobal(
    'fetch',
    vi.fn(async (url: string) => {
      if (url === '/api/auth/me') return ok(student)
      if (url === '/api/handbook-inspections/h1') return ok(currentInspection)
      throw new Error(`未声明请求 ${url}`)
    }),
  )

  setup('/handbooks/h1')
  expect(await screen.findByRole('button', { name: '刷新手册状态' })).toBeInTheDocument()
  expect(screen.queryByRole('button', { name: '下载批注后的手册' })).not.toBeInTheDocument()

  currentInspection = { ...currentInspection, status: 'FAILED', errorMessage: 'handbook failed' }
  await browser.click(screen.getByRole('button', { name: '刷新手册状态' }))
  expect(await screen.findByText('handbook failed')).toBeInTheDocument()
  expect(screen.queryByRole('button', { name: '下载批注后的手册' })).not.toBeInTheDocument()

  currentInspection = { ...currentInspection, canDownloadMarked: true }
  await browser.click(screen.getByRole('button', { name: '刷新手册状态' }))
  expect(await screen.findByText('handbook failed')).toBeInTheDocument()
  expect(screen.queryByRole('button', { name: '下载批注后的手册' })).not.toBeInTheDocument()
})

it('技术失败仍按后端能力提供原稿，下载失败有反馈，学生可重新上传', async () => {
  const browser = userEvent.setup()
  const fetcher = vi.fn(async (url: string) => {
    if (url === '/api/auth/me') return ok(student)
    if (url === '/api/handbook-inspections/h1')
      return ok({ ...inspection, status: 'FAILED', errorMessage: '文件结构无法解析' })
    if (url === '/api/handbook-inspections/h1/original')
      return new Response(
        JSON.stringify({
          data: null,
          error: { code: 'DOWNLOAD_FAILED', message: '原稿暂时无法下载' },
        }),
        { status: 503 },
      )
    throw new Error(`未声明请求 ${url}`)
  })
  vi.stubGlobal('fetch', fetcher)
  setup('/handbooks/h1')
  expect(await screen.findByText('文件结构无法解析')).toBeInTheDocument()
  expect(screen.getByRole('link', { name: '重新上传手册' })).toHaveAttribute(
    'href',
    '/student/handbooks',
  )
  await browser.click(screen.getByRole('button', { name: '下载原始手册' }))
  expect(await screen.findByText('原稿暂时无法下载')).toBeInTheDocument()
  expect(screen.queryByRole('button', { name: /报告|批注/ })).not.toBeInTheDocument()
})

it('教师从学生详情进入手册，保留独立的论文和手册分页，管理员没有手册权限', async () => {
  const browser = userEvent.setup()
  let role = 'TEACHER'
  const fetcher = vi.fn(async (url: string) => {
    if (url === '/api/auth/me') return ok({ ...student, id: '2', role, name: '导师' })
    if (url === '/api/teacher/students/3') return ok(student)
    if (url.startsWith('/api/teacher/students/3/submissions?'))
      return ok({ items: [], page: 1, size: 10, total: 21 })
    if (url.startsWith('/api/teacher/students/3/handbook-inspections?'))
      return ok({ items: [inspection], page: 1, size: 20, total: 1 })
    if (url === '/api/handbook-inspections/h1') return ok({ ...inspection, status: 'FAILED' })
    throw new Error(`未声明请求 ${url}`)
  })
  vi.stubGlobal('fetch', fetcher)
  const client = setup('/teacher/students/3?page=2')
  const list = await screen.findByRole('region', { name: '手册检查记录' })
  expect(await within(list).findByText('手册.docx')).toBeInTheDocument()
  expect(fetcher).toHaveBeenCalledWith(
    '/api/teacher/students/3/submissions?page=1&size=10',
    expect.anything(),
  )
  expect(fetcher).toHaveBeenCalledWith(
    '/api/teacher/students/3/handbook-inspections?page=1&size=20',
    expect.anything(),
  )
  expect(screen.queryByLabelText('选择合订手册')).not.toBeInTheDocument()
  await browser.click(within(list).getByRole('link', { name: '查看手册 手册.docx' }))
  expect(await screen.findByRole('heading', { name: '手册检查详情' })).toBeInTheDocument()
  expect(screen.getByRole('link', { name: '返回手册记录' })).toHaveAttribute(
    'href',
    '/teacher/students/3',
  )
  role = 'ADMIN'
  await act(() => client.invalidateQueries({ queryKey: ['session'] }))
  expect(await screen.findByRole('heading', { name: '无权访问' })).toBeInTheDocument()
  expect(screen.queryByRole('button', { name: '下载原始手册' })).not.toBeInTheDocument()
})

it('上传中禁止替换和重复提交，离页后的响应不会跳转或写入手册缓存', async () => {
  const browser = userEvent.setup()
  let finishUpload: ((response: Response) => void) | undefined
  const fetcher = vi.fn(async (url: string, init?: RequestInit) => {
    if (url === '/api/auth/me') return ok(student)
    if (url === '/api/auth/csrf') return ok({ token: 'csrf', headerName: 'X-CSRF-TOKEN' })
    if (url.startsWith('/api/handbook-inspections?'))
      return ok({ items: [], page: 1, size: 20, total: 0 })
    if (url === '/api/handbook-inspections' && init?.method === 'POST')
      return new Promise<Response>((resolve) => {
        finishUpload = resolve
      })
    throw new Error(`未声明请求 ${url}`)
  })
  vi.stubGlobal('fetch', fetcher)
  const client = setup('/student/handbooks')
  const input = await screen.findByLabelText('选择合订手册')
  await browser.upload(input, new File(['word'], '手册.docx'))
  await browser.click(screen.getByRole('button', { name: '检查手册' }))
  await waitFor(() => expect(finishUpload).toBeTypeOf('function'))
  expect(document.querySelector('input[type="file"]')).toBeDisabled()
  expect(screen.getByRole('button', { name: '正在上传，请稍候…' })).toBeDisabled()
  expect(screen.getByRole('button', { name: '移除' })).toBeDisabled()
  await browser.click(screen.getByRole('link', { name: /个人信息/ }))
  await act(async () => {
    finishUpload!(ok(inspection))
  })
  // 学生端个人信息页已移除页内大标题（「个人信息」由面包屑承载），用身份信息卡标题证明已离页跳转
  expect(screen.getByRole('heading', { name: '身份信息' })).toBeInTheDocument()
  expect(client.getQueryData(['handbook', 'h1'])).toBeUndefined()
})

it('切换账号后清除前一学生的手册和选中文件', async () => {
  const browser = userEvent.setup()
  let switched = false
  vi.stubGlobal(
    'fetch',
    vi.fn(async (url: string) => {
      if (url === '/api/auth/me')
        return ok(switched ? { ...student, id: '4', name: '当前学生' } : student)
      if (url.startsWith('/api/handbook-inspections?'))
        return ok({
          items: switched ? [] : [inspection],
          page: 1,
          size: 20,
          total: switched ? 0 : 1,
        })
      throw new Error(`未声明请求 ${url}`)
    }),
  )
  const client = setup('/student/handbooks')
  expect(await screen.findByText('手册.docx')).toBeInTheDocument()
  await browser.upload(
    screen.getByLabelText('选择合订手册'),
    new File(['word'], '上一账号选择.docx'),
  )
  switched = true
  await act(() => client.invalidateQueries({ queryKey: ['session'] }))
  // StudentShell 会在侧栏用户卡片和顶栏账号按钮各显示一次姓名，因此用 findAllByText
  expect(await screen.findAllByText('当前学生')).not.toHaveLength(0)
  await waitFor(() => expect(screen.queryByText('手册.docx')).not.toBeInTheDocument())
  expect(screen.queryByText('上一账号选择.docx')).not.toBeInTheDocument()
  expect(screen.getByRole('button', { name: '检查手册' })).toBeDisabled()
})
