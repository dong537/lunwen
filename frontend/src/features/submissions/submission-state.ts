import type { Submission, SubmissionStatus } from '../../shared/api/contracts'

type StateFields = Pick<Submission, 'status' | 'problemCount' | 'uploadReserved' | 'startedAt'>

/**
 * 上传阶段失败：failUpload（PENDING 且 attempts=0）不写 startedAt，审核失败必经 claim 一定有 startedAt。
 * 因此 FAILED + startedAt 为空只可能是上传阶段失败，不要简化成纯 status 判断。
 */
export function isUploadFailed(s: Pick<Submission, 'status' | 'startedAt'>): boolean {
  return s.status === 'FAILED' && !s.startedAt
}

export function outcomeText(s: StateFields): string {
  if (isUploadFailed(s)) return '上传失败'
  switch (s.status) {
    case 'PENDING':
      return s.uploadReserved ? '上传中' : '排队中'
    case 'PROCESSING':
      return '审核中'
    case 'FAILED':
      return '审核失败'
    case 'SUCCESS':
      return s.problemCount === null
        ? '统计暂不可用'
        : s.problemCount === 0
          ? '已通过'
          : `待修改 ${s.problemCount} 处`
  }
}

export function needsPolling(status: SubmissionStatus): boolean {
  return status === 'PENDING' || status === 'PROCESSING'
}
