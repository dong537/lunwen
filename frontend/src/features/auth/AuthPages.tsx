import { useState } from 'react'
import { useMutation, useQuery } from '@tanstack/react-query'
import { Navigate } from 'react-router-dom'
import {
  Alert,
  App as AntdApp,
  Avatar,
  Button,
  Card,
  ConfigProvider,
  Descriptions,
  Form,
  Input,
  Select,
  Space,
  Tag,
  theme,
  Typography,
} from 'antd'
import { LockOutlined, UserOutlined } from '@ant-design/icons'
import { ApiAlert, CenterSpin, PageHeader, useDocumentTitle } from '../../shared/ui'
import { homeFor, roleNames, useSession } from './session'
import { authApi } from './api'
import { PasswordModal } from './PasswordModal'
import { StudentProfilePage } from '../student/StudentProfilePage'
import { McpAccessCard } from './McpAccessCard'

export function LoginPage() {
  const { user, loading, error, refresh, setUser } = useSession()
  const { message } = AntdApp.useApp()
  useDocumentTitle('登录')
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [collegeCode, setCollegeCode] = useState<string>()
  const colleges = useQuery({
    queryKey: ['login-colleges'],
    queryFn: ({ signal }) => authApi.colleges(signal),
    enabled: !loading && !user,
    retry: false,
  })
  const collegesAvailable = !colleges.isPending && !colleges.isError && !!colleges.data?.length
  const login = useMutation({
    mutationFn: () =>
      authApi.login({ username: username.trim(), password, collegeCode: collegeCode ?? null }),
    onSuccess: async (next) => {
      await setUser(next)
      void message.success(`登录成功，欢迎回来，${next.name}`)
    },
  })
  if (loading) return <CenterSpin />
  if (user) return <Navigate to={homeFor(user.role)} replace />
  return (
    <div className="login-page login-dark login-scene">
      <div className="login-stage" aria-hidden="true" />
      <img className="login-deco login-deco-logo" src="/login-deco-logo.png" alt="" />
      <div className="login-deco login-deco-slogan" aria-hidden="true">
        <img src="/login-deco-slogan.png" alt="" />
        <i className="login-slogan-line" />
      </div>
      <img className="login-deco login-deco-cube" src="/login-deco-cube.png" alt="" />
      <img className="login-deco login-deco-motto" src="/login-deco-motto.png" alt="" />
      <div className="login-shell">
        <ConfigProvider
          theme={{
            algorithm: theme.darkAlgorithm,
            token: {
              colorPrimary: '#3ad9f5',
              colorInfo: '#4f7cff',
              colorBgBase: '#070d1c',
              colorTextBase: '#e8f0ff',
              colorBgContainer: 'rgba(10, 20, 40, 0.55)',
              colorBgElevated: '#101c33',
              colorBorder: 'rgba(110, 160, 230, 0.3)',
              borderRadius: 10,
              controlHeight: 44,
            },
            components: {
              Input: {
                colorBgContainer: 'rgba(10, 20, 40, 0.55)',
                hoverBorderColor: 'rgba(130, 190, 255, 0.55)',
                activeBorderColor: '#45dcff',
              },
              Select: {
                colorBgContainer: 'rgba(10, 20, 40, 0.55)',
                optionSelectedBg: 'rgba(69, 220, 255, 0.14)',
              },
              Form: { labelColor: '#c2d3f0' },
            },
          }}
        >
          <div className="login-card">
            <div className="login-head">
              <img className="login-cap" src="/login-cap.png" alt="" width={84} height={84} />
              <Typography.Title level={2} className="login-title">
                论文格式审核平台
              </Typography.Title>
              <div className="login-school">山东石油化工学院</div>
              <span className="login-title-line" aria-hidden="true" />
              <Typography.Title level={4} className="sr-only">
                登录账号
              </Typography.Title>
            </div>
            <ApiAlert error={error} retry={refresh} />
            <Form
              layout="vertical"
              onFinish={() => {
                if (collegesAvailable && !login.isPending && username.trim() && password)
                  login.mutate()
              }}
            >
              <Form.Item
                label="学院"
                htmlFor="login-college"
                extra={<span id="login-college-help">未分配学院的账号可不选</span>}
              >
                <Select
                  id="login-college"
                  aria-describedby="login-college-help"
                  classNames={{ popup: { root: 'login-select-popup' } }}
                  allowClear={{ label: '清空学院' }}
                  virtual={false}
                  value={collegeCode}
                  onChange={(value) => {
                    setCollegeCode(value)
                    login.reset()
                  }}
                  options={colleges.data?.map((college) => ({
                    value: college.code,
                    label: college.name,
                  }))}
                  placeholder="请选择学院"
                  loading={colleges.isFetching}
                  disabled={!collegesAvailable || login.isPending}
                  style={{ width: '100%' }}
                />
                {colleges.isPending && <span role="status">正在加载学院…</span>}
                <ApiAlert error={colleges.error} retry={() => void colleges.refetch()} />
                {colleges.isSuccess && !colleges.data.length && (
                  <Alert
                    type="warning"
                    showIcon
                    title="暂无可用学院，请重试或联系管理员。"
                    action={
                      <Button size="small" onClick={() => void colleges.refetch()}>
                        重试
                      </Button>
                    }
                  />
                )}
              </Form.Item>
              <Form.Item label="账号" htmlFor="login-username">
                <Input
                  id="login-username"
                  prefix={<UserOutlined className="login-field-icon" />}
                  value={username}
                  onChange={(event) => {
                    setUsername(event.target.value)
                    login.reset()
                  }}
                  autoComplete="username"
                  maxLength={32}
                  autoFocus
                  disabled={login.isPending}
                  placeholder="请输入账号"
                />
              </Form.Item>
              <Form.Item label="密码" htmlFor="login-password">
                <Input.Password
                  id="login-password"
                  prefix={<LockOutlined className="login-field-icon" />}
                  value={password}
                  onChange={(event) => {
                    setPassword(event.target.value)
                    login.reset()
                  }}
                  autoComplete="current-password"
                  maxLength={256}
                  disabled={login.isPending}
                  placeholder="请输入密码"
                />
              </Form.Item>
              <ApiAlert error={login.error} />
              <Form.Item className="login-submit">
                <Button
                  type="primary"
                  htmlType="submit"
                  aria-label="登录"
                  aria-busy={login.isPending}
                  block
                  loading={login.isPending}
                  disabled={!username.trim() || !password || !collegesAvailable}
                >
                  登录
                </Button>
              </Form.Item>
            </Form>
            <button
              type="button"
              className="login-forgot"
              onClick={() => void message.info('请联系学院管理员重置密码。')}
            >
              忘记密码？
            </button>
            <div className="login-divider" aria-hidden="true" />
            <p className="login-motto">严谨治学 | 勇于创新 | 服务社会 | 追求卓越</p>
            <p className="login-motto login-motto-sub">论文连接世界 · 知识成就未来</p>
          </div>
        </ConfigProvider>
      </div>
    </div>
  )
}

