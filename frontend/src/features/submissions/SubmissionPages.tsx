import { useEffect, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useParams } from 'react-router-dom'
import { Alert, Button, Card, Empty, Table, Tag, Tooltip } from 'antd'
import {
  ArrowLeftOutlined,
  CheckOutlined,
  CloseOutlined,
  DownloadOutlined,
  ReloadOutlined,
} from '@ant-design/icons'
import type { ColumnsType } from 'antd/es/table'
import type { Submission } from '../../shared/api/contracts'
import { blocksCachedData, download, openDownloadUrl } from '../../shared/api/http'
import { ApiAlert, CenterSpin, useDocumentTitle, useSetCrumbText } from '../../shared/ui'
import { formatSize, formatTime } from '../../shared/files'
import { FlowCard } from '../student/FlowCard'
import '../student/student.css'
import { submissionApi } from './api'
import { isUploadFailed, needsPolling, outcomeText } from './submission-state'
import { canGuideStudents, useSession } from '../auth/session'

function StatusTag({ submission }: { submission: Submission }) {
  const color = isUploadFailed(submission)
    ? 'default'
    : submission.status === 'PENDING'
      ? submission.uploadReserved
        ? 'processing'
        : 'default'
      : submission.status === 'SUCCESS'
        ? submission.problemCount === null
          ? 'processing'
          : submission.problemCount === 0
            ? 'success'
            : 'error'
        : submission.status === 'FAILED'
          ? 'error'
          : submission.status === 'PROCESSING'
            ? 'processing'
            : 'default'
  return <Tag color={color}>{outcomeText(submission)}</Tag>
}

type StepState = 'done' | 'active' | 'wait' | 'fail'

type StepItem = { key: string; label: string; note: string; state: StepState }

function finishStep(data: Submission, uploadFailed: boolean): StepItem {
  if (data.status === 'SUCCESS')
    return { key: 'finish', label: '审核完成', note: '已生成批注论文与检查报告', state: 'done' }
  if (uploadFailed)
    return { key: 'finish', label: '审核未开始', note: '未生成批注，请重新提交', state: 'wait' }
  if (data.status === 'FAILED')
    return { key: 'finish', label: '审核中断', note: '本次审核中断，未生成批注', state: 'fail' }
  if (data.status === 'PROCESSING')
    return { key: 'finish', label: '审核进行中', note: '正在生成批注与检查报告', state: 'active' }
  return { key: 'finish', label: '待审核', note: '等待进入审核', state: 'wait' }
}

function listColumns(showTeacherApproval: boolean): ColumnsType<Submission> {
  return [
    {
      title: '提交次数',
      dataIndex: 'submissionNumber',
      key: 'submissionNumber',
      width: 76,
      render: (value: number) => `第 ${value} 次`,
    },
    {
      title: '文件名',
      dataIndex: 'originalFilename',
      key: 'originalFilename',
      ellipsis: { showTitle: false },
      render: (value: string) => (
        <Tooltip title={value} placement="topLeft" mouseEnterDelay={0.3}>
          {value}
        </Tooltip>
      ),
    },
    {
      title: '提交时间',
      dataIndex: 'createdAt',
      key: 'createdAt',
      width: 170,
      responsive: ['sm'],
      render: (value: string) => formatTime(value),
    },
    {
      title: '审核结果',
      dataIndex: 'status',
      key: 'status',
      width: 110,
      responsive: ['sm'],
      render: (_: unknown, record: Submission) => <StatusTag submission={record} />,
    },
    ...(showTeacherApproval
      ? [
          {
            title: '教师审核',
            dataIndex: 'teacherApproved',
            key: 'teacherApproved',
            width: 112,
            responsive: ['sm'] as 'sm'[],
            render: (_: unknown, record: Submission) =>
              record.teacherApproved ? <Tag color="success">已通过</Tag> : <Tag>待审核</Tag>,
          },
        ]
      : []),
    {
      title: '操作',
      key: 'action',
      width: 48,
      render: (_: unknown, record: Submission) => (
        <Link to={`/submissions/${record.id}`}>查看</Link>
      ),
    },
  ]
}

