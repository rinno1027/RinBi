/**
 * 与后端 AuthService 保持一致的密码策略：8-64 位。
 */
export const PASSWORD_MIN_LENGTH = 8
export const PASSWORD_MAX_LENGTH = 64

/**
 * Element Plus 表单校验器：新密码必填且长度符合后端策略。
 */
export function validatePassword(rule, value, callback) {
  if (!value || !String(value).trim()) {
    callback(new Error('密码不能为空'))
    return
  }
  if (value.length < PASSWORD_MIN_LENGTH || value.length > PASSWORD_MAX_LENGTH) {
    callback(new Error(`密码长度需为 ${PASSWORD_MIN_LENGTH}-${PASSWORD_MAX_LENGTH} 位`))
    return
  }
  callback()
}

/**
 * 生成“确认密码必须与新密码一致”的校验器。
 */
export function confirmPasswordValidator(getPassword) {
  return (rule, value, callback) => {
    if (!value) {
      callback(new Error('请再次输入新密码'))
      return
    }
    if (value !== getPassword()) {
      callback(new Error('两次输入的新密码不一致'))
      return
    }
    callback()
  }
}
