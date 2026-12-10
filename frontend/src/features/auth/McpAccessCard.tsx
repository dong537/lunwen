import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  Alert,
  App as AntdApp,
  Button,
  Card,
  Empty,
  Form,
  Input,
  Modal,
  Space,
  Table,
  Typography,
} from 'antd'
import type { ColumnsType } from 'antd/es/table'
import {
  CopyOutlined,
  DeleteOutlined,
  EyeInvisibleOutlined,
  EyeOutlined,
  KeyOutlined,
  PlusOutlined,
} from '@ant-design/icons'
import type { McpApiKey } from '../../shared/api/contracts'
import { formatTime } from '../../shared/files'
import { ApiAlert } from '../../shared/ui'
import { mcpKeyApi } from './api'
import { canGuideStudents, useSession } from './session'

const MAX_KEYS_PER_USER = 10

function buildMcpConfigJson(endpoint: string, token: string): string {
  return JSON.stringify(
    {
      mcpServers: {
        'thesis-format-check': {
          type: 'streamable-http',
          url: endpoint,
          headers: {
            Authorization: `Bearer ${token}`,
          },
        },
      },
    },
    null,
    2,
  )
}

async function copyText(text: string): Promise<boolean> {
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(text)
      return true
    }
  } catch {
    // Fall through to legacy selection copy.
  }
  try {
    const textarea = document.createElement('textarea')
    textarea.value = text
    textarea.style.position = 'fixed'
    textarea.style.opacity = '0'
    document.body.append(textarea)
    textarea.select()
    const copied = document.execCommand('copy')
    textarea.remove()
    return copied
  } catch {
    return false
  }
}

