import { useEffect, useRef, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useNavigate } from 'react-router-dom'
import { Button, Pagination, Progress, Table, Upload, type UploadProps } from 'antd'
import type { RcFile } from 'antd/es/upload'
import type { ColumnsType } from 'antd/es/table'
import type { Submission } from '../../shared/api/contracts'
import { ApiError, download, openDownloadUrl } from '../../shared/api/http'
import { ApiAlert, CenterSpin, useDocumentTitle } from '../../shared/ui'
import { formatTime, validateFile } from '../../shared/files'
import { submissionApi } from '../submissions/api'
import { isUploadFailed, needsPolling, outcomeText } from '../submissions/submission-state'
import { FlowCard } from './FlowCard'

const PAGE_SIZE = 10

function fetchPage(p: number) {
  return ({ signal }: { signal: AbortSignal }) =>
    submissionApi.list(p, signal, undefined, PAGE_SIZE)
}

function expiresSoon(value: string): boolean {
  return new Date(value).getTime() - Date.now() < 60_000
}

/** 审核结果徽标：待修改 N 处 / 已通过 / 审核失败 / 排队中 / 上传中 / 上传失败 */
function ProblemPill({ submission }: { submission: Submission }) {
  const { status, problemCount } = submission
  const tone = isUploadFailed(submission)
    ? 'is-muted'
    : status === 'PENDING'
      ? submission.uploadReserved
        ? 'is-run'
        : 'is-pending'
      : status === 'FAILED'
        ? 'is-error'
        : status !== 'SUCCESS' || problemCount === null
          ? 'is-run'
          : problemCount === 0
            ? 'is-ok'
            : 'is-warn'
  return <span className={`mp-pill ${tone}`}>{outcomeText(submission)}</span>
}

function CloudIcon() {
  return (
    <svg className="mp-drop-icon" viewBox="0 0 24 24" fill="none" aria-hidden="true">
      <path
        d="M7.4 17.6A4.4 4.4 0 0 1 7 8.9a5.6 5.6 0 0 1 10.7 1.1 3.9 3.9 0 0 1-.6 7.6z"
        fill="#dbe9ff"
        stroke="#7ba7ff"
        strokeWidth="1.3"
      />
      <path
        d="M12 16.4V9.8m0 0-2.6 2.6M12 9.8l2.6 2.6"
        stroke="#3f7bfd"
        strokeWidth="1.7"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  )
}

