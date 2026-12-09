import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom'
import {
  Alert,
  Button,
  Card,
  Descriptions,
  Empty,
  Pagination,
  Space,
  Table,
  Tag,
  Typography,
  Upload,
  type UploadProps,
} from 'antd'
import {
  ArrowLeftOutlined,
  DeleteOutlined,
  DownloadOutlined,
  InboxOutlined,
  ReloadOutlined,
} from '@ant-design/icons'
import type { ColumnsType } from 'antd/es/table'
import { blocksCachedData, download } from '../../shared/api/http'
import { ApiAlert, CenterSpin, PageHeader, useDocumentTitle } from '../../shared/ui'
import { formatSize, formatTime, validateFile } from '../../shared/files'
import { useSession } from '../auth/session'
import { handbookApi } from './api'
import type { HandbookInspection, HandbookMaterial, HandbookResult } from './contracts'
import {
  checkedMaterials,
  materialNames,
  needsPolling,
  outcomeText,
  statusText,
} from './handbook-state'
import './handbooks.css'

export function HandbookUploadForm() {
  const [file, setFile] = useState<File | null>(null)
  const [validation, setValidation] = useState<string | null>(null)
  const client = useQueryClient()
  const navigate = useNavigate()
  const upload = useMutation({ mutationFn: handbookApi.upload })

  const beforeUpload: UploadProps['beforeUpload'] = (next, files) => {
    if (upload.isPending) return Upload.LIST_IGNORE
    upload.reset()
    const error = files.length !== 1 ? '每次只能提交一份合订手册。' : validateFile(next, 'docx')
    setValidation(error)
    setFile(error ? null : next)
    return false
  }

  function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!file || validation || upload.isPending) return
    upload.mutate(file, {
      onSuccess: (inspection) => {
        client.setQueryData(['handbook', inspection.id], inspection)
        void client.invalidateQueries({ queryKey: ['handbooks'] })
        navigate(`/handbooks/${inspection.id}`)
      },
    })
  }

  return (
    <Card
      title="上传合订手册"
      size="small"
      className="handbook-upload"
      style={{ marginBottom: 16 }}
    >
      <Typography.Paragraph type="secondary">
        检查任务书和开题报告。支持一份 .docx 文件，最大 50 MB。
      </Typography.Paragraph>
      <form onSubmit={submit} aria-label="提交论文手册">
        <label className="sr-only" htmlFor="handbook-file">
          选择合订手册
        </label>
        <Upload.Dragger
          id="handbook-file"
          accept=".docx"
          multiple={false}
          maxCount={1}
          disabled={upload.isPending}
          beforeUpload={beforeUpload}
          fileList={
            file
              ? [
                  {
                    uid: file.name,
                    name: file.name,
                    size: file.size,
                    status: 'done',
                  },
                ]
              : []
          }
          onRemove={() => {
            if (upload.isPending) return false
            setFile(null)
            setValidation(null)
            upload.reset()
            return true
          }}
        >
          <p className="ant-upload-drag-icon">
            <InboxOutlined />
          </p>
          <p className="ant-upload-text">选择合订手册或拖放到此处</p>
          <p className="ant-upload-hint">每次上传保留独立的检查记录。</p>
        </Upload.Dragger>
        <ApiAlert error={validation ?? upload.error} />
        <Space style={{ marginTop: 16 }}>
          <Button
            type="primary"
            htmlType="submit"
            aria-label={upload.isPending ? '正在上传，请稍候…' : '检查手册'}
            loading={upload.isPending}
            disabled={!file || !!validation || upload.isPending}
          >
            {upload.isPending ? '正在上传，请稍候…' : '检查手册'}
          </Button>
          {file && (
            <Button
              icon={<DeleteOutlined aria-hidden="true" />}
              disabled={upload.isPending}
              onClick={() => {
                setFile(null)
                setValidation(null)
                upload.reset()
              }}
            >
              移除
            </Button>
          )}
        </Space>
      </form>
    </Card>
  )
}

function HandbookStatusTag({ inspection }: { inspection: HandbookInspection }) {
  const color = needsPolling(inspection.status)
    ? 'processing'
    : inspection.status === 'SUCCESS'
      ? 'success'
      : inspection.status === 'FAILED'
        ? 'error'
        : 'default'
  return <Tag color={color}>{statusText(inspection.status)}</Tag>
}

