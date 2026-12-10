import { useState, type ReactNode } from 'react'
import { Button } from 'antd'
import {
  BankOutlined,
  BookOutlined,
  CalendarOutlined,
  IdcardOutlined,
  InfoCircleOutlined,
  LockOutlined,
  SafetyCertificateOutlined,
  SafetyOutlined,
  TeamOutlined,
} from '@ant-design/icons'
import { roleNames, useSession } from '../auth/session'
import { PasswordModal } from '../auth/PasswordModal'
import { McpAccessCard } from '../auth/McpAccessCard'

function ProfileRow({
  icon,
  tone,
  label,
  value,
  empty,
}: {
  icon: ReactNode
  tone: string
  label: string
  value: string
  empty?: boolean
}) {
  return (
    <div className="pf-row">
      <span className={`pf-row-ico ${tone}`}>{icon}</span>
      <span className="pf-row-label">{label}</span>
      <span className={`pf-row-value${empty ? ' is-empty' : ''}`}>{value}</span>
    </div>
  )
}

export function StudentProfilePage() {
  const { user } = useSession()
  const [pwdOpen, setPwdOpen] = useState(false)
  if (!user) return null

  return (
    <div className="pf-page">
      <div className="pf-grid">
        <section className="mp-card pf-id-card">
          <header className="mp-card-head">
            <h2>身份信息</h2>
          </header>

          <div className="pf-hero">
            <div className="pf-avatar" aria-hidden="true">
              {user.name.slice(0, 1)}
            </div>
            <h3 className="pf-name">{user.name}</h3>
            <p className="pf-uid">学号 · {user.username}</p>
            <div className="pf-pills">
              <span className="mp-pill is-run">{roleNames[user.role]}</span>
              <span className={user.active ? 'mp-pill is-ok' : 'mp-pill is-off'}>
                {user.active ? '账号启用' : '账号停用'}
              </span>
              {user.mustChangePassword && <span className="mp-pill is-error">需重设密码</span>}
            </div>
          </div>

          <div className="pf-note">
            <InfoCircleOutlined />
            <span>
              姓名、学号、学院与专业由学院统一维护，本页不支持自行修改。若信息有误请联系学院管理员。
            </span>
          </div>
        </section>

        <section className="mp-card pf-info-card">
          <header className="mp-card-head">
            <h2>账号资料</h2>
          </header>

          <div className="pf-rows">
            <ProfileRow
              icon={<IdcardOutlined />}
              tone="pf-tone-blue"
              label="登录账号（学号）"
              value={user.username}
            />
            <ProfileRow
              icon={<SafetyCertificateOutlined />}
              tone="pf-tone-violet"
              label="身份"
              value={roleNames[user.role]}
            />
            <ProfileRow
              icon={<BankOutlined />}
              tone="pf-tone-cyan"
              label="学院"
              value={user.collegeName || '未填写'}
              empty={!user.collegeName}
            />
            <ProfileRow
              icon={<BookOutlined />}
              tone="pf-tone-blue"
              label="专业"
              value={user.major || '未填写'}
              empty={!user.major}
            />
            <ProfileRow
              icon={<CalendarOutlined />}
              tone="pf-tone-amber"
              label="年级"
              value={user.grade ? `${user.grade}级` : '未填写'}
              empty={!user.grade}
            />
            <ProfileRow
              icon={<TeamOutlined />}
              tone="pf-tone-green"
              label="指导教师"
              value={user.teacherName || '未分配'}
              empty={!user.teacherName}
            />
          </div>
        </section>
      </div>

      <div className="pf-sec">
        <div className="pf-sec-item">
          <span className="pf-sec-ico pf-tone-blue">
            <LockOutlined />
          </span>
          <div className="pf-sec-text">
            <b>登录密码</b>
            <i>建议定期更换密码，保护账号与论文数据</i>
          </div>
        </div>

        <div className="pf-sec-div" />

        <div className="pf-sec-item">
          <span className="pf-sec-ico pf-tone-green">
            <SafetyOutlined />
          </span>
          <div className="pf-sec-text">
            <b>账号状态</b>
            <i>停用或重置密码需由学院管理员操作</i>
          </div>
        </div>

        <div className="pf-sec-grow" />
        <Button type="primary" className="pf-btn" onClick={() => setPwdOpen(true)}>
          修改密码
        </Button>
      </div>

      <McpAccessCard />

      <PasswordModal open={pwdOpen} onClose={() => setPwdOpen(false)} />
    </div>
  )
}
