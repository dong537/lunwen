import { api } from '../../shared/api/http'
import type { College, McpApiKey, User } from '../../shared/api/contracts'

export const authApi = {
  colleges: (signal?: AbortSignal) => api<College[]>('/auth/colleges', { signal }),
  login: (input: { username: string; password: string; collegeCode: string | null }) =>
    api<User>('/auth/login', { method: 'POST', json: input }),
}

export const mcpKeyApi = {
  list: (signal?: AbortSignal) => api<McpApiKey[]>('/mcp-keys', { signal }),
  create: (name: string) => api<McpApiKey>('/mcp-keys', { method: 'POST', json: { name } }),
  remove: (id: string) => api<void>(`/mcp-keys/${encodeURIComponent(id)}`, { method: 'DELETE' }),
}
