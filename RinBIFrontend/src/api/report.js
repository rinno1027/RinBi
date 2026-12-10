import { API_BASE, ApiError, handleUnauthorized, request } from './http'
import { authHeaders } from '../utils/session'

// 报表生成包含模型规划 + 多条 SQL + POI 回填，给足与流式对话同级的时间。
const REPORT_TIMEOUT = 660000
// 模板上传只需要落盘与解析，给一个更短的上限。
const TEMPLATE_TIMEOUT = 120000

async function readErrorPayload(response) {
  const contentType = response.headers.get('content-type') || ''
  if (contentType.includes('application/json')) {
    try {
      return await response.json()
    } catch (error) {
      return null
    }
  }
  try {
    const text = await response.text()
    return text ? { message: text } : null
  } catch (error) {
    return null
  }
}

function parseFileName(disposition, fallback) {
  if (!disposition) {
    return fallback
  }
  const encoded = /filename\*=UTF-8''([^;]+)/i.exec(disposition)
  if (encoded) {
    try {
      return decodeURIComponent(encoded[1])
    } catch (error) {
      return fallback
    }
  }
  const plain = /filename="?([^";]+)"?/i.exec(disposition)
  return plain ? plain[1] : fallback
}

/**
 * 上传 Excel 模板并一次性生成报表（兼容旧版的单次调用）。
 *
 * <p>新的智能报表流程使用 {@link uploadReportTemplate} + {@link continueReport}：
 * 先导入模板创建报表会话，再按需求生成并多轮调整。该函数保留给仍在调用
 * `POST /api/report/generate` 的旧页面。</p>
 *
 * @param {object} options
 * @param {File} options.file 模板文件（.xlsx / .xls）
 * @param {string} [options.requirement] 报表需求，可留空由模型按模板推断
 * @param {string} [options.database] 指定数据源 key
 * @param {Array<number>} [options.ruleIds] 本次报表注入的统计规则 id，仅指定数据源时生效
 * @param {string} [options.conversationId] 会话 id，便于生成记录归入历史
 * @returns {Promise<object>} ChatResponse
 */
export async function generateReport({
  file,
  requirement,
  database,
  ruleIds,
  conversationId
} = {}) {
  if (!file) {
    throw new ApiError('请选择 Excel 模板文件', { code: 'FILE_REQUIRED' })
  }
  const form = new FormData()
  form.append('file', file)
  if (requirement) {
    form.append('requirement', requirement)
  }
  if (database) {
    form.append('database', database)
  }
  if (Array.isArray(ruleIds) && ruleIds.length) {
    // 与 /api/agent/chat 一致：统计规则只随显式选择的数据源生效。
    ruleIds.forEach((ruleId) => form.append('ruleIds', ruleId))
  }
  if (conversationId) {
    form.append('conversationId', conversationId)
  }

  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), REPORT_TIMEOUT)
  try {
    let response
    try {
      // 不手动设置 Content-Type，交给浏览器补齐 multipart boundary。
      response = await fetch(`${API_BASE}/api/report/generate`, {
        method: 'POST',
        headers: authHeaders(),
        body: form,
        signal: controller.signal
      })
    } catch (error) {
      if (error && error.name === 'AbortError') {
        throw new ApiError('报表生成超时，请缩小统计范围后重试。', { code: 'TIMEOUT' })
      }
      throw new ApiError('无法连接后端服务，请确认服务已启动且代理配置正确。', {
        code: 'NETWORK_ERROR'
      })
    }

    if (!response.ok) {
      const payload = await readErrorPayload(response)
      const message =
        (payload && (payload.message || payload.error)) ||
        `报表生成失败（HTTP ${response.status}）`
      if (response.status === 401) {
        handleUnauthorized(message)
      }
      throw new ApiError(message, {
        code: (payload && payload.code) || 'HTTP_ERROR',
        status: response.status
      })
    }
    return response.json()
  } finally {
    clearTimeout(timer)
  }
}

/**
 * 下载需要 Authorization 头的二进制文件：先取 blob，再触发浏览器保存。
 */
async function downloadBlob({ url, fileName, fallbackName, errorPrefix }) {
  let response
  try {
    response = await fetch(url, { headers: authHeaders() })
  } catch (error) {
    throw new ApiError('无法连接后端服务，请稍后重试。', { code: 'NETWORK_ERROR' })
  }
  if (!response.ok) {
    const payload = await readErrorPayload(response)
    const message =
      (payload && (payload.message || payload.error)) ||
      `${errorPrefix}（HTTP ${response.status}）`
    if (response.status === 401) {
      handleUnauthorized(message)
    }
    throw new ApiError(message, {
      code: (payload && payload.code) || 'HTTP_ERROR',
      status: response.status
    })
  }
  const blob = await response.blob()
  const disposition = response.headers.get('content-disposition') || ''
  const name = parseFileName(disposition, fileName || fallbackName)
  const objectUrl = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = objectUrl
  link.download = name
  link.style.display = 'none'
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  window.setTimeout(() => URL.revokeObjectURL(objectUrl), 1000)
  return name
}

