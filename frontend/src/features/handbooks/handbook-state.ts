import type { HandbookMaterial, HandbookResult } from './contracts'

const materialTypes = ['TASK_ASSIGNMENT', 'PROPOSAL'] as const
export const materialNames = { TASK_ASSIGNMENT: '任务书', PROPOSAL: '开题报告' }

export function needsPolling(status: string): boolean {
  return status === 'PENDING' || status === 'PROCESSING'
}

export function statusText(status: string): string {
  switch (status) {
    case 'PENDING':
      return '等待处理'
    case 'PROCESSING':
      return '正在检查'
    case 'SUCCESS':
      return '处理完成'
    case 'FAILED':
      return '处理未完成'
    default:
      return '状态暂不可用'
  }
}

export function checkedMaterials(result: HandbookResult | null): HandbookMaterial[] | null {
  if (
    !result ||
    result.schemaVersion !== '1.0' ||
    result.rulesetVersion !== 'handbook-2026-12-v1' ||
    !Array.isArray(result.materials) ||
    result.materials.length !== 2
  )
    return null
  if (!['HAS_ISSUES', 'NO_ISSUES_IN_CHECKED_SCOPE', 'INCOMPLETE'].includes(result.overall))
    return null
  if (
    ![result.problemCount, result.reviewCount].every(
      (count) => Number.isSafeInteger(count) && count >= 0,
    )
  )
    return null
  const materials: HandbookMaterial[] = []
  let failCount = 0
  let reviewCount = 0
  for (const type of materialTypes) {
    const candidates = result.materials.filter((material) => material?.type === type)
    if (candidates.length !== 1) return null
    const material = candidates[0]
    if (typeof material.name !== 'string' || !material.name.trim()) return null
    if (
      !['FOUND', 'NOT_FOUND', 'AMBIGUOUS'].includes(material.recognition) ||
      !['CHECKED', 'UNAVAILABLE'].includes(material.coverage) ||
      !Array.isArray(material.issues) ||
      material.issues.length === 0
    )
      return null
    if (
      material.problemCount !== null &&
      (!Number.isSafeInteger(material.problemCount) || material.problemCount < 0)
    )
      return null
    if (
      material.issues.some(
        (issue) =>
          !issue ||
          !['PASS', 'FAIL', 'REVIEW', 'NOT_APPLICABLE'].includes(issue.status) ||
          ![issue.ruleCode, issue.ruleName, issue.message, issue.location].every(
            (value) => typeof value === 'string' && value.trim(),
          ),
      )
    )
      return null
    if (new Set(material.issues.map((issue) => issue.ruleCode)).size !== material.issues.length)
      return null
    const failures = material.issues.filter((issue) => issue.status === 'FAIL').length
    if (material.recognition === 'FOUND') {
      if (material.coverage !== 'CHECKED' || material.problemCount !== failures) return null
    } else if (
      material.coverage !== 'UNAVAILABLE' ||
      material.problemCount !== null ||
      material.issues.some((issue) => issue.status !== 'REVIEW')
    )
      return null
    failCount += failures
    reviewCount += material.issues.filter((issue) => issue.status === 'REVIEW').length
    materials.push(material)
  }
  if (failCount !== result.problemCount || reviewCount !== result.reviewCount) return null
  const complete = materials.every(
    (material) => material.recognition === 'FOUND' && material.coverage === 'CHECKED',
  )
  const expectedOverall = !complete
    ? 'INCOMPLETE'
    : failCount > 0
      ? 'HAS_ISSUES'
      : 'NO_ISSUES_IN_CHECKED_SCOPE'
  if (result.overall !== expectedOverall) return null
  return materials
}

export function outcomeText(result: HandbookResult | null): string {
  const materials = checkedMaterials(result)
  if (!result || !materials) return '检查结果暂不可用'
  if (
    result.overall === 'INCOMPLETE' ||
    materials.some((item) => item.recognition !== 'FOUND' || item.coverage !== 'CHECKED')
  )
    return '检查不完整'
  if (result.overall === 'HAS_ISSUES') return `发现 ${result.problemCount} 个问题`
  if (result.reviewCount > 0) return `未发现明确问题，${result.reviewCount} 项无法确认`
  return '任务书和开题报告未发现问题'
}