export function HandbookList({ studentId }: { studentId?: string }) {
  const [params, setParams] = useSearchParams()
  const rawPage = Number(params.get('handbookPage'))
  const page = Number.isSafeInteger(rawPage) && rawPage > 0 ? rawPage : 1
  const list = useQuery({
    queryKey: ['handbooks', studentId ?? 'mine', page],
    queryFn: ({ signal }) => handbookApi.list(page, signal, studentId),
    refetchInterval: (query) =>
      query.state.data?.items.some((item) => needsPolling(item.status)) ? 4000 : false,
  })

  if (blocksCachedData(list.error)) {
    return <ApiAlert error={list.error} retry={() => void list.refetch()} />
  }
  const columns: ColumnsType<HandbookInspection> = [
    {
      title: '文件名',
      dataIndex: 'originalFilename',
      key: 'filename',
      render: (value: string) => <span className="handbook-filename">{value}</span>,
    },
    {
      title: '提交时间',
      dataIndex: 'createdAt',
      key: 'createdAt',
      width: 180,
      render: (value: string) => formatTime(value),
    },
    {
      title: '处理状态与结果',
      key: 'status',
      render: (_value, item) => (
        <Space orientation="vertical" size={2}>
          <HandbookStatusTag inspection={item} />
          {item.status === 'SUCCESS' && (
            <Typography.Text type="secondary">{outcomeText(item.result)}</Typography.Text>
          )}
          {item.status === 'FAILED' && (
            <Typography.Text type="secondary">
              {item.errorMessage || '处理未完成，请重新上传手册。'}
            </Typography.Text>
          )}
        </Space>
      ),
    },
    {
      title: '操作',
      key: 'actions',
      width: 90,
      render: (_value, item) => (
        <Link to={`/handbooks/${item.id}`} aria-label={`查看手册 ${item.originalFilename}`}>
          查看
        </Link>
      ),
    },
  ]

  return (
    <Card
      role="region"
      className="handbook-list"
      size="small"
      title="手册检查记录"
      extra={
        <Button
          icon={<ReloadOutlined aria-hidden="true" />}
          onClick={() => void list.refetch()}
          loading={list.isFetching}
        >
          刷新手册记录
        </Button>
      }
      aria-label="手册检查记录"
    >
      {list.error && list.data && (
        <Alert
          type="warning"
          showIcon
          title="刷新失败，当前显示的是上次加载的手册记录，状态可能已过期。"
          style={{ marginBottom: 12 }}
        />
      )}
      {list.error && !list.data && (
        <ApiAlert error={list.error} retry={() => void list.refetch()} />
      )}
      <Table<HandbookInspection>
        rowKey="id"
        aria-label="手册检查记录表格"
        loading={list.isPending}
        columns={columns}
        dataSource={list.data?.items ?? []}
        pagination={false}
        locale={{ emptyText: <Empty description="还没有手册检查记录。" /> }}
        scroll={{ x: 680 }}
      />
      {list.data && list.data.total > list.data.size && (
        <Pagination
          current={page}
          pageSize={list.data.size}
          total={list.data.total}
          showSizeChanger={false}
          itemRender={(_page, type, original) => {
            if (type !== 'prev' && type !== 'next') return original
            return (
              <button
                type="button"
                aria-label={type === 'prev' ? '上一页' : '下一页'}
                disabled={
                  type === 'prev'
                    ? page <= 1
                    : page * (list.data?.size ?? 20) >= (list.data?.total ?? 0)
                }
              >
                {type === 'prev' ? '‹' : '›'}
              </button>
            )
          }}
          onChange={(nextPage) => {
            const next = new URLSearchParams(params)
            if (nextPage === 1) next.delete('handbookPage')
            else next.set('handbookPage', String(nextPage))
            setParams(next)
          }}
          style={{ marginTop: 16, textAlign: 'right' }}
        />
      )}
    </Card>
  )
}

function materialOutcome(material: HandbookMaterial): string {
  if (material.recognition === 'NOT_FOUND') return '未能识别材料'
  if (material.recognition === 'AMBIGUOUS') return '材料范围无法确定'
  if (material.coverage !== 'CHECKED') return '检查未完成'
  if (material.problemCount) return `发现 ${material.problemCount} 个问题`
  if (material.issues.some((issue) => issue.status === 'REVIEW')) return '部分内容无法确认'
  return '未发现问题'
}

const issueStatus = {
  PASS: '符合要求',
  FAIL: '发现问题',
  REVIEW: '无法确认',
  NOT_APPLICABLE: '不适用',
}