/**
 * 下载报表文件。下载接口需要 Authorization 头，因此先取 blob 再触发浏览器保存。
 */
export async function downloadReportFile({ fileId, fileName } = {}) {
  if (!fileId) {
    throw new ApiError('报表文件不存在', { code: 'FILE_NOT_FOUND' })
  }
  return downloadBlob({
    url: `${API_BASE}/api/report/files/${encodeURIComponent(fileId)}`,
    fileName,
    fallbackName: `report-${fileId}.xlsx`,
    errorPrefix: '下载失败'
  })
}

/**
 * 下载用户自己导入的 Excel 模板。
 */
export async function downloadReportTemplate({ templateId, templateName } = {}) {
  if (!templateId) {
    throw new ApiError('模板不存在', { code: 'TEMPLATE_NOT_FOUND' })
  }
  return downloadBlob({
    url: `${API_BASE}/api/report/templates/${encodeURIComponent(templateId)}`,
    fileName: templateName,
    fallbackName: `template-${templateId}.xlsx`,
    errorPrefix: '模板下载失败'
  })
}

/** 当前用户导入过的模板列表（含下载地址）。 */
export function fetchReportTemplates() {
  return request('/api/report/templates', { timeout: 15000 })
}

/**
 * 带超时的报表接口请求：统一处理 401、后端错误消息与超时。
 */
async function requestReportApi(url, options, { timeout, timeoutMessage } = {}) {
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), timeout)
  try {
    let response
    try {
      response = await fetch(url, { ...options, signal: controller.signal })
    } catch (error) {
      if (error && error.name === 'AbortError') {
        throw new ApiError(timeoutMessage || '请求超时，请稍后重试。', { code: 'TIMEOUT' })
      }
      throw new ApiError('无法连接后端服务，请确认服务已启动且代理配置正确。', {
        code: 'NETWORK_ERROR'
      })
    }
    if (!response.ok) {
      const payload = await readErrorPayload(response)
      const message =
        (payload && (payload.message || payload.error)) ||
        `请求失败（HTTP ${response.status}）`
      if (response.status === 401) {
        handleUnauthorized(message)
      }
      throw new ApiError(message, {
        code: (payload && payload.code) || 'HTTP_ERROR',
        status: response.status
      })
    }
    return response.json()
  } finally {
    clearTimeout(timer)
  }
}

/**
 * 导入 Excel 模板：模板文件保存到服务器，并创建独立的智能报表会话。
 *
 * 一个 conversationId 只支持一个模板；重复导入会返回 400。
 *
 * @param {object} options
 * @param {File} options.file 模板文件（.xlsx / .xls）
 * @param {string} [options.conversationId] 报表会话 id；缺省时由后端从 PostgreSQL 序列生成 rep-<序号>
 * @returns {Promise<object>} ReportTemplateInfo
 */
export function uploadReportTemplate({ file, conversationId } = {}) {
  if (!file) {
    return Promise.reject(new ApiError('请选择 Excel 模板文件', { code: 'FILE_REQUIRED' }))
  }
  const form = new FormData()
  form.append('file', file)
  if (conversationId) {
    form.append('conversationId', conversationId)
  }
  return requestReportApi(
    `${API_BASE}/api/report/templates`,
    { method: 'POST', headers: authHeaders(), body: form },
    { timeout: TEMPLATE_TIMEOUT, timeoutMessage: '模板上传超时，请稍后重试。' }
  )
}

/**
 * 在智能报表会话中生成或调整报表：复用会话绑定的模板，按本轮需求重新规划取数逻辑。
 *
 * 当后端返回 code=INPUT_LIMIT 时，表示该会话累计输入已达模型上限，
 * 需要创建续接会话（自动复用模板并带入摘要）。
 *
 * @param {object} options
 * @param {string} options.conversationId 报表会话 id（必填）
 * @param {number} [options.templateId] 模板 id，缺省时后端按会话查找
 * @param {string} [options.question] 本轮需求或调整说明
 * @param {string} [options.database] 指定数据源 key
 * @param {Array<number>} [options.ruleIds] 本轮注入的统计规则 id
 * @returns {Promise<object>} ChatResponse
 */