export function MyPaperPage() {
  useDocumentTitle('我的论文')
  const [page, setPage] = useState(1)
  const [file, setFile] = useState<File | null>(null)
  const [validation, setValidation] = useState<string | null>(null)
  const [progress, setProgress] = useState<number | null>(null)
  const [pendingId, setPendingId] = useState<string | null>(null)
  const [uploaded, setUploaded] = useState(false)
  const abortRef = useRef<AbortController | null>(null)
  const mountedRef = useRef(true)
  const client = useQueryClient()
  const navigate = useNavigate()

  const list = useQuery({
    queryKey: ['submissions', 'mine', page, PAGE_SIZE],
    queryFn: fetchPage(page),
    refetchInterval: (query) =>
      query.state.data?.items.some((item) => needsPolling(item.status)) ? 4000 : false,
  })

  const mode = useQuery({
    queryKey: ['transfer-mode'],
    queryFn: ({ signal }) => submissionApi.transferMode(signal),
    staleTime: 5 * 60 * 1000,
    retry: false,
  })
  const direct = mode.data === 'direct'
  const markedDownload = useMutation({
    mutationFn: async (record: Submission) => {
      if (direct) {
        const ticket = await submissionApi.downloadUrl(record.id, 'marked')
        openDownloadUrl(ticket.url)
        return
      }
      await download(
        `/submissions/${encodeURIComponent(record.id)}/files/marked`,
        record.originalFilename.replace(/\.docx$/i, '.marked.docx'),
      )
    },
  })

  useEffect(() => {
    mountedRef.current = true
    return () => {
      mountedRef.current = false
    }
  }, [])

  const items = list.data?.items ?? []
  const total = list.data?.total ?? 0

  // enabled: false 只是禁止发请求，同 key 的列表缓存仍可读，
  // 这是 page=1 时顶部卡片不闪烁的前提，不要删。
  const firstPageQuery = useQuery({
    queryKey: ['submissions', 'mine', 1, PAGE_SIZE],
    queryFn: fetchPage(1),
    enabled: page !== 1,
    refetchInterval: (query) =>
      query.state.data?.items[0] && needsPolling(query.state.data.items[0].status) ? 4000 : false,
  })

  const latest = firstPageQuery.data?.items[0]

  function refreshList() {
    void client.invalidateQueries({ queryKey: ['submissions'] })
  }

  function completeSuccess(submitted: Submission) {
    if (!mountedRef.current) return
    abortRef.current = null
    setPendingId(null)
    setUploaded(false)
    setProgress(null)
    setFile(null)
    client.setQueryData(['submission', submitted.id], submitted)
    refreshList()
    navigate(`/submissions/${submitted.id}`)
  }

  const retry = useMutation({
    mutationFn: (id: string) => submissionApi.completeUpload(id),
    onSuccess: completeSuccess,
    onError: refreshList,
  })

  const upload = useMutation({
    mutationFn: async (selected: File) => {
      if (!direct) {
        const submitted = await submissionApi.upload(selected)
        refreshList()
        return submitted
      }
      setProgress(0)
      const controller = new AbortController()
      abortRef.current = controller
      let ticket = await submissionApi.createUpload(selected.name, selected.size)
      setPendingId(ticket.submissionId)
      if (expiresSoon(ticket.expiresAt))
        ticket = await submissionApi.refreshUpload(ticket.submissionId)
      try {
        await submissionApi.uploadToCos(ticket, selected, setProgress, controller.signal)
      } catch (error) {
        if (!(error instanceof ApiError) || error.status !== 403) throw error
        ticket = await submissionApi.refreshUpload(ticket.submissionId)
        await submissionApi.uploadToCos(ticket, selected, setProgress, controller.signal)
      }
      setUploaded(true)
      const submitted = await submissionApi.completeUpload(ticket.submissionId)
      refreshList()
      return submitted
    },
    onSuccess: completeSuccess,
    onError: refreshList,
  })

  const busy = upload.isPending || retry.isPending

  const beforeUpload: UploadProps['beforeUpload'] = (next) => {
    if (busy) return Upload.LIST_IGNORE
    upload.reset()
    retry.reset()
    setProgress(null)
    setPendingId(null)
    setUploaded(false)
    const error = validateFile(next as File, 'docx')
    setValidation(error)
    if (error) {
      setFile(null)
      return Upload.LIST_IGNORE
    }
    setFile(next as File)
    return false
  }

  function submit(event: FormEvent) {
    event.preventDefault()
    if (busy || mode.isPending || !file || validation) return
    upload.mutate(file)
  }

  const columns: ColumnsType<Submission> = [
    {
      title: '文件名',
      dataIndex: 'originalFilename',
      width: 128,
      render: (value: string, record: Submission) => (
        <div>
          <div style={{ whiteSpace: 'normal', overflowWrap: 'anywhere' }}>{value}</div>
          <div>
            <Link className="mp-view" to={`/submissions/${record.id}`}>
              查看
            </Link>
          </div>
          {record.status === 'SUCCESS' && record.canDownloadMarked && (
            <Button
              type="link"
              size="small"
              style={{ paddingInline: 0, height: 'auto', maxWidth: '100%', whiteSpace: 'normal' }}
              loading={markedDownload.isPending && markedDownload.variables.id === record.id}
              disabled={mode.isPending || markedDownload.isPending}
              onClick={() => markedDownload.mutate(record)}
            >
              下载批注论文
            </Button>
          )}
        </div>
      ),
    },
    {
      title: '提交次数',
      dataIndex: 'submissionNumber',
      width: 104,
      render: (value: number) => <span className="mp-version">第 {value} 次</span>,
    },
    {
      title: '提交时间',
      dataIndex: 'createdAt',
      width: 168,
      render: (value: string) => formatTime(value),
    },
    {
      title: '审核结果',
      dataIndex: 'status',
      width: 148,
      render: (_: unknown, record: Submission) => <ProblemPill submission={record} />,
    },
  ]

  return (
    <div className="mp-page">
      <h1 className="mp-title">我的论文</h1>
      <div className="mp-grid">
        <section className="mp-card mp-upload">
          <header className="mp-card-head">
            <h2>提交新版本</h2>
          </header>

          {latest && (
            <div className="mp-file">
              <span className="mp-file-icon" aria-hidden="true">
                W
              </span>
              <div className="mp-file-main">
                <div className="mp-file-name" title={latest.originalFilename}>
                  {latest.originalFilename}
                </div>
              </div>
              <ProblemPill submission={latest} />
            </div>
          )}

          <form className="mp-form" onSubmit={submit}>
            <Upload.Dragger
              accept=".docx"
              multiple={false}
              maxCount={1}
              className="mp-drop"
              disabled={busy}
              fileList={
                file
                  ? [
                      {
                        uid: file.name,
                        name: file.name,
                        size: file.size,
                        status: 'done',
                      } as RcFile & { status: 'done' },
                    ]
                  : []
              }
              beforeUpload={beforeUpload}
              onRemove={() => {
                if (busy) return false
                setFile(null)
                return true
              }}
            >
              <CloudIcon />
              <p className="mp-drop-text">
                拖拽文件到此处，或 <strong>点击选择文件</strong>
              </p>
              <p className="mp-drop-hint">支持 .docx，最大 50 MB，每次提交都会保留独立记录</p>
            </Upload.Dragger>

            {progress !== null && upload.isPending && (
              <Progress percent={progress} status="active" size="small" />
            )}
            <ApiAlert error={validation ?? upload.error ?? retry.error} />

            <div className="mp-actions">
              {pendingId && !busy && upload.isError && (
                <Button
                  onClick={() => {
                    if (uploaded) retry.mutate(pendingId)
                    else if (file) upload.mutate(file)
                  }}
                >
                  {uploaded ? '重试完成上传' : '重新上传'}
                </Button>
              )}
              <Button
                type="primary"
                htmlType="submit"
                className="mp-submit"
                loading={busy}
                disabled={!file || busy || mode.isPending}
              >
                {busy
                  ? direct && progress !== null
                    ? `正在上传 ${progress}%`
                    : '正在上传…'
                  : '提交新版本'}
              </Button>
            </div>
          </form>
        </section>

        <section className="mp-card mp-records">
          <header className="mp-card-head">
            <h2>提交记录</h2>
          </header>

          {list.isPending && <CenterSpin tip="正在读取提交记录…" />}
          <ApiAlert error={list.error} retry={() => void list.refetch()} />
          <ApiAlert error={markedDownload.error} />

          {list.data && (
            <>
              <Table<Submission>
                className="mp-table"
                rowKey="id"
                columns={columns}
                dataSource={items}
                pagination={false}
                tableLayout="fixed"
                scroll={{ x: 548 }}
                locale={{ emptyText: '还没有提交记录。' }}
              />
              {total > 0 && (
                <div className="mp-pager">
                  <span className="mp-pager-total">共 {total} 条</span>
                  <Pagination
                    size="small"
                    current={page}
                    pageSize={PAGE_SIZE}
                    total={total}
                    onChange={setPage}
                    showSizeChanger={false}
                    hideOnSinglePage={false}
                  />
                </div>
              )}
              <p className="mp-records-foot">点击「查看」可查看批注版论文与检查报告。</p>
            </>
          )}
        </section>
      </div>

      <FlowCard />
    </div>
  )
}