export function HandbookResults({ result }: { result: HandbookResult | null }) {
  const materials = checkedMaterials(result)
  return (
    <section className="handbook-results" aria-label="任务书与开题报告检查结果">
      <PageHeader title={outcomeText(result)} />
      {!materials ? (
        <Alert type="error" showIcon title="检查结果暂时无法读取，请刷新状态后再查看。" />
      ) : (
        <Space orientation="vertical" size={16} style={{ display: 'flex' }}>
          {materials.map((material) => (
            <Card
              role="article"
              size="small"
              title={
                <Typography.Title level={3} style={{ margin: 0, fontSize: 16 }}>
                  {materialNames[material.type]}
                </Typography.Title>
              }
              key={material.type}
            >
              <Typography.Paragraph strong>{materialOutcome(material)}</Typography.Paragraph>
              {material.issues.length > 0 && (
                <ul className="handbook-issues">
                  {material.issues.map((issue, index) => (
                    <li key={`${issue.ruleCode}-${index}`}>
                      <Typography.Text strong>{issue.ruleName}</Typography.Text>
                      <Typography.Text type="secondary">
                        {' '}
                        · {issueStatus[issue.status]}
                      </Typography.Text>
                      <Typography.Paragraph style={{ marginBottom: 0 }}>
                        {issue.message}
                      </Typography.Paragraph>
                      {issue.location && (
                        <Typography.Text type="secondary">位置：{issue.location}</Typography.Text>
                      )}
                    </li>
                  ))}
                </ul>
              )}
            </Card>
          ))}
        </Space>
      )}
    </section>
  )
}

export function StudentHandbooksPage() {
  useDocumentTitle('论文手册')
  return (
    <>
      <PageHeader title="论文手册" description="上传合订手册，检查任务书和开题报告。" />
      <HandbookUploadForm />
      <HandbookList />
    </>
  )
}

export function HandbookDetailPage() {
  const { id = '' } = useParams()
  const { user } = useSession()
  const detail = useQuery({
    queryKey: ['handbook', id],
    queryFn: ({ signal }) => handbookApi.get(id, signal),
    refetchInterval: (query) =>
      query.state.data && needsPolling(query.state.data.status) ? 3000 : false,
  })
  const fileDownload = useMutation({
    mutationFn: (name: string) =>
      download(`/handbook-inspections/${encodeURIComponent(id)}/original`, name),
  })
  useDocumentTitle('手册检查详情')
  const data = blocksCachedData(detail.error) ? undefined : detail.data
  if (detail.isPending) return <CenterSpin tip="正在读取手册检查记录…" />
  const back =
    user?.role === 'TEACHER' || (user?.role === 'ADMIN' && user.collegeCode)
      ? data
        ? `/teacher/students/${encodeURIComponent(data.studentId)}`
        : '/teacher/students'
      : '/student/handbooks'

  return (
    <div className="handbook-detail">
      <Link to={back}>
        <Button icon={<ArrowLeftOutlined aria-hidden="true" />}>返回手册记录</Button>
      </Link>
      <PageHeader
        title="手册检查详情"
        description={data?.originalFilename}
        extra={
          <Button
            icon={<ReloadOutlined aria-hidden="true" />}
            onClick={() => void detail.refetch()}
            loading={detail.isFetching}
          >
            刷新手册状态
          </Button>
        }
      />
      <ApiAlert error={detail.error} retry={() => void detail.refetch()} />
      {detail.error && data && (
        <Alert
          type="warning"
          showIcon
          title="刷新失败，以下为上次获取的状态，可能已过期。"
          style={{ marginBottom: 16 }}
        />
      )}
      {data && (
        <>
          <Card size="small" title="处理状态">
            <Space style={{ marginBottom: 16 }}>
              <HandbookStatusTag inspection={data} />
              {needsPolling(data.status) && (
                <Typography.Text type="secondary">
                  页面会自动更新检查进度，可离开后再查看。
                </Typography.Text>
              )}
            </Space>
            <Descriptions column={{ xs: 1, sm: 2 }} size="small">
              <Descriptions.Item label="提交时间">{formatTime(data.createdAt)}</Descriptions.Item>
              <Descriptions.Item label="文件大小">{formatSize(data.fileSize)}</Descriptions.Item>
              <Descriptions.Item label="完成时间">{formatTime(data.completedAt)}</Descriptions.Item>
              <Descriptions.Item label="检查记录">{data.id}</Descriptions.Item>
            </Descriptions>
            {data.status === 'FAILED' && (
              <Space orientation="vertical" style={{ display: 'flex', marginTop: 16 }}>
                <ApiAlert
                  error={data.errorMessage || '本次处理未完成，请重新上传手册或联系管理员。'}
                />
                {user?.role === 'STUDENT' && (
                  <Link to="/student/handbooks">
                    <Button type="primary">重新上传手册</Button>
                  </Link>
                )}
              </Space>
            )}
            {data.canDownloadOriginal && (
              <Space orientation="vertical" style={{ display: 'flex', marginTop: 16 }}>
                <Button
                  icon={<DownloadOutlined aria-hidden="true" />}
                  loading={fileDownload.isPending}
                  onClick={() => fileDownload.mutate(data.originalFilename)}
                >
                  下载原始手册
                </Button>
                <ApiAlert error={fileDownload.error} />
              </Space>
            )}
          </Card>
          {data.status === 'SUCCESS' && (
            <div style={{ marginTop: 16 }}>
              <HandbookResults result={data.result} />
            </div>
          )}
        </>
      )}
    </div>
  )
}
