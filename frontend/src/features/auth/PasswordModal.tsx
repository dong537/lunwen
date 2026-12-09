import { useMutation } from '@tanstack/react-query'
import { Alert, Form, Input, Modal, message } from 'antd'
import { api } from '../../shared/api/http'
import type { User } from '../../shared/api/contracts'
import { ApiAlert } from '../../shared/ui'
import { useSession } from './session'

export function PasswordModal({
  open,
  mandatory,
  onClose,
}: {
  open: boolean
  mandatory?: boolean
  onClose: () => void
}) {
  const { setUser } = useSession()
  const [form] = Form.useForm()
  const change = useMutation({
    mutationFn: (values: { oldPassword: string; newPassword: string; confirmPassword: string }) =>
      api<User>('/auth/password', { method: 'POST', json: values }),
    onSuccess: (updated) => {
      void setUser(updated)
      if (mandatory && updated.mustChangePassword) {
        void message.warning('密码已更新，但账号仍需重设密码，请再次设置。')
      } else {
        void message.success('密码已更新')
      }
      form.resetFields()
      if (!mandatory) onClose()
    },
  })
  return (
    <Modal
      title={mandatory ? '设置新密码' : '修改密码'}
      open={open}
      onOk={() => form.submit()}
      onCancel={mandatory ? undefined : onClose}
      closable={!mandatory}
      maskClosable={!mandatory}
      keyboard={!mandatory}
      okText="保存新密码"
      cancelText="取消"
      cancelButtonProps={mandatory ? { hidden: true } : undefined}
      confirmLoading={change.isPending}
      destroyOnHidden
    >
      {mandatory && (
        <Alert
          type="info"
          showIcon
          style={{ marginBottom: 16 }}
          message="首次登录或密码重置后，请先设置自己的密码。"
        />
      )}
      <Form
        form={form}
        layout="vertical"
        preserve={false}
        onFinish={(values) => change.mutate(values)}
      >
        <Form.Item
          label="当前密码"
          name="oldPassword"
          htmlFor="password-old"
          rules={[{ required: true, message: '请填写当前密码' }]}
        >
          <Input.Password id="password-old" autoComplete="current-password" />
        </Form.Item>
        <Form.Item
          label="新密码"
          name="newPassword"
          htmlFor="password-new"
          rules={[
            { required: true, message: '请填写新密码' },
            { min: 6, max: 128, message: '新密码需为 6–128 个字符' },
            ({ getFieldValue }) => ({
              validator(_, value: string) {
                if (!value || value !== getFieldValue('oldPassword')) return Promise.resolve()
                return Promise.reject(new Error('新密码不能与当前密码相同'))
              },
            }),
          ]}
        >
          <Input.Password id="password-new" autoComplete="new-password" />
        </Form.Item>
        <Form.Item
          label="再次输入新密码"
          name="confirmPassword"
          htmlFor="password-confirm"
          dependencies={['newPassword']}
          rules={[
            { required: true, message: '请再次填写新密码' },
            ({ getFieldValue }) => ({
              validator(_, value: string) {
                if (!value || value === getFieldValue('newPassword')) return Promise.resolve()
                return Promise.reject(new Error('两次输入的新密码不一致'))
              },
            }),
          ]}
        >
          <Input.Password id="password-confirm" autoComplete="new-password" />
        </Form.Item>
        <ApiAlert error={change.error} />
      </Form>
    </Modal>
  )
}
