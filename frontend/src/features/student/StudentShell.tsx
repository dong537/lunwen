import type { ReactNode } from 'react'
import { Link, useLocation } from 'react-router-dom'
import { Avatar, Dropdown } from 'antd'
import {
  BookOutlined,
  DownOutlined,
  FileTextOutlined,
  HomeOutlined,
  LogoutOutlined,
  UserOutlined,
} from '@ant-design/icons'
import type { User } from '../../shared/api/contracts'
import { CrumbProvider, useCrumbText } from '../../shared/ui'
import './student.css'

const SCHOOL_NAME = '山东石油化工学院'

const pageTitles: Record<string, string> = {
  '/student/submissions': '我的论文',
  '/student/handbooks': '论文手册',
  '/profile': '个人信息',
}

/** 面包屑末级：详情页会把「第 N 次提交」这样的具体标题交上来；parent 为空表示一级页面 */
function Crumb({
  fallback,
  parent,
}: {
  fallback: string
  parent?: { to: string; label: string }
}) {
  const text = useCrumbText()
  if (!parent) return <b>{fallback}</b>
  return (
    <>
      <Link to={parent.to}>{parent.label}</Link>
      <span className="ss-crumb-sep">›</span>
      <b>{text ?? fallback}</b>
    </>
  )
}

export function StudentShell({
  user,
  onLogout,
  children,
}: {
  user: User
  onLogout: () => void
  children: ReactNode
}) {
  const location = useLocation()
  const isSubmissionDetail = location.pathname.startsWith('/submissions/')
  const isHandbookDetail = location.pathname.startsWith('/handbooks/')
  const isMyPapers = location.pathname.startsWith('/student/submissions') || isSubmissionDetail
  const isHandbooks = location.pathname.startsWith('/student/handbooks') || isHandbookDetail
  const isProfile = location.pathname.startsWith('/profile')
  const title =
    pageTitles[location.pathname] ??
    (isSubmissionDetail ? '提交详情' : isHandbookDetail ? '手册详情' : '我的论文')
  const crumbParent = isSubmissionDetail
    ? { to: '/student/submissions', label: '我的论文' }
    : isHandbookDetail
      ? { to: '/student/handbooks', label: '论文手册' }
      : undefined

  return (
    <CrumbProvider>
      <div className="student-shell">
        <a className="skip-link" href="#main-content">
          跳到主要内容
        </a>

        <aside className="ss-side">
          <Link className="ss-brand" to="/student/submissions">
            <img src="/student/brand-emblem.png" alt="" width={44} height={44} />
            <span className="ss-brand-text">
              <strong>{SCHOOL_NAME}</strong>
              <em>论文格式审核平台</em>
            </span>
          </Link>

          <nav className="ss-nav" aria-label="学生端导航">
            <Link
              to="/student/submissions"
              className={isMyPapers ? 'ss-nav-item is-active' : 'ss-nav-item'}
              aria-current={isMyPapers ? 'page' : undefined}
            >
              <FileTextOutlined />
              我的论文
            </Link>
            <Link
              to="/student/handbooks"
              className={isHandbooks ? 'ss-nav-item is-active' : 'ss-nav-item'}
              aria-current={isHandbooks ? 'page' : undefined}
            >
              <BookOutlined />
              论文手册
            </Link>
            <Link
              to="/profile"
              className={isProfile ? 'ss-nav-item is-active' : 'ss-nav-item'}
              aria-current={isProfile ? 'page' : undefined}
            >
              <UserOutlined />
              个人信息
            </Link>
          </nav>

          <div className="ss-user">
            <Avatar size={40} className="ss-user-avatar">
              {user.name.slice(0, 1)}
            </Avatar>
            <div className="ss-user-text">
              <strong>{user.name}</strong>
              <span>
                {[user.major, user.grade ? `${user.grade}级` : null].filter(Boolean).join(' · ') ||
                  '学生'}
              </span>
            </div>
          </div>
        </aside>

        <div className="ss-main">
          <header className="ss-top">
            <div className="ss-crumb">
              <HomeOutlined />
              <span className="ss-crumb-sep">›</span>
              <Crumb fallback={title} parent={crumbParent} />
            </div>

            <div className="ss-top-spacer" />

            <Dropdown
              trigger={['click']}
              menu={{
                items: [
                  {
                    key: 'logout',
                    icon: <LogoutOutlined />,
                    label: '退出登录',
                    onClick: onLogout,
                  },
                ],
              }}
            >
              <button type="button" className="ss-account">
                <Avatar size={38} className="ss-user-avatar">
                  {user.name.slice(0, 1)}
                </Avatar>
                <span>{user.name}</span>
                <DownOutlined className="ss-caret" />
              </button>
            </Dropdown>
          </header>

          <main className="ss-content" id="main-content" tabIndex={-1}>
            {children}
          </main>
        </div>
      </div>
    </CrumbProvider>
  )
}
