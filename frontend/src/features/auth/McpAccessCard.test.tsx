import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { App as AntdApp } from 'antd'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, expect, it, vi } from 'vitest'
import { ProfilePage } from './AuthPages'
import * as sessionModule from './session'
import { mcpKeyApi } from './api'
import type { McpApiKey, User } from '../../shared/api/contracts'

function renderProfile(user: User) {
  vi.spyOn(sessionModule, 'useSession').mockReturnValue({
    user,
    loading: false,
    error: null,
    refresh: vi.fn(),
    setUser: vi.fn(),
  })
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  })
  return render(
    <QueryClientProvider client={client}>
      <AntdApp>
        <MemoryRouter>
          <ProfilePage />
        </MemoryRouter>
      </AntdApp>
    </QueryClientProvider>,
  )
}

afterEach(() => {
  vi.restoreAllMocks()
})

it('hides MCP access key card for school administrator', () => {
  renderProfile({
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
  })
  expect(screen.queryByText('MCP 访问密钥')).not.toBeInTheDocument()
})

it('allows student to create, re-view plaintext, and delete MCP API keys', async () => {
  const keys: McpApiKey[] = [
    {
      id: '10',
      name: '已有电脑',
      apiKey: 'tpk_existing_plaintext_secret_123456',
      keyPrefix: 'tpk_existing',
      createdAt: '2026-12-08T10:00:00Z',
      lastUsedAt: null,
    },
  ]
  const listSpy = vi.spyOn(mcpKeyApi, 'list').mockImplementation(async () => [...keys])
  const createSpy = vi.spyOn(mcpKeyApi, 'create').mockImplementation(async (name) => {
    const item: McpApiKey = {
      id: '11',
      name,
      apiKey: 'tpk_newly_created_secret_abcdef',
      keyPrefix: 'tpk_newly_cr',
      createdAt: '2026-12-09T10:00:00Z',
      lastUsedAt: null,
    }
    keys.unshift(item)
    return item
  })
  const removeSpy = vi.spyOn(mcpKeyApi, 'remove').mockImplementation(async (id) => {
    const index = keys.findIndex((item) => item.id === id)
    if (index >= 0) keys.splice(index, 1)
  })

  renderProfile({
    id: '2',
    username: '20230001',
    name: '张三',
    role: 'STUDENT',
    major: '计算机科学与技术',
    grade: 2023,
    teacherId: '3',
    teacherName: '李老师',
    collegeCode: 'INFORMATION_ENGINEERING',
    collegeName: '信息工程学院',
    active: true,
    mustChangePassword: false,
  })

  expect(await screen.findByText('MCP 访问密钥')).toBeInTheDocument()
  expect(await screen.findByText('已有电脑')).toBeInTheDocument()

  // Masked by default; clicking 查看 reveals full plaintext
  const maskedCell = screen.getByTestId('mcp-key-value-10')
  expect(maskedCell).toHaveTextContent('tpk_existing••••••••••••••••')
  fireEvent.click(screen.getByRole('button', { name: '查看密钥 已有电脑' }))
  expect(screen.getByTestId('mcp-key-value-10')).toHaveTextContent(
    'tpk_existing_plaintext_secret_123456',
  )
  fireEvent.click(screen.getByRole('button', { name: '隐藏密钥 已有电脑' }))
  expect(screen.getByTestId('mcp-key-value-10')).toHaveTextContent('tpk_existing••••••••••••••••')

  // Create new API key
  fireEvent.click(screen.getByRole('button', { name: /新建 API Key/ }))
  const dialog = await screen.findByRole('dialog', { name: '新建 API Key' })
  const nameInput = within(dialog).getByLabelText('密钥名称')
  fireEvent.change(nameInput, { target: { value: '实验室台式机' } })
  fireEvent.click(within(dialog).getByRole('button', { name: '创建密钥' }))

  await waitFor(() => expect(createSpy).toHaveBeenCalledWith('实验室台式机'))
  expect(await screen.findByTestId('created-mcp-key')).toHaveTextContent(
    'tpk_newly_created_secret_abcdef',
  )
  fireEvent.click(within(dialog).getByRole('button', { name: /完\s*成/ }))

  // Delete with confirmation modal
  fireEvent.click(screen.getByRole('button', { name: '删除密钥 已有电脑' }))
  const confirmDialog = await screen.findByRole('dialog', { name: '确认删除 API Key' })
  expect(within(confirmDialog).getByText(/确定删除吗/)).toBeInTheDocument()
  fireEvent.click(within(confirmDialog).getByRole('button', { name: '确认删除' }))

  await waitFor(() => expect(removeSpy).toHaveBeenCalledWith('10'))
  await waitFor(() => expect(listSpy).toHaveBeenCalled())
}, 15_000)

it('shows MCP access key card for college administrator', async () => {
  vi.spyOn(mcpKeyApi, 'list').mockResolvedValue([])
  renderProfile({
    id: '5',
    username: 'college_admin',
    name: '院管导师',
    role: 'ADMIN',
    major: null,
    grade: null,
    teacherId: null,
    teacherName: null,
    collegeCode: 'INFORMATION_ENGINEERING',
    collegeName: '信息工程学院',
    active: true,
    mustChangePassword: false,
  })
  expect(await screen.findByText('MCP 访问密钥')).toBeInTheDocument()
})
