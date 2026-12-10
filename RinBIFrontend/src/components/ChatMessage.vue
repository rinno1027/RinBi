<template>
  <article class="message" :class="`message-${message.role}`">
    <div class="message-avatar" :class="message.role === 'user' ? 'avatar-user' : 'avatar-agent'">
      {{ message.role === 'user' ? '我' : 'R' }}
    </div>

    <div class="message-main">
      <template v-if="message.role === 'user'">
        <div class="user-bubble">{{ message.content }}</div>
        <div class="message-time">{{ formatTime(message.time) }}</div>
      </template>

      <template v-else>
        <div class="agent-card">
          <header class="agent-head">
            <span class="agent-name">RinBI Agent</span>
            <el-tag v-if="isStreaming" size="small" type="info" effect="light">
              {{ isThinking ? '思考中' : '生成中' }}
            </el-tag>
            <el-tag v-else-if="stopped" size="small" type="warning" effect="plain">已停止</el-tag>
            <el-tag v-else-if="status" size="small" :type="meta.type" effect="light">
              {{ meta.label }}
            </el-tag>
            <span class="message-time">{{ formatTime(message.time) }}</span>
          </header>

          <el-alert
            v-if="message.error"
            type="error"
            :closable="false"
            show-icon
            title="请求失败"
          >
            <p class="error-message">{{ message.error.message }}</p>
            <p v-if="errorDetail" class="error-code">{{ errorDetail }}</p>
          </el-alert>

          <el-alert
            v-if="stopped"
            type="info"
            :closable="false"
            show-icon
            title="已停止生成"
          >
            <p class="stop-hint">本轮内容不会保存到历史记录，已生成的部分仍保留在当前页面。</p>
          </el-alert>

          <div v-if="isStreaming && !answerHtml && !hasReasoning" class="stream-placeholder">
            <span class="typing-dots"><i></i><i></i><i></i></span>
            <span>
              {{ isReportPending
                ? '正在解析模板、规划取数并回填 Excel…'
                : response.sql ? '正在连接推理模型…' : '正在理解问题、规划并执行只读查询…' }}
            </span>
          </div>

          <div v-if="hasReasoning" class="reasoning-block">
            <div class="reasoning-head">
              <button
                type="button"
                class="reasoning-toggle"
                :aria-expanded="reasoningOpen"
                @click="reasoningOpen = !reasoningOpen"
              >
                <span class="chevron" :class="{ open: reasoningOpen }">›</span>
                {{ reasoningOpen ? '收起思考过程' : '查看思考过程' }}
              </button>
              <span class="reasoning-state">
                <template v-if="isThinking">
                  <span class="typing-dots"><i></i><i></i><i></i></span>
                  思考中
                </template>
                <template v-else>已思考</template>
              </span>
            </div>
            <pre
              v-show="reasoningOpen"
              ref="reasoningEl"
              class="reasoning-text"
              :class="{ 'is-streaming': isStreaming }"
            >{{ reasoningText }}</pre>
          </div>

          <template v-if="hasResponse">
            <el-alert
              v-if="showReasonAlert"
              :type="reasonAlertType"
              :title="meta.label"
              :description="response.reason"
              :closable="false"
              show-icon
              class="reason-alert"
            />

            <div
              v-if="answerHtml"
              class="markdown-body"
              :class="{ 'is-streaming': isStreaming }"
              v-html="answerHtml"
            ></div>

            <div v-if="report" class="report-card">
              <span class="report-badge">{{ reportKind }}</span>
              <div class="report-info">
                <span class="report-name" :title="report.fileName">{{ report.fileName }}</span>
                <span class="report-meta">
                  <template v-if="Number.isFinite(report.rowCount)">
                    {{ report.rowCount }} 行 ·
                  </template>
                  {{ formatFileSize(report.fileSize) }}
                </span>
              </div>
              <button
                type="button"
                class="report-favorite"
                :disabled="bookmarking || bookmarked"
                :title="bookmarked ? '已收藏，可在右上角报表收藏中查看' : '收藏此报表，之后可修改参数直接重新生成'"
                @click="handleCreateBookmark"
              >
                {{ bookmarked ? '已收藏' : bookmarking ? '收藏中…' : '收藏' }}
              </button>
              <button
                v-if="canCreateSchedule"
                type="button"
                class="report-schedule"
                title="创建 Quartz 定时任务，到点自动按当前取数计划导出报表，不调用模型"
                @click="openScheduleDialog"
              >
                定时任务
              </button>
              <button
                type="button"
                class="report-download"
                :disabled="downloading"
                @click="handleDownloadReport"
              >
                {{ downloading ? '下载中…' : '下载 Excel' }}
              </button>
            </div>

            <el-dialog
              v-model="scheduleVisible"
              title="创建报表定时任务"
              width="540px"
              append-to-body
              class="schedule-create-dialog"
              @closed="creatingSchedule = false"
            >
              <div class="schedule-create-meta">
                <div class="schedule-create-title">
                  {{ report ? report.fileName : '' }}
                </div>
                <div class="schedule-create-hint">
                  任务会复用当前报表的模板快照与取数计划，按 Cron 自动导出 Excel，不调用模型。
                </div>
              </div>
              <div class="schedule-create-field">
                <span class="schedule-create-label">任务名称</span>
                <el-input
                  v-model="scheduleTitle"
                  maxlength="200"
                  show-word-limit
                  clearable
                  placeholder="留空使用默认名称"
                />
              </div>
              <QuartzCron v-model="scheduleCron" />
              <template #footer>
                <el-button :disabled="creatingSchedule" @click="scheduleVisible = false">
                  取消
                </el-button>
                <el-button type="primary" :loading="creatingSchedule" @click="submitSchedule">
                  确认创建
                </el-button>
              </template>
            </el-dialog>

            <div v-if="template" class="report-card template-card">
              <span class="report-badge template-badge">{{ templateKind }}</span>
              <div class="report-info">
                <span class="report-name" :title="template.templateName">
                  {{ template.templateName }}
                </span>
                <span class="report-meta">
                  本会话模板
                  <template v-if="template.sheetSummary"> · {{ template.sheetSummary }}</template>
                  <template v-else> · {{ formatFileSize(template.fileSize) }}</template>
                </span>
              </div>
              <button
                type="button"
                class="report-download"
                :disabled="downloadingTemplate"
                @click="handleDownloadTemplate"
              >
                {{ downloadingTemplate ? '下载中…' : '下载模板' }}
              </button>
            </div>

            <ChartPanel
              v-if="charts.length"
              ref="chartPanelRef"
              :charts="charts"
              :table="response.table"
            />

            <div v-if="canExport" class="answer-actions">
              <button
                type="button"
                class="answer-action-button"
                :disabled="exporting"
                :title="exporting ? '正在生成 PDF…' : '导出回答正文与图表为 PDF'"
                @click="handleExportPdf"
              >
                <svg
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="1.8"
                  stroke-linecap="round"
                  stroke-linejoin="round"
                  aria-hidden="true"
                >
                  <path d="M12 3v11" />
                  <path d="m7.5 9.5 4.5 4.5 4.5-4.5" />
                  <path d="M4 17.5v1.5a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-1.5" />
                </svg>
                <span>{{ exporting ? '正在导出…' : '导出 PDF' }}</span>
              </button>
            </div>

            <el-alert
              v-for="(warning, index) in warnings"
              :key="`${warning}-${index}`"
              type="warning"
              :title="warning"
              :closable="false"
              show-icon
              class="warning-alert"
            />

            <div v-if="hasMeta" class="agent-meta">
              <span v-if="databaseLabel" class="meta-item">
                数据源 <strong>{{ databaseLabel }}</strong>
              </span>
              <span v-if="showInputMeta" class="meta-item">
                上下文 <strong>{{ inputCharsText }}</strong>
              </span>
              <span v-if="rowCount !== null" class="meta-item">
                返回 <strong>{{ rowCount }}</strong> 行
              </span>
              <span v-if="response.truncated" class="meta-item meta-warning">结果已截断</span>
              <span v-if="response.elapsedMs !== null && response.elapsedMs !== undefined" class="meta-item">
                耗时 <strong>{{ formatElapsed(response.elapsedMs) }}</strong>
              </span>
            </div>

            <div v-if="response.sql || sqlParamGroups.length" class="sql-block">
              <div class="sql-head">
                <button type="button" class="sql-toggle" @click="sqlOpen = !sqlOpen">
                  <span class="chevron" :class="{ open: sqlOpen }">›</span>
                  {{
                    sqlOpen
                      ? response.sql
                        ? '收起执行 SQL'
                        : '收起 SQL 参数'
                      : response.sql
                        ? '查看执行 SQL'
                        : '查看 SQL 参数'
                  }}
                </button>
                <button v-if="response.sql" type="button" class="sql-copy" @click="copySql">
                  复制
                </button>
              </div>
              <pre v-if="response.sql" v-show="sqlOpen" class="sql-code"><code>{{ response.sql }}</code></pre>
              <div v-show="sqlOpen && sqlParamGroups.length" class="sql-params">
                <div
                  v-for="group in sqlParamGroups"
                  :key="group.alias"
                  class="sql-param-group"
                >
                  <span class="sql-param-alias">{{ group.alias }}</span>
                  <span
                    v-for="param in group.params"
                    :key="`${group.alias}-${param.name}`"
                    class="sql-param-chip"
                  >
                    {{ param.label || param.name }}={{ param.value }}
                  </span>
                </div>
              </div>
            </div>

            <QueryResultTable
              v-if="showResultTable"
              :table="response.table"
              :row-count="rowCount"
              :truncated="Boolean(response.truncated)"
            />
          </template>
        </div>
      </template>
    </div>
  </article>
