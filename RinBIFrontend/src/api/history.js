import { request } from './http'

/**
 * 当前用户的历史会话列表，按最近更新时间倒序。
 *
 * @param {number} [limit] 返回条数
 * @param {string} [feature] 功能类型：DATA_QA 数据问答 / REPORT 智能报表；留空返回全部
 */
export function fetchConversations(limit = 50, feature = '') {
  const query = new URLSearchParams({ limit: String(limit) })
  if (feature) {
    query.set('feature', feature)
  }
  return request(`/api/history/conversations?${query.toString()}`, {
    timeout: 10000
  })
}

/**
 * 从后端序列获取下一个会话 ID。
 *
 * @param {string} [feature] DATA_QA / REPORT
 * @returns {Promise<{ conversationId: string }>}
 */
export function allocateConversationId(feature = 'DATA_QA') {
  return request('/api/conversations/next-id', {
    method: 'POST',
    params: { feature },
    timeout: 10000
  })
}

/** 会话详情，包含可恢复的消息与结构化响应。 */
export function fetchConversationDetail(conversationId) {
  return request(`/api/history/conversations/${encodeURIComponent(conversationId)}`, {
    timeout: 15000
  })
}

/** 删除历史会话及其消息。 */
export function deleteHistoryConversation(conversationId) {
  return request(`/api/history/conversations/${encodeURIComponent(conversationId)}`, {
    method: 'DELETE',
    timeout: 10000
  })
}

/**
 * 上下文接近模型上限时新建续接会话：把上一会话摘要压缩后带入新会话。
 *
 * 数据问答会复用数据源与统计规则；智能报表会同时复制同一个 Excel 模板。
 *
 * @param {object} payload
 * @param {string} payload.conversationId 当前会话 ID
 * @param {string} payload.featureType DATA_QA / REPORT
 * @param {string} [payload.database] 新会话继续使用的数据源
 * @param {Array<number>} [payload.ruleIds] 新会话继续使用的统计规则
 */
export function rolloverConversation(payload) {
  return request('/api/conversations/rollover', {
    method: 'POST',
    body: payload,
    // 摘要由模型生成，给足与普通对话同级的超时。
    timeout: 180000
  })
}
