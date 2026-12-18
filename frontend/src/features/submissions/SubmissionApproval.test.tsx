import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { afterEach, expect, it, vi } from 'vitest'
import * as sessionModule from '../auth/session'
import type { User } from '../../shared/api/contracts'
import { SubmissionDetailPage, SubmissionList } from './SubmissionPages'
import type { Submission } from '../../shared/api/contracts'

const teacher: User = {
  id: '8',
  username: 'teacher-8',
  name: '指导教师',
  role: 'TEACHER',
  major: null,
  grade: null,
  teacherId: null,
  teacherName: null,
  collegeCode: 'INFORMATION_ENGINEERING',
  collegeName: '信息工程学院',
  active: true,
  mustChangePassword: false,
}

const submission: Submission = {
  id: '42',
  studentId: '3',
  submissionNumber: 1,
  originalFilename: '论文.docx',
  fileSize: 1024,
  status: 'SUCCESS',
  problemCount: 2,
  byScope: null,
  errorMessage: null,
  createdAt: '2026-12-18T02:00:00Z',
  startedAt: '2026-12-18T02:01:00Z',
  finishedAt: '2026-12-18T02:02:00Z',
  canDownloadOriginal: true,
  canDownloadMarked: true,
  canDownloadReport: false,
  teacherApproved: false,
  teacherApprovedAt: null,
}

const ok = (data: unknown) => new Response(JSON.stringify({ data, error: null }))
function setupDetail() {
  vi.spyOn(sessionModule, 'useSession').mockReturnValue({
    user: teacher,
    loading: false,
    error: null,
    refresh: vi.fn(),
    setUser: vi.fn(),
  })
  const client = new QueryClient({
    defaultOptions: {
      queries: { retry: false, refetchOnWindowFocus: false },
      mutations: { retry: false },
    },
  })
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={['/submissions/42']}>
        <Routes>
          <Route path="/submissions/:id" element={<SubmissionDetailPage />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
  return client
}

afterEach(() => {
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

it('allows a teacher to approve and revoke only after automatic review succeeds', async () => {
  let current = submission
  let failNextApproval = true
  const fetcher = vi.fn<typeof fetch>(async (url, init) => {
    if (url === '/api/submissions/42') return ok(current)
    if (url === '/api/submissions/transfer-mode') return ok({ mode: 'proxy' })
    if (url === '/api/auth/csrf') return ok({ token: 'csrf-token', headerName: 'X-CSRF-TOKEN' })
    if (url === '/api/teacher/submissions/42/approval' && init?.method === 'PUT') {
      if (failNextApproval) {
        failNextApproval = false
        return new Response(
          JSON.stringify({
            data: null,
            error: { code: 'TEMPORARY', message: '审核服务暂时不可用' },
          }),
          { status: 503 },
        )
      }
      current = { ...current, teacherApproved: true, teacherApprovedAt: '2026-12-18T03:00:00Z' }
      return ok(current)
    }
    throw new Error(`未声明请求 ${url}`)
  })
  vi.stubGlobal('fetch', fetcher)
  const client = setupDetail()

  expect(await screen.findByText('尚未通过')).toBeInTheDocument()
  const approve = await screen.findByRole('button', { name: '审核通过' })
  fireEvent.click(approve)
  expect(await screen.findByText('审核服务暂时不可用')).toBeInTheDocument()
  expect(screen.getByText('尚未通过')).toBeInTheDocument()
  expect(client.getQueryData<Submission>(['submission', '42'])?.teacherApproved).toBe(false)

  fireEvent.click(approve)
  expect(await screen.findByText('已审核通过')).toBeInTheDocument()
  expect(await screen.findByRole('button', { name: '撤销通过' })).toBeInTheDocument()
  expect(client.getQueryData<Submission>(['submission', '42'])?.teacherApproved).toBe(true)
  expect(fetcher).toHaveBeenCalledWith(
    '/api/teacher/submissions/42/approval',
    expect.objectContaining({ method: 'PUT', body: JSON.stringify({ approved: true }) }),
  )
})

it('shows the independent teacher approval status in a teacher student submission list', async () => {
  vi.spyOn(window, 'matchMedia').mockImplementation((media) => ({
    matches: true,
    media,
    onchange: null,
    addListener: vi.fn(),
    removeListener: vi.fn(),
    addEventListener: vi.fn(),
    removeEventListener: vi.fn(),
    dispatchEvent: vi.fn(() => true),
  }))
  vi.spyOn(sessionModule, 'useSession').mockReturnValue({
    user: teacher,
    loading: false,
    error: null,
    refresh: vi.fn(),
    setUser: vi.fn(),
  })
  vi.stubGlobal(
    'fetch',
    vi.fn<typeof fetch>(async (url) => {
      if (String(url).startsWith('/api/teacher/students/3/submissions?'))
        return ok({
          items: [{ ...submission, teacherApproved: true }],
          total: 1,
          page: 1,
          size: 10,
        })
      throw new Error(`未声明请求 ${url}`)
    }),
  )
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter>
        <SubmissionList studentId="3" pageSize={10} />
      </MemoryRouter>
    </QueryClientProvider>,
  )
  expect(await screen.findByText('已通过')).toBeInTheDocument()
  await waitFor(() => expect(screen.getByRole('table')).toBeInTheDocument())
})