</template>

<script setup>
import { computed, defineAsyncComponent, nextTick, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import QueryResultTable from './QueryResultTable.vue'
import QuartzCron from './QuartzCron.vue'
import { renderMarkdown } from '../utils/markdown'
import { exportAnswerPdf } from '../utils/pdf'
import { formatElapsed, formatFileSize, formatTime, statusMeta } from '../utils/format'
import {
  createReportBookmark,
  createReportSchedule,
  downloadReportFile,
  downloadReportTemplate
} from '../api/report'

// ECharts 体积较大，仅在本次回答包含图表时才加载对应 chunk。
const ChartPanel = defineAsyncComponent(() => import('./ChartPanel.vue'))

const props = defineProps({
  message: {
    type: Object,
    required: true
  }
})

const sqlOpen = ref(false)
const reasoningOpen = ref(true)
const reasoningEl = ref(null)
const chartPanelRef = ref(null)
const exporting = ref(false)
const downloading = ref(false)
const downloadingTemplate = ref(false)
const bookmarking = ref(false)
const bookmarked = ref(false)
const scheduleVisible = ref(false)
const scheduleTitle = ref('')
const scheduleCron = ref('0 0 2 * * ?')
const creatingSchedule = ref(false)
const emit = defineEmits(['schedule-created'])

const response = computed(() => props.message.response || {})
const isStreaming = computed(() => Boolean(props.message.streaming))
// 用户主动停止（或连接断开）后由 App.vue 打上 stopped 标记：保留部分内容并单独提示。
const stopped = computed(() => Boolean(props.message.stopped))
const reasoningText = computed(() =>
  String(props.message.reasoning || response.value.reasoning || '')
)
const hasReasoning = computed(() => Boolean(reasoningText.value.trim()))
const hasResponse = computed(() => Boolean(props.message.response))
const status = computed(() => response.value.status || '')
const meta = computed(() => statusMeta(status.value))
const warnings = computed(() =>
  Array.isArray(response.value.warnings) ? response.value.warnings.filter(Boolean) : []
)
const charts = computed(() =>
  Array.isArray(response.value.charts) ? response.value.charts : []
)
const report = computed(() => {
  const value = response.value.report
  return value && value.fileId ? value : null
})
const reportKind = computed(() =>
  /\.xls$/i.test(report.value?.fileName || '') ? 'XLS' : 'XLSX'
)
// 报表 SQL 的入参：模型把用户筛选值抽成 ? 占位符，这里按 SQL 别名展示当前绑定值。
const sqlParamGroups = computed(() => {
  const specs = Array.isArray(response.value.sqlSpecs) ? response.value.sqlSpecs : []
  return specs
    .map((spec) => {
      const seen = new Set()
      const params = Array.isArray(spec.params)
        ? spec.params.filter((param) => {
            if (!param || !param.name) {
              return false
            }
            if (seen.has(param.name)) {
              return false
            }
            seen.add(param.name)
            return true
          })
        : []
      return { alias: spec.alias || 'sql', params }
    })
    .filter((group) => group.params.length)
})
// 报表没有输入参数时才能创建定时任务（关闭“启用查询参数”后生成的报表）。
const canCreateSchedule = computed(
  () => Boolean(report.value) && sqlParamGroups.value.length === 0
)
// 智能报表会话绑定的模板；数据问答消息不会带 template。
const template = computed(() => {
  const value = response.value.template
  return value && value.templateId ? value : null
})
const templateKind = computed(() =>
  /\.xls$/i.test(template.value?.templateName || '') ? 'XLS' : 'XLSX'
)
const isReportPending = computed(() => Boolean(props.message.reporting))
const rowCount = computed(() => {
  const value = response.value.rowCount
  return Number.isFinite(value) ? value : null
})
const answerHtml = computed(() => renderMarkdown(response.value.answer))
// 导出按钮放在回答正文与图表的左下方；流式生成中或没有正文/图表时不显示。
const canExport = computed(
  () => !isStreaming.value && Boolean(answerHtml.value || charts.value.length)
)
// meta 事件会先于答案分片下发 table；流式期间暂不渲染数据明细，
// 否则表格高度会把滚动容器一直推到底部，导致正在生成的答案不可见。
const showResultTable = computed(
  () => !isStreaming.value && Boolean(response.value.table)
)
// token 分片开始后即进入“生成中”，与仅思考阶段区分展示
const isThinking = computed(() => isStreaming.value && !answerHtml.value)
const showReasonAlert = computed(
  () =>
    Boolean(response.value.reason) &&
    response.value.reason !== response.value.answer &&
    status.value !== 'SUCCESS'
)
// el-alert 只接受 success / warning / info / error，danger 需要映射为 error
const reasonAlertType = computed(() => {
  const type = meta.value.type
  if (type === 'danger') {
    return 'error'
  }
  return type === 'success' ? 'info' : type
})
const databaseLabel = computed(
  () => response.value.databaseName || response.value.database || ''
)
// 数据问答每轮都会返回 inputChars / inputLimit；报表消息同样可用，但报表侧栏已有独立展示。
const inputChars = computed(() => {
  const value = Number(response.value.inputChars)
  return Number.isFinite(value) ? value : null
})
const inputLimit = computed(() => {
  const value = Number(response.value.inputLimit)
  return Number.isFinite(value) && value > 0 ? value : null
})
const inputPercent = computed(() => {
  if (inputChars.value === null || inputLimit.value === null) {
    return null
  }
  return Math.min(100, Math.round((inputChars.value / inputLimit.value) * 100))
})
const inputCharsText = computed(() => {
  if (inputChars.value === null) {
    return ''
  }
  const used = inputChars.value.toLocaleString('zh-CN')
  if (inputLimit.value === null) {
    return `${used} 字符`
  }
  return `${used} / ${inputLimit.value.toLocaleString('zh-CN')} 字符（${inputPercent.value}%）`
})
// 报表消息的模板/文件卡片旁已有上下文展示，这里只给数据问答补输入字符数。
const showInputMeta = computed(
  () => inputChars.value !== null && !template.value && !report.value
)
const hasMeta = computed(
  () =>
    Boolean(databaseLabel.value) ||
    showInputMeta.value ||
    rowCount.value !== null ||
    Boolean(response.value.truncated) ||
    (response.value.elapsedMs !== null && response.value.elapsedMs !== undefined)
)
const errorDetail = computed(() => {
  if (!props.message.error) {
    return ''
  }
  const code = props.message.error.code
  const httpStatus = props.message.error.status
  if (code && httpStatus) {
    return `错误码：${code} · HTTP ${httpStatus}`
  }
  if (code) {
    return `错误码：${code}`
  }
  return httpStatus ? `HTTP ${httpStatus}` : ''
})

// 报表出现 SQL 参数时自动展开追踪区，方便用户确认本次使用的入参。
watch(
  () => response.value.sqlSpecs,
  (specs) => {
    if (Array.isArray(specs) && specs.some((spec) => spec && spec.params && spec.params.length)) {
      sqlOpen.value = true
    }
  },
  { immediate: true, deep: true }
)

// 思考结束后自动收起，保留入口方便用户回看。
watch(isStreaming, (streaming, wasStreaming) => {
  if (wasStreaming && !streaming && hasReasoning.value) {
    reasoningOpen.value = false
  }
})

// 答案开始逐片输出后也自动收起思考过程，避免遮挡正文。
watch(isThinking, (thinking, wasThinking) => {
  if (wasThinking && !thinking && hasReasoning.value) {
    reasoningOpen.value = false
  }
})

// 思考过程持续增长时保持滚动到底部，便于看到最新推理。
watch(reasoningText, async () => {
  if (!reasoningOpen.value || !isStreaming.value) {
    return
  }
  await nextTick()
  const el = reasoningEl.value
  if (el) {
    el.scrollTop = el.scrollHeight
  }
})

// ChartPanel 为异步组件，回答刚结束时可能尚未加载完成，短暂等待可避免导出遗漏图表。
const CHART_PANEL_WAIT_TIMES = 20
const CHART_PANEL_WAIT_INTERVAL = 100

function waitForChartPanel() {
  if (!charts.value.length) {
    return Promise.resolve(null)
  }
  return new Promise((resolve) => {
    let remaining = CHART_PANEL_WAIT_TIMES
    const check = () => {
      if (chartPanelRef.value || remaining <= 0) {
        resolve(chartPanelRef.value || null)
        return
      }
      remaining -= 1
      window.setTimeout(check, CHART_PANEL_WAIT_INTERVAL)
    }
    check()
  })
}

async function handleDownloadReport() {
  if (!report.value || downloading.value) {
    return
  }
  downloading.value = true
  try {
    await downloadReportFile({
      fileId: report.value.fileId,
      fileName: report.value.fileName
    })
    ElMessage.success('报表已开始下载')
  } catch (error) {
    ElMessage.error(error && error.message ? `下载失败：${error.message}` : '报表下载失败，请稍后重试')
  } finally {
    downloading.value = false
  }
}

async function handleCreateBookmark() {
  if (!report.value || bookmarking.value || bookmarked.value) {
    return
  }
  let title = ''
  try {
    const { value } = await ElMessageBox.prompt(
      '请输入收藏名称；留空将使用默认名称「模板名称_模型名称报表导出」。',
      '收藏报表',
      {
        confirmButtonText: '收藏',
        cancelButtonText: '取消',
        inputPlaceholder: '留空使用默认名称',
        inputValidator: (input) => {
          const text = String(input || '').trim()
          if (text.length > 200) {
            return '收藏名称不能超过 200 个字符'
          }
          return true
        },
        distinguishCancelAndClose: true
      }
    )
    title = String(value || '').trim()
  } catch (error) {
    return
  }
  bookmarking.value = true
  try {
    await createReportBookmark({ fileId: report.value.fileId, title: title || undefined })
    bookmarked.value = true
    ElMessage.success('已收藏，可在右上角“报表收藏”中修改参数并重新生成')
  } catch (error) {
    ElMessage.error(error && error.message ? `收藏失败：${error.message}` : '收藏失败，请稍后重试')
  } finally {
    bookmarking.value = false
  }
}

function openScheduleDialog() {
  if (!report.value) {
    return
  }
  scheduleTitle.value = ''
  scheduleCron.value = '0 0 2 * * ?'
  scheduleVisible.value = true
}

async function submitSchedule() {
  if (!report.value || creatingSchedule.value) {
    return
  }
  const cron = String(scheduleCron.value || '').trim()
  if (!cron) {
    ElMessage.warning('请选择执行频率或填写 Cron 表达式')
    return
  }
  creatingSchedule.value = true
  try {
    const schedule = await createReportSchedule({
      fileId: report.value.fileId,
      cronExpression: cron,
      title: String(scheduleTitle.value || '').trim() || undefined
    })
    scheduleVisible.value = false
    ElMessage.success('定时任务已创建，已跳转到定时任务界面')
    emit('schedule-created', schedule)
  } catch (error) {
    if (error.status !== 401) {
      ElMessage.error(
        error && error.message ? `创建定时任务失败：${error.message}` : '创建定时任务失败，请稍后重试'
      )
    }
  } finally {
    creatingSchedule.value = false
  }
}

async function handleDownloadTemplate() {
  if (!template.value || downloadingTemplate.value) {
    return
  }
  downloadingTemplate.value = true
  try {
    await downloadReportTemplate({
      templateId: template.value.templateId,
      templateName: template.value.templateName
    })
    ElMessage.success('模板已开始下载')
  } catch (error) {
    ElMessage.error(
      error && error.message ? `模板下载失败：${error.message}` : '模板下载失败，请稍后重试'
    )
  } finally {
    downloadingTemplate.value = false
  }
}


async function handleExportPdf() {
  if (exporting.value || !canExport.value) {
    return
  }
  exporting.value = true
  try {
    // 等待图表组件渲染完成，确保能取到画布位图。
    await nextTick()
    const chartPanel = await waitForChartPanel()
    const chartImages =
      chartPanel && typeof chartPanel.getChartImages === 'function'
        ? chartPanel.getChartImages()
        : []
    await exportAnswerPdf({
      answerHtml: answerHtml.value,
      charts: chartImages
    })
    ElMessage.success('PDF 已导出')
  } catch (error) {
    console.error('[RinBI] 导出 PDF 失败', error)
    ElMessage.error(error && error.message ? `导出失败：${error.message}` : '导出 PDF 失败，请稍后重试')
  } finally {
    exporting.value = false
  }
}

async function copySql() {
  const sql = response.value.sql
  if (!sql) {
    return
  }
  try {
    if (navigator.clipboard && window.isSecureContext) {
      await navigator.clipboard.writeText(sql)
    } else {
      const textarea = document.createElement('textarea')
      textarea.value = sql
      textarea.setAttribute('readonly', '')
      textarea.style.position = 'fixed'
      textarea.style.opacity = '0'
      document.body.appendChild(textarea)
      textarea.select()
      document.execCommand('copy')
      document.body.removeChild(textarea)
    }
    ElMessage.success('SQL 已复制')
  } catch (error) {
    ElMessage.error('复制失败，请手动选择 SQL')
  }
}
</script>
