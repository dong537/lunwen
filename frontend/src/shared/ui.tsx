import { createContext, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import { Alert, Button, Space, Spin, Typography } from 'antd'
import { ApiError } from './api/http'

const SITE_TITLE = '论文格式审核平台'

/**
 * 面包屑末级标题：页面组件（例如提交详情）把更具体的标题交给外层壳渲染，
 * 没有 Provider 时是空实现，页面组件可以放心直接调用。
 */
const CrumbContext = createContext<{ text: string | null; set: (value: string | null) => void }>({
  text: null,
  set: () => {},
})

export function CrumbProvider({ children }: { children: ReactNode }) {
  const [text, setText] = useState<string | null>(null)
  const value = useMemo(() => ({ text, set: setText }), [text])
  return <CrumbContext.Provider value={value}>{children}</CrumbContext.Provider>
}

export function useCrumbText() {
  return useContext(CrumbContext).text
}

export function useSetCrumbText() {
  return useContext(CrumbContext).set
}

export function useDocumentTitle(title: string) {
  useEffect(() => {
    const previous = document.title
    document.title = `${title} - ${SITE_TITLE}`
    return () => {
      document.title = previous
    }
  }, [title])
}

function errorText(error: unknown): string {
  return error instanceof Error ? error.message : String(error)
}

export function ApiAlert({ error, retry }: { error: unknown; retry?: () => void }) {
  if (!error) return null
  const fieldErrors = error instanceof ApiError ? Object.entries(error.fieldErrors) : []
  return (
    <div>
      <Alert
        type="error"
        showIcon
        title={errorText(error)}
        description={
          fieldErrors.length > 0 ? (
            <Space orientation="vertical" size={4}>
              <ul style={{ margin: 0, paddingInlineStart: 20 }}>
                {fieldErrors.map(([field, message]) => (
                  <li key={field}>{message}</li>
                ))}
              </ul>
            </Space>
          ) : undefined
        }
        action={
          retry ? (
            <Button size="small" onClick={retry}>
              重试
            </Button>
          ) : undefined
        }
      />
    </div>
  )
}

export function CenterSpin({ tip = '正在加载…' }: { tip?: ReactNode }) {
  return (
    <div style={{ padding: 48, textAlign: 'center' }}>
      <Spin description={tip} />
    </div>
  )
}

export function PageHeader({
  title,
  description,
  extra,
}: {
  title: string
  description?: string
  extra?: ReactNode
}) {
  return (
    <Space orientation="vertical" size={4} style={{ marginBottom: 16, width: '100%' }}>
      <div
        style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 16 }}
      >
        <Typography.Title level={4} style={{ margin: 0 }}>
          {title}
        </Typography.Title>
        {extra}
      </div>
      {description && <Typography.Text type="secondary">{description}</Typography.Text>}
    </Space>
  )
}