export function SubmissionList({
  studentId,
  pageSize = 20,
  fixedHeight = false,
}: {
  studentId?: string
  pageSize?: number
  fixedHeight?: boolean
}) {
  const [page, setPage] = useState(1)
  const { user } = useSession()
  const columns = listColumns(Boolean(studentId && user?.role === 'TEACHER'))
  const list = useQuery({
    queryKey: ['submissions', studentId ?? 'mine', page, pageSize],
    queryFn: ({ signal }) => submissionApi.list(page, signal, studentId, pageSize),
    refetchInterval: (query) =>
      query.state.data?.items.some((item) => needsPolling(item.status)) ? 4000 : false,
  })
  if (blocksCachedData(list.error))
    return <ApiAlert error={list.error} retry={() => void list.refetch()} />
  return (
    <Card
      title="提交记录"
      className="table-card"
      style={fixedHeight ? { minHeight: 606 } : undefined}
      extra={
        <Button
          type="text"
          icon={<ReloadOutlined />}
          loading={list.isFetching}
          onClick={() => void list.refetch()}
        >
          刷新记录
        </Button>
      }
    >
      {list.isPending && <CenterSpin />}
      <ApiAlert error={list.error} retry={() => void list.refetch()} />
      {list.data && (
        <Table<Submission>
          rowKey="id"
          size="small"
          columns={columns}
          dataSource={list.data.items}
          tableLayout="fixed"
          pagination={{
            current: page,
            pageSize,
            total: list.data.total,
            showTotal: (total) => `共 ${total} 条`,
            showQuickJumper: true,
            onChange: setPage,
          }}
          locale={{ emptyText: <Empty description="还没有提交记录。" /> }}
        />
      )}
    </Card>
  )
}

/** 审核结论横幅：先看结论，再看下一步该做什么。 */
function renderBanner(data: Submission) {
  if (data.status === 'FAILED')
    return isUploadFailed(data) ? (
      <div className="sd-fail">
        <strong>论文未上传成功</strong>
        <p>{data.errorMessage || '请重新上传论文；若多次失败，请联系管理员。'}</p>
      </div>
    ) : (
      <div className="sd-fail">
        <strong>本次审核未完成</strong>
        <p>{data.errorMessage || '请重新提交论文；若多次失败，请联系管理员。'}</p>
      </div>
    )
  if (data.status === 'PENDING')
    return (
      <div className="sd-banner is-run">
        <span className="sd-banner-state">
          {data.uploadReserved ? '上传中' : '排队中'}
          <span className="sd-dots" aria-hidden="true">
            <i />
            <i />
            <i />
          </span>
        </span>
        <p>
          {data.uploadReserved
            ? '文件正在上传，完成后自动进入审核，页面会自动刷新。'
            : '已进入审核队列，等待开始检测；页面每 3 秒自动刷新一次。'}
        </p>
      </div>
    )
  if (data.status === 'PROCESSING')
    return (
      <div className="sd-banner is-run">
        <span className="sd-banner-state">
          审核中
          <span className="sd-dots" aria-hidden="true">
            <i />
            <i />
            <i />
          </span>
        </span>
        <p>{'正在核对格式规则，完成后自动显示问题数量；页面每 3 秒自动刷新一次。'}</p>
      </div>
    )
  if (data.problemCount === 0)
    return (
      <div className="sd-banner is-ok">
        <div className="sd-hero-num">
          <b>0</b>
          <span>处问题</span>
        </div>
        <p>{'本次审核未发现格式问题，格式已符合模板要求。'}</p>
      </div>
    )
  if (data.problemCount === null)
    return (
      <div className="sd-banner is-run">
        <div className="sd-hero-num">
          <b>—</b>
          <span>统计暂不可用</span>
        </div>
        <p>{'审核已完成，但问题统计暂不可用；请下载批注论文查看具体修改建议，或刷新页面重试。'}</p>
      </div>
    )
  return (
    <div className="sd-banner">
      <div className="sd-hero-num">
        <b>{data.problemCount}</b>
        <span>处待修改</span>
      </div>
      <p>
        本次审核共发现 <b>{`${data.problemCount} 个格式问题`}</b>
        {
          '，下载批注论文可在 Word 中直接定位到每一处修改建议；修改完成后回到「我的论文」重新提交即可。'
        }
      </p>
    </div>
  )
}

