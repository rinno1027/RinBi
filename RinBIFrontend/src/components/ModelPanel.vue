<template>
  <section class="admin-page">
    <div class="admin-toolbar">
      <span class="admin-toolbar-hint">
        模型地址与 API Key 只保存在数据库（加密存储），普通用户仅能看到名称并选择自己的默认模型。
      </span>
      <div class="admin-toolbar-actions">
        <el-button size="small" :loading="loading" @click="loadModels()">刷新数据</el-button>
        <el-button size="small" type="primary" plain @click="$emit('close')">返回问答</el-button>
      </div>
    </div>

    <el-alert
      v-if="pageError"
      class="admin-alert"
      type="warning"
      :title="pageError"
      show-icon
      closable
      @close="pageError = ''"
    />

    <section class="admin-card">
      <div class="admin-filter-bar">
        <div class="admin-filter-left">
          <span class="admin-toolbar-hint">
            支持 OpenAI 兼容协议（DeepSeek / Qwen / OpenAI）与本地 Ollama。
          </span>
        </div>
        <div class="admin-filter-right">
          <span class="admin-total">共 {{ models.length }} 个模型</span>
          <el-button type="primary" size="small" @click="openCreate">新增模型</el-button>
        </div>
      </div>

      <el-table
        v-loading="loading"
        :data="models"
        size="small"
        class="admin-table"
        empty-text="还没有配置模型，请先新增一个可用模型"
      >
        <el-table-column label="模型" min-width="180">
          <template #default="{ row }">
            <div class="admin-source-name">{{ row.name }}</div>
            <div class="admin-source-key">{{ row.modelKey }}</div>
          </template>
        </el-table-column>
        <el-table-column label="协议" width="130">
          <template #default="{ row }">
            <el-tag size="small" effect="plain">{{ providerLabel(row.provider) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="模型名" min-width="150">
          <template #default="{ row }">
            <span class="admin-source-target">{{ row.modelName }}</span>
          </template>
        </el-table-column>
        <el-table-column label="采样参数" width="132">
          <template #default="{ row }">
            <span class="admin-time">
              T {{ row.temperature ?? '—' }} / P {{ row.topP ?? '—' }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="密钥" width="80" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="row.apiKeyConfigured ? 'success' : 'info'">
              {{ row.apiKeyConfigured ? '已配置' : '未配置' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="默认" width="72" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.defaultModel" size="small" type="warning">默认</el-tag>
            <span v-else class="admin-time">—</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="80">
          <template #default="{ row }">
            <el-tag size="small" :type="row.enabled ? 'success' : 'info'">
              {{ row.enabled ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="更新时间" width="118">
          <template #default="{ row }">
            <span class="admin-time">{{ formatDateTime(row.updatedAt) || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="132" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="openEdit(row)">编辑</el-button>
            <el-button link type="danger" size="small" @click="handleDelete(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </section>

    <el-dialog
      v-model="dialogVisible"
      :title="dialogTitle"
      width="min(820px, 94vw)"
      :close-on-click-modal="false"
      destroy-on-close
    >
      <el-form label-position="top" class="admin-ds-form">
        <div class="admin-form-grid">
          <el-form-item label="模型标识" required>
            <el-input
              v-model="form.modelKey"
              maxlength="64"
              placeholder="例如 deepseek-flash，全局唯一"
            />
          </el-form-item>
          <el-form-item label="显示名称" required>
            <el-input v-model="form.name" maxlength="128" placeholder="例如 深度求索 Flash" />
          </el-form-item>
          <el-form-item label="协议类型" required>
            <el-select v-model="form.provider" class="admin-full">
              <el-option label="OpenAI 兼容（DeepSeek / Qwen / OpenAI）" value="openai-compatible" />
              <el-option label="本地 Ollama" value="ollama" />
            </el-select>
          </el-form-item>
          <el-form-item label="服务地址" required>
            <el-input
              v-model="form.baseUrl"
              maxlength="512"
              placeholder="例如 https://api.deepseek.com 或 http://localhost:11434"
            />
          </el-form-item>
          <el-form-item label="对话模型名" required>
            <el-input v-model="form.modelName" maxlength="128" placeholder="例如 deepseek-chat" />
          </el-form-item>
          <el-form-item label="结果整理模型名">
            <el-input
              v-model="form.reasoningModelName"
              maxlength="128"
              placeholder="留空则与对话模型相同"
            />
          </el-form-item>
          <el-form-item label="API Key" class="admin-span-2">
            <el-input
              v-model="form.apiKey"
              type="password"
              maxlength="512"
              show-password
              autocomplete="new-password"
              :placeholder="editingId ? '留空表示保留原密钥' : 'AES-GCM 加密后保存；Ollama 可留空'"
            />
          </el-form-item>
        </div>

        <el-divider content-position="left">生成参数</el-divider>

        <div class="admin-form-grid">
          <el-form-item label="temperature">
            <el-input-number
              v-model="form.temperature"
              class="admin-full"
              :min="0"
              :max="2"
              :step="0.1"
              :precision="2"
              controls-position="right"
              placeholder="留空用默认"
            />
          </el-form-item>
          <el-form-item label="topP">
            <el-input-number
              v-model="form.topP"
              class="admin-full"
              :min="0.01"
              :max="1"
              :step="0.05"
              :precision="2"
              controls-position="right"
              placeholder="留空不下发"
            />
          </el-form-item>
          <el-form-item label="最大 token 数">
            <el-input-number
              v-model="form.maxTokens"
              class="admin-full"
              :min="1"
              :max="1000000"
              controls-position="right"
            />
          </el-form-item>
          <el-form-item label="上下文输入上限（字符）">
            <el-input-number
              v-model="form.contextWindowChars"
              class="admin-full"
              :min="1000"
              :max="10000000"
              :step="1000"
              controls-position="right"
              placeholder="留空使用全局默认"
            />
            <span class="admin-field-hint">
              不同模型的上下文窗口不同；会话占用达到该上限的 warn-ratio 比例时，
              前端会提示新建会话并自动带入摘要。
            </span>
          </el-form-item>
          <el-form-item label="请求超时（秒）">
            <el-input-number
              v-model="form.timeoutSeconds"
              class="admin-full"
              :min="1"
              :max="3600"
              controls-position="right"
            />
          </el-form-item>
          <el-form-item label="推理强度">
            <el-input
              v-model="form.reasoningEffort"
              maxlength="16"
              placeholder="DeepSeek: low / high / max，留空不下发"
            />
          </el-form-item>
          <el-form-item label="思考模式">
            <el-select
              v-model="form.thinkingType"
              class="admin-full"
              placeholder="留空不下发"
              clearable
            >
              <el-option label="留空（不发送）" value="" />
              <el-option label="enabled（开启思考）" value="enabled" />
              <el-option label="disabled（关闭思考）" value="disabled" />
            </el-select>
            <span class="admin-field-hint">
              OpenAI 兼容服务写入 thinking.type（如 DeepSeek）；本地 Ollama 映射为 think，
              需要模型本身支持思考（如 deepseek-r1 / qwen3）；OpenAI 推理模型请用“推理强度”。
            </span>
          </el-form-item>
          <el-form-item label="日志">
            <div class="admin-inline-switches">
              <el-checkbox v-model="form.logRequests">请求</el-checkbox>
              <el-checkbox v-model="form.logResponses">响应</el-checkbox>
            </div>
          </el-form-item>
          <el-form-item label="开关">
            <div class="admin-inline-switches">
              <el-checkbox v-model="form.returnThinking">回传思考过程</el-checkbox>
              <el-checkbox v-model="form.enabled">启用</el-checkbox>
              <el-checkbox v-model="form.defaultModel">设为默认</el-checkbox>
            </div>
          </el-form-item>
        </div>

        <el-divider content-position="left">连接池（Apache HttpClient）</el-divider>
        <div class="admin-form-grid">
          <el-form-item label="最大连接数">
            <el-input-number
              v-model="form.maxConnections"
              class="admin-full"
              :min="1"
              :max="1000"
              controls-position="right"
              placeholder="默认 50"
            />
          </el-form-item>
          <el-form-item label="单路由最大连接数">
            <el-input-number
              v-model="form.maxConnectionsPerRoute"
              class="admin-full"
              :min="1"
              :max="1000"
              controls-position="right"
              placeholder="默认 10"
            />
          </el-form-item>
          <el-form-item label="获取连接超时（秒）">
            <el-input-number
              v-model="form.connectionRequestTimeoutSeconds"
              class="admin-full"
              :min="1"
              :max="86400"
              controls-position="right"
              placeholder="默认 30"
            />
          </el-form-item>
          <el-form-item label="空闲连接回收（秒）">
            <el-input-number
              v-model="form.idleTimeoutSeconds"
              class="admin-full"
              :min="1"
              :max="86400"
              controls-position="right"
              placeholder="默认 60"
            />
          </el-form-item>
          <el-form-item label="连接存活时间（秒）">
            <el-input-number
              v-model="form.connectionTtlSeconds"
              class="admin-full"
              :min="1"
              :max="86400"
              controls-position="right"
              placeholder="默认 300"
            />
          </el-form-item>
          <el-form-item label="建立连接超时（秒）">
            <el-input-number
              v-model="form.connectTimeoutSeconds"
              class="admin-full"
              :min="1"
              :max="3600"
              controls-position="right"
              placeholder="默认 30"
            />
          </el-form-item>
        </div>
        <span class="admin-field-hint">
          每个模型独立维护连接池；留空使用默认值（50 / 10 / 30 / 60 / 300 / 30 秒），
          读取超时沿用上方“请求超时”。
        </span>
      </el-form>

      <template #footer>
        <el-button :disabled="saving" @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitForm">保存</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createAdminModel,
  deleteAdminModel,
  fetchAdminModels,
  updateAdminModel
} from '../api/models'
import { formatDateTime } from '../utils/format'

defineEmits(['close'])

const models = ref([])
const loading = ref(false)
const pageError = ref('')

const dialogVisible = ref(false)
const saving = ref(false)
const editingId = ref(null)
const form = reactive(emptyForm())

const dialogTitle = computed(() => (editingId.value ? '编辑模型配置' : '新增模型配置'))

function emptyForm() {
  return {
    modelKey: '',
    name: '',
    provider: 'openai-compatible',
    baseUrl: '',
    modelName: '',
    reasoningModelName: '',
    apiKey: '',
    temperature: null,
    topP: null,
    maxTokens: null,
    contextWindowChars: null,
    timeoutSeconds: null,
    maxConnections: 50,
    maxConnectionsPerRoute: 10,
    connectionRequestTimeoutSeconds: 30,
    idleTimeoutSeconds: 60,
    connectionTtlSeconds: 300,
    connectTimeoutSeconds: 30,
    reasoningEffort: '',
    thinkingType: '',
    returnThinking: true,
    logRequests: false,
    logResponses: false,
    enabled: true,
    defaultModel: false
  }
}

function resetForm(values) {
  Object.assign(form, emptyForm(), values || {})
}

function providerLabel(provider) {
  return provider === 'ollama' ? '本地 Ollama' : 'OpenAI 兼容'
}

function reportError(error, fallback) {
  const message = error?.message || fallback
  pageError.value = message
  ElMessage.error(message)
}

async function loadModels() {
  loading.value = true
  pageError.value = ''
  try {
    models.value = await fetchAdminModels()
  } catch (error) {
    reportError(error, '加载模型配置失败')
  } finally {
    loading.value = false
  }
}

function openCreate() {
  editingId.value = null
  resetForm()
  dialogVisible.value = true
}

function openEdit(row) {
  editingId.value = row.id
  resetForm({
    modelKey: row.modelKey,
    name: row.name,
    provider: row.provider || 'openai-compatible',
    baseUrl: row.baseUrl,
    modelName: row.modelName,
    reasoningModelName: row.reasoningModelName || '',
    apiKey: '',
    temperature: row.temperature ?? null,
    topP: row.topP ?? null,
    maxTokens: row.maxTokens ?? null,
    contextWindowChars: row.contextWindowChars ?? null,
    timeoutSeconds: row.timeoutSeconds ?? null,
    maxConnections: row.maxConnections ?? 50,
    maxConnectionsPerRoute: row.maxConnectionsPerRoute ?? 10,
    connectionRequestTimeoutSeconds: row.connectionRequestTimeoutSeconds ?? 30,
    idleTimeoutSeconds: row.idleTimeoutSeconds ?? 60,
    connectionTtlSeconds: row.connectionTtlSeconds ?? 300,
    connectTimeoutSeconds: row.connectTimeoutSeconds ?? 30,
    reasoningEffort: row.reasoningEffort || '',
    thinkingType: row.thinkingType || '',
    returnThinking: row.returnThinking !== false,
    logRequests: Boolean(row.logRequests),
    logResponses: Boolean(row.logResponses),
    enabled: row.enabled !== false,
    defaultModel: Boolean(row.defaultModel)
  })
  dialogVisible.value = true
}

function validateForm() {
  const modelKey = form.modelKey.trim()
  if (!modelKey) {
    ElMessage.warning('请填写模型标识')
    return false
  }
  if (!/^[A-Za-z0-9_-]{1,64}$/.test(modelKey)) {
    ElMessage.warning('模型标识仅支持 1-64 位字母、数字、下划线和短横线')
    return false
  }
  if (!form.name.trim()) {
    ElMessage.warning('请填写模型显示名称')
    return false
  }
  if (!form.baseUrl.trim()) {
    ElMessage.warning('请填写服务地址')
    return false
  }
  if (!/^https?:\/\//i.test(form.baseUrl.trim())) {
    ElMessage.warning('服务地址必须以 http:// 或 https:// 开头')
    return false
  }
  if (!form.modelName.trim()) {
    ElMessage.warning('请填写对话模型名')
    return false
  }
  if (form.topP != null && (form.topP < 0.01 || form.topP > 1)) {
    ElMessage.warning('topP 需要介于 0.01 和 1 之间，或留空不下发')
    return false
  }
  return true
}

function buildPayload() {
  return {
    modelKey: form.modelKey.trim(),
    name: form.name.trim(),
    provider: form.provider,
    baseUrl: form.baseUrl.trim(),
    modelName: form.modelName.trim(),
    reasoningModelName: form.reasoningModelName.trim(),
    // 编辑时留空表示保留原密钥；新增时留空表示不设置密钥
    apiKey: form.apiKey.trim(),
    temperature: form.temperature,
    topP: form.topP,
    maxTokens: form.maxTokens,
    contextWindowChars: form.contextWindowChars,
    timeoutSeconds: form.timeoutSeconds,
    maxConnections: form.maxConnections,
    maxConnectionsPerRoute: form.maxConnectionsPerRoute,
    connectionRequestTimeoutSeconds: form.connectionRequestTimeoutSeconds,
    idleTimeoutSeconds: form.idleTimeoutSeconds,
    connectionTtlSeconds: form.connectionTtlSeconds,
    connectTimeoutSeconds: form.connectTimeoutSeconds,
    reasoningEffort: form.reasoningEffort.trim(),
    thinkingType: form.thinkingType.trim(),
    returnThinking: form.returnThinking,
    logRequests: form.logRequests,
    logResponses: form.logResponses,
    enabled: form.enabled,
    defaultModel: form.defaultModel
  }
}

async function submitForm() {
  if (saving.value || !validateForm()) {
    return
  }
  saving.value = true
  try {
    const payload = buildPayload()
    if (editingId.value) {
      await updateAdminModel(editingId.value, payload)
      ElMessage.success('模型配置已更新')
    } else {
      await createAdminModel(payload)
      ElMessage.success('模型已创建')
    }
    dialogVisible.value = false
    await loadModels()
  } catch (error) {
    reportError(error, '保存模型配置失败')
  } finally {
    saving.value = false
  }
}

async function handleDelete(row) {
  try {
    await ElMessageBox.confirm(
      `确定删除模型「${row.name}」吗？已选择该模型的用户会自动回退到默认模型。`,
      '删除模型',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' }
    )
  } catch (error) {
    return
  }
  try {
    await deleteAdminModel(row.id)
    ElMessage.success('模型已删除')
    await loadModels()
  } catch (error) {
    reportError(error, '删除模型失败')
  }
}

onMounted(loadModels)
</script>

