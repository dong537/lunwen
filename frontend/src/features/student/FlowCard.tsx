import {
  CloudUploadOutlined,
  FileTextOutlined,
  SearchOutlined,
  SyncOutlined,
} from '@ant-design/icons'

const STEPS = [
  { key: 'upload', icon: <CloudUploadOutlined />, title: '上传论文', note: '支持.docx' },
  { key: 'check', icon: <SearchOutlined />, title: '智能检查', note: '自动核对格式' },
  { key: 'annotate', icon: <FileTextOutlined />, title: '查看批注', note: '定位修改位置' },
  { key: 'resubmit', icon: <SyncOutlined />, title: '重新提交', note: '直到格式通过' },
]

/**
 * 论文提交流程卡：静态说明四个步骤，四步等权，不表示任何一次提交的实际进度。
 * 「我的论文」与「提交详情」共用同一份外壳，避免两处样式走偏。
 */
export function FlowCard() {
  return (
    <div className="mp-flow" role="group" aria-label="论文提交流程">
      <div className="mp-flow-lead">
        <strong>论文提交流程</strong>
        <span>4 步完成 · 全程线上</span>
      </div>
      <div className="mp-flow-steps">
        {STEPS.map((step) => (
          <div key={step.key} className={`mp-step is-${step.key}`}>
            <span className="mp-step-icon" aria-hidden="true">
              {step.icon}
            </span>
            <div className="mp-step-text">
              <b>{step.title}</b>
              <i>{step.note}</i>
            </div>
          </div>
        ))}
      </div>
      <img className="mp-flow-art" src="/student/flow-campus.webp" alt="" aria-hidden="true" />
    </div>
  )
}