export function SubmissionDetailPage() {
  const { id = '' } = useParams()
  const { user } = useSession()
  const client = useQueryClient()
  const detail = useQuery({
    queryKey: ['submission', id],
    queryFn: ({ signal }) => submissionApi.get(id, signal),
    refetchInterval: (query) =>
      query.state.data && needsPolling(query.state.data.status) ? 3000 : false,
  })
  const mode = useQuery({
    queryKey: ['transfer-mode'],
    queryFn: ({ signal }) => submissionApi.transferMode(signal),
    staleTime: 5 * 60 * 1000,
    retry: false,
  })
  const fileDownload = useMutation({
    mutationFn: async ({
      kind,
      name,
    }: {
      kind: 'original' | 'marked' | 'report'
      name: string
    }) => {
      if (mode.data === 'direct') {
        const ticket = await submissionApi.downloadUrl(id, kind)
        openDownloadUrl(ticket.url)
        return
      }
      await download(`/submissions/${encodeURIComponent(id)}/files/${kind}`, name)
    },
  })
  const teacherApproval = useMutation({
    mutationFn: (approved: boolean) => submissionApi.setTeacherApproval(id, approved),
    retry: false,
    onSuccess: async (updated) => {
      client.setQueryData(['submission', id], updated)
      await client.invalidateQueries({ queryKey: ['submissions'] })
    },
  })
  const data = blocksCachedData(detail.error) ? undefined : detail.data
  const crumb = data ? `第 ${data.submissionNumber} 次提交` : null
  useDocumentTitle(crumb ?? '提交详情')
  const setCrumbText = useSetCrumbText()
  useEffect(() => {
    setCrumbText(crumb)
    return () => setCrumbText(null)
  }, [crumb, setCrumbText])
  if (detail.isPending) return <CenterSpin tip="正在读取提交记录…" />
  const back = canGuideStudents(user)
    ? data
      ? `/teacher/students/${data.studentId}`
      : '/teacher/students'
    : '/student/submissions'
  const uploadFailed = data ? isUploadFailed(data) : false
  const steps: StepItem[] = data
    ? [
        {
          key: 'submit',
          label: uploadFailed || data.uploadReserved ? '上传论文' : '提交论文',
          note: data.uploadReserved
            ? '文件上传中，完成后自动进入审核'
            : uploadFailed
              ? '文件未上传完成'
              : '原文件已保存并登记版本',
          state: data.uploadReserved ? 'active' : uploadFailed ? 'fail' : 'done',
        },
        {
          key: 'review',
          label: '开始审核',
          note: data.startedAt
            ? '进入格式规则检测'
            : uploadFailed
              ? '未进入检测队列'
              : '等待进入检测队列',
          state: data.startedAt ? 'done' : 'wait',
        },
        finishStep(data, uploadFailed),
      ]
    : []

  return (
    <div className="sd-page">
      <header className="sd-head">
        <div className="sd-head-main">
          <Link className="sd-back" to={back} title="返回提交列表" aria-label="返回提交列表">
            <ArrowLeftOutlined />
          </Link>
          <div className="sd-head-text">
            <h1 className="sd-title">{crumb ?? '提交详情'}</h1>
          </div>
        </div>
        <button type="button" className="sd-ghost" onClick={() => void detail.refetch()}>
          <ReloadOutlined spin={detail.isFetching} />
          刷新状态
        </button>
      </header>

      <ApiAlert error={detail.error} retry={() => void detail.refetch()} />
      {detail.isError && data && (
        <Alert
          type="warning"
          showIcon
          style={{ marginTop: 12 }}
          title="刷新未成功，以下为上次获取的状态。任务状态以刷新后的结果为准。"
        />
      )}

      {data && (
        <div className="sd-stack">
          <section className="sd-card sd-a" aria-label="本次提交的文件">
            <div className="sd-a-top">
              <div className="sd-a-main">
                <span className="mp-file-icon" aria-hidden="true">
                  W
                </span>
                <div className="sd-file-main">
                  <div className="sd-file-name" title={data.originalFilename}>
                    {data.originalFilename}
                  </div>
                </div>
              </div>
              <div className="sd-a-actions">
                {data.canDownloadOriginal && (
                  <button
                    type="button"
                    className="sd-btn"
                    disabled={fileDownload.isPending}
                    onClick={() =>
                      fileDownload.mutate({ kind: 'original', name: data.originalFilename })
                    }
                  >
                    <DownloadOutlined />
                    下载原始论文
                  </button>
                )}
                {data.status === 'SUCCESS' && data.canDownloadReport && (
                  <button
                    type="button"
                    className="sd-btn"
                    disabled={fileDownload.isPending}
                    onClick={() =>
                      fileDownload.mutate({
                        kind: 'report',
                        name: data.originalFilename.replace(/\.docx$/i, '-检查报告.docx'),
                      })
                    }
                  >
                    <DownloadOutlined />
                    下载检查报告
                  </button>
                )}
                {data.status === 'SUCCESS' && data.canDownloadMarked && (
                  <button
                    type="button"
                    className="sd-btn sd-btn-primary"
                    disabled={fileDownload.isPending}
                    onClick={() =>
                      fileDownload.mutate({
                        kind: 'marked',
                        name: data.originalFilename.replace(/\.docx$/i, '.marked.docx'),
                      })
                    }
                  >
                    <DownloadOutlined />
                    下载批注论文
                  </button>
                )}
              </div>
            </div>

            <ApiAlert error={fileDownload.error} />

            <dl className="sd-a-facts">
              <div>
                <dt>提交时间</dt>
                <dd>{formatTime(data.createdAt)}</dd>
              </div>
              <div>
                <dt>文件大小</dt>
                <dd>{formatSize(data.fileSize)}</dd>
              </div>
              <div>
                <dt>{data.status === 'SUCCESS' ? '审核完成时间' : '结束时间'}</dt>
                <dd>{data.finishedAt ? formatTime(data.finishedAt) : '—'}</dd>
              </div>
            </dl>
          </section>

          <section className="sd-card sd-b">
            <header className="sd-card-head">
              <h2>审核结果</h2>
            </header>
            <div role="status">{renderBanner(data)}</div>
            <ol className="tl">
              {steps.map((step) => (
                <li
                  key={step.key}
                  className={step.state === 'done' ? 'tl-row' : `tl-row is-${step.state}`}
                >
                  <span className="tl-dot">
                    {step.state === 'done' ? (
                      <CheckOutlined />
                    ) : step.state === 'fail' ? (
                      <CloseOutlined />
                    ) : null}
                  </span>
                  <div className="tl-txt">
                    <b>{step.label}</b>
                    <i>{step.note}</i>
                  </div>
                </li>
              ))}
            </ol>
          </section>
          {user?.role === 'TEACHER' && (
            <section className="sd-card" aria-label="教师审核状态">
              <header className="sd-card-head">
                <h2>教师审核</h2>
              </header>
              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                  gap: 12,
                  flexWrap: 'wrap',
                }}
              >
                <div>
                  <Tag color={data.teacherApproved ? 'success' : 'default'}>
                    {data.teacherApproved ? '已审核通过' : '尚未通过'}
                  </Tag>
                  {data.teacherApprovedAt && (
                    <span>通过时间：{formatTime(data.teacherApprovedAt)}</span>
                  )}
                  {data.status !== 'SUCCESS' && (
                    <span style={{ color: 'var(--ant-color-text-secondary)' }}>
                      自动检查完成后可审核通过
                    </span>
                  )}
                </div>
                {data.status === 'SUCCESS' && (
                  <Button
                    type={data.teacherApproved ? 'default' : 'primary'}
                    loading={teacherApproval.isPending}
                    disabled={teacherApproval.isPending}
                    onClick={() => teacherApproval.mutate(!data.teacherApproved)}
                  >
                    {data.teacherApproved ? '撤销通过' : '审核通过'}
                  </Button>
                )}
              </div>
              <ApiAlert error={teacherApproval.error} />
            </section>
          )}
        </div>
      )}

      <FlowCard />
    </div>
  )
}