export function McpAccessCard() {
  const { user } = useSession()
  const { message } = AntdApp.useApp()
  const client = useQueryClient()
  const [form] = Form.useForm<{ name: string }>()
  const [createOpen, setCreateOpen] = useState(false)
  const [createdKey, setCreatedKey] = useState<McpApiKey | null>(null)
  const [revealedIds, setRevealedIds] = useState<Record<string, boolean>>({})
  const [deleteTarget, setDeleteTarget] = useState<McpApiKey | null>(null)

  const canUseMcp = !!user && (user.role === 'STUDENT' || canGuideStudents(user))
  const endpoint = `${window.location.origin}/api/mcp`
  const exampleConfig = buildMcpConfigJson(endpoint, '替换为你的API_KEY')

  const keysQuery = useQuery({
    queryKey: ['mcp-keys', user?.id],
    queryFn: ({ signal }) => mcpKeyApi.list(signal),
    enabled: canUseMcp,
  })

  const createMutation = useMutation({
    mutationFn: (name: string) => mcpKeyApi.create(name),
    onSuccess: async (created) => {
      setCreatedKey(created)
      setRevealedIds((prev) => ({ ...prev, [created.id]: true }))
      form.resetFields()
      await client.invalidateQueries({ queryKey: ['mcp-keys', user?.id] })
      void message.success('API Key 创建成功')
    },
  })

  const deleteMutation = useMutation({
    mutationFn: (id: string) => mcpKeyApi.remove(id),
    onSuccess: async (_data, deletedId) => {
      setRevealedIds((prev) => {
        const next = { ...prev }
        delete next[deletedId]
        return next
      })
      setDeleteTarget(null)
      await client.invalidateQueries({ queryKey: ['mcp-keys', user?.id] })
      void message.success('API Key 已删除')
    },
  })

  if (!canUseMcp) return null

  const keys = keysQuery.data ?? []
  const atLimit = keys.length >= MAX_KEYS_PER_USER

  async function handleCopy(text: string, label: string) {
    const ok = await copyText(text)
    if (ok) void message.success(`${label}已复制`)
    else void message.warning(`复制失败，请手动复制${label}`)
  }

  const columns: ColumnsType<McpApiKey> = [
    {
      title: '密钥名称',
      dataIndex: 'name',
      key: 'name',
    },
    {
      title: 'API Key',
      key: 'apiKey',
      render: (_, record) => {
        const revealed = !!revealedIds[record.id]
        const displayKey = revealed ? record.apiKey : `${record.keyPrefix}••••••••••••••••`
        return (
          <Space size={8} wrap>
            <Typography.Text code data-testid={`mcp-key-value-${record.id}`}>
              {displayKey}
            </Typography.Text>
            <Button
              size="small"
              icon={revealed ? <EyeInvisibleOutlined /> : <EyeOutlined />}
              aria-label={revealed ? `隐藏密钥 ${record.name}` : `查看密钥 ${record.name}`}
              onClick={() =>
                setRevealedIds((prev) => ({
                  ...prev,
                  [record.id]: !prev[record.id],
                }))
              }
            >
              {revealed ? '隐藏' : '查看'}
            </Button>
            <Button
              size="small"
              icon={<CopyOutlined />}
              aria-label={`复制密钥 ${record.name}`}
              onClick={() => void handleCopy(record.apiKey, 'API Key')}
            >
              复制
            </Button>
            <Button
              size="small"
              onClick={() =>
                void handleCopy(buildMcpConfigJson(endpoint, record.apiKey), 'MCP 配置')
              }
            >
              复制配置
            </Button>
          </Space>
        )
      },
    },
    {
      title: '创建时间',
      dataIndex: 'createdAt',
      key: 'createdAt',
      render: (value: string) => formatTime(value),
    },
    {
      title: '最近使用',
      dataIndex: 'lastUsedAt',
      key: 'lastUsedAt',
      render: (value: string | null) => (value ? formatTime(value) : '尚未使用'),
    },
    {
      title: '操作',
      key: 'action',
      width: 96,
      render: (_, record) => (
        <Button
          danger
          size="small"
          icon={<DeleteOutlined />}
          aria-label={`删除密钥 ${record.name}`}
          onClick={() => {
            deleteMutation.reset()
            setDeleteTarget(record)
          }}
        >
          删除
        </Button>
      ),
    },
  ]

  return (
    <Card
      style={{ marginTop: 16 }}
      title={
        <Space size={8}>
          <KeyOutlined />
          <span>MCP 访问密钥</span>
        </Space>
      }
      extra={
        <Button
          type="primary"
          icon={<PlusOutlined />}
          disabled={atLimit}
          onClick={() => {
            createMutation.reset()
            setCreatedKey(null)
            form.resetFields()
            setCreateOpen(true)
          }}
        >
          新建 API Key
        </Button>
      }
    >
      <Space orientation="vertical" size={16} style={{ display: 'flex' }}>
        <Typography.Text type="secondary">
          可在本地写作环境（如 Claude Code、Cursor 等支持 Streamable HTTP 的客户端）配置以下地址与
          API
          Key。支持在下方列表中随时查看或复制明文密钥；被管理员停用或重置密码后，已有密钥将自动失效。
        </Typography.Text>

        <div>
          <div style={{ marginBottom: 6 }}>
            <Typography.Text strong>MCP 接入地址：</Typography.Text>
            <Typography.Text code>{endpoint}</Typography.Text>{' '}
            <Button
              size="small"
              icon={<CopyOutlined />}
              onClick={() => void handleCopy(endpoint, '接入地址')}
            >
              复制地址
            </Button>
          </div>
          <div
            style={{
              display: 'flex',
              justifyContent: 'space-between',
              alignItems: 'center',
              marginBottom: 6,
            }}
          >
            <Typography.Text strong>客户端配置示例（Streamable HTTP）</Typography.Text>
            <Button
              size="small"
              icon={<CopyOutlined />}
              onClick={() => void handleCopy(exampleConfig, '客户端配置示例')}
            >
              复制配置示例
            </Button>
          </div>
          <pre
            style={{
              margin: 0,
              padding: 12,
              borderRadius: 8,
              background: '#f5f7fa',
              border: '1px solid #e6eaf0',
              fontSize: 12,
              overflowX: 'auto',
            }}
          >
            {exampleConfig}
          </pre>
        </div>

        {atLimit && (
          <Alert
            type="info"
            showIcon
            title={`当前已创建 ${keys.length} 个密钥（上限 ${MAX_KEYS_PER_USER} 个），如需新建请先删除不再使用的密钥。`}
          />
        )}

        <ApiAlert error={keysQuery.error} retry={() => void keysQuery.refetch()} />

        <Table
          rowKey="id"
          size="middle"
          loading={keysQuery.isPending}
          dataSource={keys}
          columns={columns}
          pagination={false}
          locale={{
            emptyText: (
              <Empty
                image={Empty.PRESENTED_IMAGE_SIMPLE}
                description="暂无 MCP 访问密钥，点击右上角“新建 API Key”即可生成"
              />
            ),
          }}
        />
      </Space>

      {createOpen && (
        <Modal
          title={createdKey ? 'API Key 创建成功' : '新建 API Key'}
          open
          onCancel={() => {
            if (!createMutation.isPending) {
              setCreateOpen(false)
              setCreatedKey(null)
            }
          }}
          onOk={
            createdKey
              ? () => {
                  setCreateOpen(false)
                  setCreatedKey(null)
                }
              : () => form.submit()
          }
          okText={createdKey ? '完成' : '创建密钥'}
          cancelText="取消"
          cancelButtonProps={createdKey ? { hidden: true } : undefined}
          confirmLoading={createMutation.isPending}
          destroyOnHidden
        >
          {createdKey ? (
            <Space orientation="vertical" size={12} style={{ display: 'flex' }}>
              <Alert
                type="success"
                showIcon
                title="已生成新的 API Key"
                description="你可以立即复制使用，之后也可随时在个人信息的密钥列表中二次查看或复制。"
              />
              <div>
                <Typography.Text type="secondary">密钥名称：</Typography.Text>
                <Typography.Text strong>{createdKey.name}</Typography.Text>
              </div>
              <div>
                <Typography.Text type="secondary">完整密钥：</Typography.Text>
                <Typography.Text code copyable={false} data-testid="created-mcp-key">
                  {createdKey.apiKey}
                </Typography.Text>
              </div>
              <Space wrap>
                <Button
                  type="primary"
                  icon={<CopyOutlined />}
                  onClick={() => void handleCopy(createdKey.apiKey, 'API Key')}
                >
                  复制密钥
                </Button>
                <Button
                  icon={<CopyOutlined />}
                  onClick={() =>
                    void handleCopy(
                      buildMcpConfigJson(endpoint, createdKey.apiKey),
                      '完整 MCP 配置',
                    )
                  }
                >
                  复制已填入密钥的配置
                </Button>
              </Space>
            </Space>
          ) : (
            <Form
              form={form}
              layout="vertical"
              preserve={false}
              onFinish={(values) => createMutation.mutate(values.name.trim())}
            >
              <Form.Item
                label="密钥名称"
                name="name"
                htmlFor="mcp-key-name"
                rules={[
                  { required: true, whitespace: true, message: '请填写密钥名称' },
                  { max: 64, message: '密钥名称不能超过 64 个字符' },
                ]}
              >
                <Input
                  id="mcp-key-name"
                  maxLength={64}
                  placeholder="例如：我的笔记本 Claude Code"
                  autoFocus
                />
              </Form.Item>
              <ApiAlert error={createMutation.error} />
            </Form>
          )}
        </Modal>
      )}

      {deleteTarget !== null && (
        <Modal
          title="确认删除 API Key"
          open
          okText="确认删除"
          cancelText="取消"
          okButtonProps={{ danger: true }}
          confirmLoading={deleteMutation.isPending}
          closable={!deleteMutation.isPending}
          mask={{ closable: !deleteMutation.isPending }}
          onCancel={() => {
            if (!deleteMutation.isPending) setDeleteTarget(null)
          }}
          onOk={() => {
            if (deleteTarget) deleteMutation.mutate(deleteTarget.id)
          }}
        >
          <Space orientation="vertical" size={12} style={{ display: 'flex' }}>
            <Typography.Text>
              删除后使用密钥 <Typography.Text strong>{deleteTarget.name}</Typography.Text> 的 AI
              Agent 将立即无法访问系统，确定删除吗？
            </Typography.Text>
            <ApiAlert error={deleteMutation.error} />
          </Space>
        </Modal>
      )}
    </Card>
  )
}
