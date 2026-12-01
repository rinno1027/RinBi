import { request } from './http'

/** 当前用户可选的模型列表（仅启用中，标记当前生效项）。 */
export function fetchModelOptions() {
  return request('/api/models', { timeout: 15000 })
}

/** 保存当前用户的模型偏好；modelId 为空表示跟随全局默认模型。 */
export function updateModelPreference(modelId) {
  return request('/api/models/preference', {
    method: 'PUT',
    body: { modelId },
    timeout: 15000
  })
}

/**
 * 当前用户所选模型对指定功能的上下文输入上限。
 *
 * 切换模型后调用，立即刷新前端展示的字符数上限。
 *
 * @param {string} featureType DATA_QA / REPORT
 */
export function fetchModelContext(featureType) {
  return request('/api/models/context', {
    params: { feature: featureType },
    timeout: 15000
  })
}

/** 管理员：全部模型配置（含停用）。 */
export function fetchAdminModels() {
  return request('/api/admin/models', { timeout: 15000 })
}

export function createAdminModel(payload) {
  return request('/api/admin/models', {
    method: 'POST',
    body: payload,
    timeout: 20000
  })
}

export function updateAdminModel(modelId, payload) {
  return request(`/api/admin/models/${encodeURIComponent(modelId)}`, {
    method: 'PUT',
    body: payload,
    timeout: 20000
  })
}

export function deleteAdminModel(modelId) {
  return request(`/api/admin/models/${encodeURIComponent(modelId)}`, {
    method: 'DELETE',
    timeout: 15000
  })
}
