export const STORAGE_KEYS = {
  conversationId: 'rinbi.conversationId',
  reportConversationId: 'rinbi.reportConversationId',
  feature: 'rinbi.feature',
  database: 'rinbi.database',
  reportParamsEnabled: 'rinbi.reportParamsEnabled'
}

/**
 * 功能类型：数据问答与智能报表各自维护会话，互不干扰。
 */
export const FEATURE = {
  chat: 'DATA_QA',
  report: 'REPORT'
}

const STATUS_META = {
  SUCCESS: { label: '查询成功', type: 'success' },
  NOT_FEASIBLE: { label: '数据不支持', type: 'info' },
  UNSAFE_SQL: { label: '安全拦截', type: 'danger' },
  OUTPUT_TOO_LARGE: { label: '结果过大', type: 'warning' },
  ERROR: { label: '处理失败', type: 'danger' }
}

export function statusMeta(status) {
  return STATUS_META[status] || { label: status || '未知状态', type: 'info' }
}

export function formatElapsed(milliseconds) {
  const value = Number(milliseconds)
  if (!Number.isFinite(value) || value < 0) {
    return '—'
  }
  if (value < 1000) {
    return `${Math.round(value)} ms`
  }
  return `${(value / 1000).toFixed(value < 10000 ? 1 : 0)} s`
}

export function formatDateTime(value) {
  if (!value) {
    return ''
  }
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) {
    return ''
  }
  return date.toLocaleString('zh-CN', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false
  })
}

export function formatTime(value) {
  if (!value) {
    return ''
  }
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) {
    return ''
  }
  return date.toLocaleTimeString('zh-CN', {
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hour12: false
  })
}

export function formatFileSize(value) {
  const size = Number(value)
  if (!Number.isFinite(size) || size < 0) {
    return '—'
  }
  if (size < 1024) {
    return `${Math.round(size)} B`
  }
  if (size < 1024 * 1024) {
    return `${(size / 1024).toFixed(1)} KB`
  }
  return `${(size / 1024 / 1024).toFixed(1)} MB`
}

export function formatCell(value) {
  if (value === null || value === undefined || value === '') {
    return '—'
  }
  return String(value)
}
