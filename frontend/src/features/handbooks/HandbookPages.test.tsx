import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, expect, it, vi } from 'vitest'
import { HandbookList, HandbookResults, HandbookUploadForm } from './HandbookPages'
import type { HandbookInspection, HandbookResult } from './contracts'

const result: HandbookResult = {
  schemaVersion: '1.0',
  rulesetVersion: 'handbook-2026-12-v3',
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
          location: '任务书封面',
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
          ruleName: '研究安排核验',
          status: 'REVIEW',
          message: '无法判断开题报告中期研究安排',
          location: '开题报告正文第二章',
        },
      ],
    },
  ],
}
const inspection: HandbookInspection = {
  id: 'handbook-1',
  studentId: '3',
  canDownloadOriginal: true,
  canDownloadMarked: false,
  originalFilename: '手册.docx',
  fileSize: 1024,
  sha256: 'a'.repeat(64),
  status: 'SUCCESS',
  createdAt: '2026-12-02T02:00:00Z',
  startedAt: null,
  completedAt: null,
  errorCode: null,
  errorMessage: null,
  result,
}
const ok = (data: unknown) => new Response(JSON.stringify({ data, error: null }))
function setup(element: React.ReactNode) {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, refetchOnWindowFocus: false } },
  })
  return {
    client,
    ...render(
      <QueryClientProvider client={client}>
        <MemoryRouter>{element}</MemoryRouter>
      </QueryClientProvider>,
    ),
  }
}
afterEach(() => vi.unstubAllGlobals())

it('当前 v3 结果只显示整体错误数量，不呈现材料、REVIEW 数量或逐项明细', () => {
  setup(<HandbookResults result={result} />)
  expect(screen.getByRole('heading', { name: '发现 1 个错误' })).toBeInTheDocument()
  expect(screen.queryByRole('article')).not.toBeInTheDocument()
  expect(screen.queryByRole('heading', { name: '任务书' })).not.toBeInTheDocument()
  expect(screen.queryByRole('heading', { name: '开题报告' })).not.toBeInTheDocument()
  expect(screen.queryByText('论文题目')).not.toBeInTheDocument()
  expect(screen.queryByText('论文题目与要求不一致')).not.toBeInTheDocument()
  expect(screen.queryByText('任务书封面')).not.toBeInTheDocument()
  expect(screen.queryByText('研究安排核验')).not.toBeInTheDocument()
  expect(screen.queryByText('无法判断开题报告中期研究安排')).not.toBeInTheDocument()
  expect(screen.queryByText('开题报告正文第二章')).not.toBeInTheDocument()
  expect(screen.queryByText(/无法确认|待核验|部分内容/)).not.toBeInTheDocument()
  expect(screen.queryByText(/规则版本/)).not.toBeInTheDocument()
})

it('没有 FAIL 时显示零错误，不显示 REVIEW 计数', () => {
  const reviewOnlyResult: HandbookResult = {
    ...result,
    overall: 'NO_ISSUES_IN_CHECKED_SCOPE',
    problemCount: 0,
    materials: result.materials.map((material) => ({
      ...material,
      problemCount: 0,
      issues: material.issues.map((issue) => ({
        ...issue,
        status: issue.status === 'FAIL' ? ('PASS' as const) : ('REVIEW' as const),
      })),
    })),
  }
  setup(<HandbookResults result={reviewOnlyResult} />)
  expect(screen.getByRole('heading', { name: '0 个错误' })).toBeInTheDocument()
  expect(screen.queryByText(/无法确认|待核验|REVIEW/)).not.toBeInTheDocument()
})

it('拒绝非DOCX、空文件、多文件和超限文件，禁止提交', async () => {
  setup(<HandbookUploadForm />)
  const cases = [
    { files: [new File(['x'], '手册.pdf')], message: '请选择 .docx 格式的文件。' },
    { files: [new File([], '手册.docx')], message: '文件为空，请重新选择。' },
    {
      files: [new File(['x'], 'a.docx'), new File(['x'], 'b.docx')],
      message: '每次只能提交一份合订手册。',
    },
  ]
  const big = new File(['x'], '手册.docx')
  Object.defineProperty(big, 'size', { value: 50 * 1024 * 1024 + 1 })
  cases.push({ files: [big], message: '文件不能超过 50 MB。' })
  for (const item of cases) {
    fireEvent.change(screen.getByLabelText('选择合订手册'), {
      target: { files: item.files },
    })
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent(item.message))
    expect(screen.getByRole('button', { name: '检查手册' })).toBeDisabled()
  }
})

it('教师手册使用独立接口和分页，不影响论文页码', async () => {
  const fetcher = vi.fn<typeof fetch>(async (url) =>
    ok({ items: [inspection], total: 21, page: String(url).includes('page=2') ? 2 : 1, size: 20 }),
  )
  vi.stubGlobal('fetch', fetcher)
  setup(<HandbookList studentId="3" />)
  const region = await screen.findByRole('region', { name: '手册检查记录' })
  expect(await within(region).findByText('手册.docx')).toBeInTheDocument()
  fireEvent.click(within(region).getByRole('button', { name: '下一页' }))
  await waitFor(() =>
    expect(fetcher).toHaveBeenCalledWith(
      '/api/teacher/students/3/handbook-inspections?page=2&size=20',
      expect.anything(),
    ),
  )
})

it('刷新失败提示记录过期，403 隐藏先前缓存', async () => {
  const fetcher = vi
    .fn<typeof fetch>()
    .mockResolvedValueOnce(ok({ items: [inspection], total: 1, page: 1, size: 20 }))
    .mockRejectedValueOnce(new Error('private internal error'))
    .mockResolvedValueOnce(
      new Response(
        JSON.stringify({ data: null, error: { code: 'FORBIDDEN', message: '不再有权访问该学生' } }),
        { status: 403 },
      ),
    )
  vi.stubGlobal('fetch', fetcher)
  setup(<HandbookList />)
  expect(await screen.findByText('手册.docx')).toBeInTheDocument()
  fireEvent.click(screen.getByRole('button', { name: '刷新手册记录' }))
  expect(await screen.findByText(/当前显示的是上次加载的手册记录/)).toBeInTheDocument()
  expect(screen.getByText('手册.docx')).toBeInTheDocument()
  expect(screen.queryByText(/private internal/)).not.toBeInTheDocument()
  fireEvent.click(screen.getByRole('button', { name: '刷新手册记录' }))
  expect(await screen.findByText('不再有权访问该学生')).toBeInTheDocument()
  expect(screen.queryByText('手册.docx')).not.toBeInTheDocument()
})
