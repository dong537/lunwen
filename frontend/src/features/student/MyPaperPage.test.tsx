import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import type { Submission } from '../../shared/api/contracts'
import { ApiError } from '../../shared/api/http'
import { MyPaperPage } from './MyPaperPage'

const downloadTools = vi.hoisted(() => ({
  download: vi.fn(),
  openDownloadUrl: vi.fn(),
}))

vi.mock('../../shared/api/http', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../shared/api/http')>()
  return {
    ...actual,
    download: downloadTools.download,
    openDownloadUrl: downloadTools.openDownloadUrl,
  }
})

function submission(overrides: Partial<Submission> = {}): Submission {
  return {
    id: 'submission-1',
    studentId: 'student-1',
    submissionNumber: 1,
    originalFilename: '数学论文.docx',
    fileSize: 1024,
    status: 'SUCCESS',
    problemCount: 2,
    byScope: {},
    errorMessage: null,
    createdAt: '2026-12-10T02:00:00Z',
    startedAt: null,
    finishedAt: null,
    canDownloadOriginal: true,
    canDownloadMarked: true,
    canDownloadReport: false,
    ...overrides,
  }
}

const ok = (data: unknown) => new Response(JSON.stringify({ data, error: null }))

function setup(
  items: Submission[],
  mode: 'proxy' | 'direct' | Promise<'proxy' | 'direct'> = 'proxy',
) {
  const fetcher = vi.fn(async (input: RequestInfo | URL) => {
    const url = String(input)
    if (url === '/api/submissions?page=1&size=10') {
      return ok({ items, total: items.length, page: 1, size: 10 })
    }
    if (url === '/api/submissions/transfer-mode') return ok({ mode: await mode })
    if (url === '/api/submissions/submission-1/files/marked/url') {
      return ok({
        url: 'https://cos.example.test/marked.docx?ticket=one',
        filename: '数学论文.marked.docx',
        expiresAt: '2026-12-10T03:00:00Z',
      })
    }
    throw new Error(`未声明请求 ${url}`)
  })
  vi.stubGlobal('fetch', fetcher)

  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, refetchOnWindowFocus: false } },
  })
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter>
        <MyPaperPage />
      </MemoryRouter>
    </QueryClientProvider>,
  )
  return { fetcher }
}

beforeEach(() => {
  downloadTools.download.mockReset()
  downloadTools.openDownloadUrl.mockReset()
})

afterEach(() => vi.unstubAllGlobals())

it('只为有权限的成功记录显示下载入口，并保留详情导航', async () => {
  const items = [
    submission(),
    submission({
      id: 'no-permission',
      originalFilename: '无权限.docx',
      canDownloadMarked: false,
    }),
    submission({ id: 'processing', originalFilename: '处理中.docx', status: 'PROCESSING' }),
    submission({ id: 'failed', originalFilename: '失败.docx', status: 'FAILED' }),
  ]
  setup(items)

  const table = await screen.findByRole('table')
  const rows = within(table).getAllByRole('row')
  for (const item of items) {
    const row = rows.find((candidate) => within(candidate).queryByText(item.originalFilename))
    expect(row).toBeDefined()
    const record = within(row!)
    expect(record.getByRole('link', { name: '查看' })).toHaveAttribute(
      'href',
      `/submissions/${item.id}`,
    )
    const download = record.queryByRole('button', { name: /下载批注论文/ })
    if (item.id === 'submission-1') {
      expect(download).toBeInTheDocument()
    } else {
      expect(download).not.toBeInTheDocument()
    }
  }
})

it('代理模式下载 marked 文件并在请求期间阻止重复点击', async () => {
  const user = userEvent.setup()
  let finishDownload: (() => void) | undefined
  downloadTools.download.mockImplementation(
    () =>
      new Promise<void>((resolve) => {
        finishDownload = resolve
      }),
  )
  setup([submission()])

  const button = await screen.findByRole('button', { name: /下载批注论文/ })
  await user.click(button)
  await waitFor(() => expect(downloadTools.download).toHaveBeenCalledTimes(1))
  expect(downloadTools.download).toHaveBeenCalledWith(
    '/submissions/submission-1/files/marked',
    '数学论文.marked.docx',
  )
  expect(button).toBeDisabled()
  await user.click(button)
  expect(downloadTools.download).toHaveBeenCalledTimes(1)

  finishDownload?.()
  await waitFor(() => expect(button).toBeEnabled())
})

it('等待传输模式确定后才允许下载', async () => {
  const user = userEvent.setup()
  let finishMode: ((value: 'proxy' | 'direct') => void) | undefined
  setup(
    [submission()],
    new Promise((resolve) => {
      finishMode = resolve
    }),
  )

  const button = await screen.findByRole('button', { name: /下载批注论文/ })
  expect(button).toBeDisabled()
  await user.click(button)
  expect(downloadTools.download).not.toHaveBeenCalled()
  expect(downloadTools.openDownloadUrl).not.toHaveBeenCalled()

  finishMode?.('direct')
  await waitFor(() => expect(button).toBeEnabled())
  await user.click(button)
  await waitFor(() => expect(downloadTools.openDownloadUrl).toHaveBeenCalledTimes(1))
  expect(downloadTools.download).not.toHaveBeenCalled()
})

it('直传模式请求 marked 下载票据并打开票据 URL', async () => {
  const user = userEvent.setup()
  const { fetcher } = setup([submission()], 'direct')

  await user.click(await screen.findByRole('button', { name: /下载批注论文/ }))

  await waitFor(() =>
    expect(fetcher).toHaveBeenCalledWith(
      '/api/submissions/submission-1/files/marked/url',
      expect.anything(),
    ),
  )
  expect(downloadTools.openDownloadUrl).toHaveBeenCalledWith(
    'https://cos.example.test/marked.docx?ticket=one',
  )
})

it('下载失败显示 API 错误并允许重试', async () => {
  const user = userEvent.setup()
  downloadTools.download
    .mockRejectedValueOnce(new ApiError(409, 'FILE_NOT_AVAILABLE', '批注论文暂时无法下载'))
    .mockResolvedValueOnce(undefined)
  setup([submission()])

  const button = await screen.findByRole('button', { name: /下载批注论文/ })
  await user.click(button)
  expect(await screen.findByText('批注论文暂时无法下载')).toBeInTheDocument()
  expect(button).toBeEnabled()

  await user.click(button)
  await waitFor(() => expect(downloadTools.download).toHaveBeenCalledTimes(2))
})
