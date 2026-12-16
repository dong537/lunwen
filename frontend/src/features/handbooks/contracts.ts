export type HandbookStatus = 'PENDING' | 'PROCESSING' | 'SUCCESS' | 'FAILED'
export type MaterialType = 'TASK_ASSIGNMENT' | 'PROPOSAL'
export interface HandbookIssue {
  ruleCode: string
  ruleName: string
  status: 'PASS' | 'FAIL' | 'REVIEW' | 'NOT_APPLICABLE'
  message: string
  location: string
}
export interface HandbookMaterial {
  type: MaterialType
  name: string
  recognition: 'FOUND' | 'NOT_FOUND' | 'AMBIGUOUS'
  coverage: 'CHECKED' | 'UNAVAILABLE'
  problemCount: number | null
  issues: HandbookIssue[]
}
export interface HandbookResult {
  schemaVersion: '1.0'
  rulesetVersion: string
  overall: 'HAS_ISSUES' | 'NO_ISSUES_IN_CHECKED_SCOPE' | 'INCOMPLETE'
  problemCount: number
  reviewCount: number
  materials: HandbookMaterial[]
}
export interface HandbookInspection {
  id: string
  studentId: string
  canDownloadOriginal: boolean
  canDownloadMarked: boolean
  originalFilename: string
  fileSize: number
  sha256: string
  status: HandbookStatus
  createdAt: string
  startedAt: string | null
  completedAt: string | null
  errorCode: string | null
  errorMessage: string | null
  result: HandbookResult | null
}
