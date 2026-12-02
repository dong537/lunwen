import type { Page } from '../../shared/api/contracts'
import { api } from '../../shared/api/http'
import type { HandbookInspection } from './contracts'

export const handbookApi = {
  list: (page: number, signal?: AbortSignal, studentId?: string) =>
    api<Page<HandbookInspection>>(
      `${studentId ? `/teacher/students/${encodeURIComponent(studentId)}` : ''}/handbook-inspections?page=${page}&size=20`,
      { signal },
    ),
  get: (id: string, signal?: AbortSignal) =>
    api<HandbookInspection>(`/handbook-inspections/${encodeURIComponent(id)}`, { signal }),
  upload: (file: File) => {
    const body = new FormData()
    body.append('file', file)
    return api<HandbookInspection>('/handbook-inspections', { method: 'POST', body })
  },
}