export function continueReport({
  conversationId,
  templateId,
  question,
  database,
  ruleIds,
  paramsEnabled = true
} = {}) {
  if (!conversationId) {
    return Promise.reject(
      new ApiError('报表会话不存在，请先上传模板', { code: 'CONVERSATION_REQUIRED' })
    )
  }
  const payload = { conversationId }
  if (templateId) {
    payload.templateId = templateId
  }
  if (question) {
    payload.question = question
  }
  if (database) {
    payload.database = database
  }
  if (Array.isArray(ruleIds) && ruleIds.length) {
    // 与 /api/agent/chat 一致：统计规则只随显式选择的数据源生效。
    payload.ruleIds = ruleIds
  }
  // 关闭后要求模型生成不带 ? 占位符的 SQL，生成的报表才能创建定时任务。
  payload.paramsEnabled = Boolean(paramsEnabled)
  return requestReportApi(
    `${API_BASE}/api/report/chat`,
    {
      method: 'POST',
      headers: authHeaders({ 'Content-Type': 'application/json' }),
      body: JSON.stringify(payload)
    },
    { timeout: REPORT_TIMEOUT, timeoutMessage: '报表生成超时，请缩小统计范围后重试。' }
  )
}
/**
 * 收藏一次报表生成结果：后端保存模板快照、实际数据源、带占位符的 SQL 与参数。
 *
 * @param {object} options
 * @param {number} options.fileId 报表文件 id
 * @param {string} [options.title] 收藏名称，留空时使用报表摘要
 * @returns {Promise<object>} ReportBookmarkView
 */
export function createReportBookmark({ fileId, title } = {}) {
  if (!fileId) {
    return Promise.reject(new ApiError('报表文件不存在，无法收藏', { code: 'FILE_NOT_FOUND' }))
  }
  const payload = { fileId }
  if (title) {
    payload.title = title
  }
  return request('/api/report/bookmarks', {
    method: 'POST',
    body: payload,
    timeout: 30000
  })
}

/**
 * 当前用户的报表收藏分页列表。
 *
 * @param {object} options
 * @param {number} [options.page] 页码，从 1 开始
 * @param {number} [options.size] 每页条数，后端最大 100
 * @param {string} [options.title] 收藏名称关键字
 * @param {string} [options.template] 模板名称关键字
 * @param {string} [options.database] 数据源 key
 * @param {string} [options.startDate] 收藏开始日期 yyyy-MM-dd（包含）
 * @param {string} [options.endDate] 收藏结束日期 yyyy-MM-dd（包含）
 * @returns {Promise<object>} PageResult
 */
export function fetchReportBookmarks({
  page = 1,
  size = 10,
  title,
  template,
  database,
  startDate,
  endDate
} = {}) {
  return request('/api/report/bookmarks', {
    params: { page, size, title, template, database, startDate, endDate },
    timeout: 15000
  })
}

/** 删除收藏（同时删除其模板快照）。 */
export function deleteReportBookmark(bookmarkId) {
  if (!bookmarkId) {
    return Promise.reject(new ApiError('报表收藏不存在', { code: 'BOOKMARK_NOT_FOUND' }))
  }
  return request(`/api/report/bookmarks/${encodeURIComponent(bookmarkId)}`, {
    method: 'DELETE',
    timeout: 15000
  })
}

/**
 * 只修改参数值，直接按收藏的 SQL 计划重新生成报表（后端不调用模型）。
 *
 * @param {object} options
 * @param {number} options.bookmarkId 收藏 id
 * @param {Array<{name: string, value: string}>} options.params 用户修改后的参数
 * @returns {Promise<object>} ChatResponse
 */
export function generateReportFromBookmark({ bookmarkId, params } = {}) {
  if (!bookmarkId) {
    return Promise.reject(new ApiError('报表收藏不存在', { code: 'BOOKMARK_NOT_FOUND' }))
  }
  return requestReportApi(
    `${API_BASE}/api/report/bookmarks/${encodeURIComponent(bookmarkId)}/generate`,
    {
      method: 'POST',
      headers: authHeaders({ 'Content-Type': 'application/json' }),
      body: JSON.stringify({ params: Array.isArray(params) ? params : [] })
    },
    { timeout: REPORT_TIMEOUT, timeoutMessage: '按收藏生成报表超时，请缩小统计范围后重试。' }
  )
}

/** 下载收藏时保存的模板快照。 */
export async function downloadReportBookmarkTemplate({ bookmarkId, templateName } = {}) {
  if (!bookmarkId) {
    throw new ApiError('报表收藏不存在', { code: 'BOOKMARK_NOT_FOUND' })
  }
  return downloadBlob({
    url: `${API_BASE}/api/report/bookmarks/${encodeURIComponent(bookmarkId)}/template`,
    fileName: templateName,
    fallbackName: `bookmark-template-${bookmarkId}.xlsx`,
    errorPrefix: '收藏模板下载失败'
  })
}