export function ProfilePage() {
  const { user } = useSession()
  useDocumentTitle('个人信息')
  if (!user) return null
  if (user.role === 'STUDENT') return <StudentProfilePage />
  return <StaffProfilePage />
}

function StaffProfilePage() {
  const { user } = useSession()
  const [pwdOpen, setPwdOpen] = useState(false)
  if (!user) return null
  return (
    <>
      <PageHeader title="个人信息" description="如需更正个人信息，请联系管理员。" />
      <Card style={{ marginBottom: 16 }}>
        <Space size={16} align="center" wrap>
          <Avatar size={64} icon={<UserOutlined />} style={{ backgroundColor: '#1677ff' }} />
          <div>
            <Typography.Title level={4} style={{ margin: 0 }}>
              {user.name}
            </Typography.Title>
            <Space style={{ marginTop: 8 }} wrap>
              <Tag color="blue">{roleNames[user.role]}</Tag>
              <Tag color={user.active ? 'success' : 'default'}>{user.active ? '启用' : '停用'}</Tag>
              {user.mustChangePassword && <Tag color="warning">需重设密码</Tag>}
            </Space>
          </div>
        </Space>
      </Card>
      <Card title="账号详情" extra={<Button onClick={() => setPwdOpen(true)}>修改密码</Button>}>
        <Descriptions column={{ xs: 1, sm: 2, lg: 3 }} layout="vertical" bordered>
          <Descriptions.Item label="姓名">{user.name}</Descriptions.Item>
          <Descriptions.Item label="账号">{user.username}</Descriptions.Item>
          <Descriptions.Item label="身份">{roleNames[user.role]}</Descriptions.Item>
          <Descriptions.Item label="账号状态">{user.active ? '启用' : '停用'}</Descriptions.Item>
        </Descriptions>
      </Card>
      <PasswordModal open={pwdOpen} onClose={() => setPwdOpen(false)} />
      <McpAccessCard />
    </>
  )
}