/**
 * 从一次报表生成结果创建 Quartz 定时任务。
 * 任务复用收藏同款的模板快照与无参数取数计划，执行时不调用模型。
 *
 * @param {object} options
 * @param {number} options.fileId 报表文件 id
 * @param {string} options.cronExpression Quartz Cron（秒 分 时 日 月 周）
 * @param {string} [options.zoneId] 时区，默认 Asia/Shanghai
 * @param {string} [options.title] 任务名称
 * @returns {Promise<object>} ReportScheduleView
 */
export function createReportSchedule({
  fileId,
  cronExpression,
  zoneId,
  title
} = {}) {
  if (!fileId) {
    return Promise.reject(new ApiError('报表文件不存在，无法创建定时任务', { code: 'FILE_NOT_FOUND' }))
  }
  if (!cronExpression) {
    return Promise.reject(new ApiError('请填写 Cron 表达式', { code: 'CRON_REQUIRED' }))
  }
  const payload = { fileId, cronExpression }
  if (zoneId) {
    payload.zoneId = zoneId
  }
  if (title) {
    payload.title = title
  }
  return request('/api/report/schedules', {
    method: 'POST',
    body: payload,
    timeout: 30000
  })
}

/** 定时任务分页列表；管理员可看到全部用户的任务。 */
export function fetchReportSchedules({ page = 1, size = 10, keyword, status } = {}) {
  return request('/api/report/schedules', {
    params: { page, size, keyword, status },
    timeout: 15000
  })
}

/** 定时任务执行历史分页。 */
export function fetchReportScheduleRecords({ scheduleId, page = 1, size = 10 } = {}) {
  if (!scheduleId) {
    return Promise.reject(new ApiError('定时任务不存在', { code: 'SCHEDULE_NOT_FOUND' }))
  }
  return request(`/api/report/schedules/${encodeURIComponent(scheduleId)}/records`, {
    params: { page, size },
    timeout: 15000
  })
}

/** 修改执行时间并重新注册 Quartz 触发器。 */
export function updateReportScheduleCron({ scheduleId, cronExpression, zoneId } = {}) {
  if (!scheduleId) {
    return Promise.reject(new ApiError('定时任务不存在', { code: 'SCHEDULE_NOT_FOUND' }))
  }
  const payload = { cronExpression }
  if (zoneId) {
    payload.zoneId = zoneId
  }
  return request(`/api/report/schedules/${encodeURIComponent(scheduleId)}/cron`, {
    method: 'PUT',
    body: payload,
    timeout: 30000
  })
}

export function pauseReportSchedule(scheduleId) {
  return request(`/api/report/schedules/${encodeURIComponent(scheduleId)}/pause`, {
    method: 'POST',
    timeout: 30000
  })
}

export function resumeReportSchedule(scheduleId) {
  return request(`/api/report/schedules/${encodeURIComponent(scheduleId)}/resume`, {
    method: 'POST',
    timeout: 30000
  })
}

export function deleteReportSchedule(scheduleId) {
  return request(`/api/report/schedules/${encodeURIComponent(scheduleId)}`, {
    method: 'DELETE',
    timeout: 15000
  })
}

/** 立即生成一次；返回本次执行记录（含下载地址）。 */
export function runReportScheduleNow(scheduleId) {
  return request(`/api/report/schedules/${encodeURIComponent(scheduleId)}/run`, {
    method: 'POST',
    timeout: REPORT_TIMEOUT
  })
}

/** 下载定时任务保存的模板快照。 */
export async function downloadReportScheduleTemplate({ scheduleId, templateName } = {}) {
  if (!scheduleId) {
    throw new ApiError('定时任务不存在', { code: 'SCHEDULE_NOT_FOUND' })
  }
  return downloadBlob({
    url: `${API_BASE}/api/report/schedules/${encodeURIComponent(scheduleId)}/template`,
    fileName: templateName,
    fallbackName: `schedule-template-${scheduleId}.xlsx`,
    errorPrefix: '任务模板下载失败'
  })
}

/** 下载某次执行生成的报表文件。 */
export async function downloadReportScheduleRecordFile({
  scheduleId,
  recordId,
  fileName
} = {}) {
  if (!scheduleId || !recordId) {
    throw new ApiError('生成记录不存在', { code: 'RECORD_NOT_FOUND' })
  }
  return downloadBlob({
    url: `${API_BASE}/api/report/schedules/${encodeURIComponent(scheduleId)}/records/${encodeURIComponent(recordId)}/file`,
    fileName,
    fallbackName: `schedule-${scheduleId}-${recordId}.xlsx`,
    errorPrefix: '报表下载失败'
  })
}
