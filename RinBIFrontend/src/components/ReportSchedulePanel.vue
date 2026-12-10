<template>
  <section class="admin-page schedule-page">
    <div class="admin-toolbar">
      <div class="schedule-heading">
        <h2 class="schedule-title">定时任务</h2>
        <span class="admin-toolbar-hint">
          按 Cron 自动按报表取数计划导出 Excel，执行时不调用模型；可查看历史、立即生成、修改执行时间或暂停任务。
        </span>
      </div>
      <div class="admin-toolbar-actions">
        <el-button size="small" :loading="loading" @click="loadSchedules">刷新数据</el-button>
        <el-button size="small" type="primary" plain @click="$emit('close')">返回问答</el-button>
      </div>
    </div>

    <section class="admin-card">
      <div class="admin-filter-bar schedule-filter-bar">
        <div class="admin-filter-left schedule-filter-left">
          <el-input
            v-model="query.keyword"
            size="small"
            clearable
            class="schedule-filter-input"
            placeholder="任务名称 / 模板 / 用户"
            @keyup.enter="handleSearch"
            @clear="handleSearch"
          />
          <el-select
            v-model="query.status"
            size="small"
            clearable
            class="schedule-filter-status"
            placeholder="全部状态"
            @change="handleSearch"
          >
            <el-option label="运行中" value="ACTIVE" />
            <el-option label="已暂停" value="PAUSED" />
          </el-select>
          <el-button size="small" type="primary" @click="handleSearch">查询</el-button>
          <el-button size="small" @click="handleReset">重置</el-button>
        </div>
        <div class="admin-filter-right">
          <span class="admin-total">共 {{ total }} 个定时任务</span>
        </div>
      </div>

      <el-table
        v-loading="loading"
        :data="items"
        size="small"
        :empty-text="
          hasFilters ? '没有符合筛选条件的定时任务' : '暂无定时任务，在报表生成结果旁点击「定时任务」即可创建'
        "
        class="admin-table schedule-table"
      >
        <el-table-column label="任务名称" min-width="220" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="schedule-name" :title="row.summary || row.title">{{ row.title }}</div>
          </template>
        </el-table-column>

        <el-table-column label="模板" min-width="200" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="schedule-template" :title="row.templateName">{{ row.templateName }}</div>
          </template>
        </el-table-column>

        <el-table-column label="数据源" width="120" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="schedule-muted">{{ row.databaseName || row.database }}</div>
          </template>
        </el-table-column>

        <el-table-column label="执行频率" min-width="160" show-overflow-tooltip>
          <template #default="{ row }">
            <code class="schedule-cron" :title="row.zoneId">{{ row.cronExpression }}</code>
          </template>
        </el-table-column>

        <el-table-column label="状态" width="92">
          <template #default="{ row }">
            <el-tag size="small" :type="statusMeta(row.status).type" effect="light">
              {{ statusMeta(row.status).label }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column label="下次执行" width="150">
          <template #default="{ row }">
            <span class="schedule-muted">{{ row.nextRunAt ? formatScheduleTime(row.nextRunAt) : '—' }}</span>
          </template>
        </el-table-column>

        <el-table-column label="最近执行" width="190">
          <template #default="{ row }">
            <span v-if="row.lastRunAt" class="schedule-last-run">
              <span class="schedule-muted">{{ formatScheduleTime(row.lastRunAt) }}</span>
              <el-tag
                v-if="row.lastStatus"
                size="small"
                :type="row.lastStatus === 'SUCCESS' ? 'success' : 'danger'"
                effect="plain"
              >
                {{ row.lastStatus === 'SUCCESS' ? '成功' : '失败' }}
              </el-tag>
            </span>
            <span v-else class="schedule-muted">尚未执行</span>
          </template>
        </el-table-column>

        <el-table-column v-if="isAdmin" label="所属用户" width="140" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="schedule-owner" :title="row.ownerUsername">
              {{ row.ownerDisplayName || row.ownerUsername || '—' }}
            </div>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="330" fixed="right">
          <template #default="{ row }">
            <el-button
              link
              type="primary"
              size="small"
              :loading="runningId === row.scheduleId"
              @click="runNow(row)"
            >
              立即生成
            </el-button>
            <el-button link type="primary" size="small" @click="openRecords(row)">历史</el-button>
            <el-button link type="primary" size="small" @click="openEdit(row)">修改时间</el-button>
            <el-button
              link
              :type="row.status === 'ACTIVE' ? 'warning' : 'success'"
              size="small"
              @click="toggleStatus(row)"
            >
              {{ row.status === 'ACTIVE' ? '停止' : '恢复' }}
            </el-button>
            <el-button link type="primary" size="small" @click="downloadTemplate(row)">模板</el-button>
            <el-button link type="danger" size="small" @click="removeSchedule(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="admin-pagination">
        <el-pagination
          v-model:current-page="page"
          v-model:page-size="size"
          small
          background
          layout="total, prev, pager, next"
          :total="total"
          @current-change="handlePageChange"
        />
      </div>
    </section>

    <!-- 执行历史 -->
    <el-dialog
      v-model="recordsVisible"
      title="定时任务执行历史"
      width="900px"
      append-to-body
      class="schedule-records-dialog"
      @closed="handleRecordsClosed"
    >
      <div v-if="activeSchedule" class="schedule-dialog-meta">
        <div class="schedule-dialog-title">{{ activeSchedule.title }}</div>
        <div class="schedule-muted">
          执行频率 <code class="schedule-cron">{{ activeSchedule.cronExpression }}</code>
          · 模板：{{ activeSchedule.templateName }}
          · 数据源：{{ activeSchedule.databaseName || activeSchedule.database }}
        </div>
      </div>
      <el-table
        v-loading="recordsLoading"
        :data="records"
        size="small"
        empty-text="该任务还没有执行记录"
        class="admin-table schedule-records-table"
      >
        <el-table-column label="执行时间" width="160">
          <template #default="{ row }">
            <div class="schedule-muted">{{ formatScheduleTime(row.startedAt) }}</div>
          </template>
        </el-table-column>
        <el-table-column label="触发方式" width="100">
          <template #default="{ row }">
            <span class="schedule-muted">{{ triggerLabel(row.triggerType) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag
              size="small"
              :type="row.status === 'SUCCESS' ? 'success' : 'danger'"
              effect="light"
            >
              {{ row.status === 'SUCCESS' ? '成功' : '失败' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="生成文件" min-width="220">
          <template #default="{ row }">
            <span v-if="row.fileName" class="schedule-file" :title="row.fileName">
              {{ row.fileName }}
            </span>
            <span v-else class="schedule-muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="数据行数" width="90">
          <template #default="{ row }">
            <span class="schedule-muted">
              {{ Number.isFinite(row.rowCount) ? row.rowCount : '—' }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="耗时" width="90">
          <template #default="{ row }">
            <span class="schedule-muted">{{ formatElapsedText(row.elapsedMs) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="说明" min-width="200" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="schedule-muted">{{ row.message || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="90" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="row.fileId"
              link
              type="primary"
              size="small"
              :loading="downloadingRecordId === row.recordId"
              @click="downloadRecord(row)"
            >
              下载
            </el-button>
            <span v-else class="schedule-muted">—</span>
          </template>
        </el-table-column>
      </el-table>
      <div class="admin-pagination">
        <el-pagination
          v-model:current-page="recordsPage"
          v-model:page-size="recordsSize"
          small
          background
          layout="total, prev, pager, next"
          :total="recordsTotal"
          @current-change="handleRecordsPageChange"
        />
      </div>
    </el-dialog>

    <!-- 修改执行时间 -->
    <el-dialog
      v-model="editVisible"
      title="修改执行时间"
      width="540px"
      append-to-body
      class="schedule-edit-dialog"
    >
      <div v-if="activeSchedule" class="schedule-dialog-meta">
        <div class="schedule-dialog-title">{{ activeSchedule.title }}</div>
        <div class="schedule-muted">当前表达式：{{ activeSchedule.cronExpression }}</div>
      </div>
      <QuartzCron v-model="cronDraft" />
      <template #footer>
        <el-button :disabled="savingCron" @click="editVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingCron" @click="submitEdit">保存</el-button>
      </template>
    </el-dialog>
  </section>
</template>


<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import QuartzCron from './QuartzCron.vue'
import {
  deleteReportSchedule,
  downloadReportScheduleRecordFile,
  downloadReportScheduleTemplate,
  fetchReportScheduleRecords,
  fetchReportSchedules,
  pauseReportSchedule,
  resumeReportSchedule,
  runReportScheduleNow,
  updateReportScheduleCron
} from '../api/report'

const props = defineProps({
  currentUser: {
    type: Object,
    default: null
  }
})

defineEmits(['close'])

const isAdmin = computed(() => props.currentUser && props.currentUser.role === 'ADMIN')

const items = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(10)
const loading = ref(false)
const query = reactive({ keyword: '', status: '' })
let scheduleRequestSequence = 0

const runningId = ref(null)
const downloadingRecordId = ref(null)

const recordsVisible = ref(false)
const recordsLoading = ref(false)
const records = ref([])
const recordsTotal = ref(0)
const recordsPage = ref(1)
const recordsSize = ref(10)
const activeSchedule = ref(null)

const editVisible = ref(false)
const savingCron = ref(false)
const cronDraft = ref('')

const hasFilters = computed(
  () => Boolean(String(query.keyword || '').trim()) || Boolean(query.status)
)

onMounted(loadSchedules)

function statusMeta(status) {
  if (status === 'PAUSED') {
    return { label: '已暂停', type: 'info' }
  }
  return { label: '运行中', type: 'success' }
}

function triggerLabel(type) {
  return type === 'MANUAL' ? '手动生成' : '定时触发'
}

function formatScheduleTime(value) {
  if (!value) {
    return ''
  }
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) {
    return ''
  }
  return date.toLocaleString('zh-CN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false
  })
}

function formatElapsedText(value) {
  const elapsed = Number(value)
  if (!Number.isFinite(elapsed) || elapsed < 0) {
    return '—'
  }
  return elapsed < 1000 ? `${Math.round(elapsed)} ms` : `${(elapsed / 1000).toFixed(1)} s`
}

function replaceRow(updated) {
  if (!updated || updated.scheduleId == null) {
    return
  }
  const index = items.value.findIndex((item) => item.scheduleId === updated.scheduleId)
  if (index >= 0) {
    items.value.splice(index, 1, { ...items.value[index], ...updated })
  }
}

async function loadSchedules() {
  const sequence = ++scheduleRequestSequence
  loading.value = true
  try {
    const data = await fetchReportSchedules({
      page: page.value,
      size: size.value,
      keyword: String(query.keyword || '').trim(),
      status: query.status || ''
    })
    if (sequence !== scheduleRequestSequence) {
      return
    }
    items.value = Array.isArray(data && data.items) ? data.items : []
    total.value = Number(data && data.total) || 0
    const safePage = Number(data && data.page)
    if (Number.isFinite(safePage) && safePage > 0) {
      page.value = safePage
    }
  } catch (error) {
    if (sequence !== scheduleRequestSequence) {
      return
    }
    if (error.status !== 401) {
      ElMessage.error(`定时任务加载失败：${error.message}`)
    }
  } finally {
    if (sequence === scheduleRequestSequence) {
      loading.value = false
    }
  }
}

function handleSearch() {
  page.value = 1
  loadSchedules()
}

function handleReset() {
  query.keyword = ''
  query.status = ''
  page.value = 1
  loadSchedules()
}

function handlePageChange(nextPage) {
  page.value = nextPage
  loadSchedules()
}


async function loadRecords() {
  if (!activeSchedule.value) {
    return
  }
  recordsLoading.value = true
  try {
    const data = await fetchReportScheduleRecords({
      scheduleId: activeSchedule.value.scheduleId,
      page: recordsPage.value,
      size: recordsSize.value
    })
    records.value = Array.isArray(data && data.items) ? data.items : []
    recordsTotal.value = Number(data && data.total) || 0
    const safePage = Number(data && data.page)
    if (Number.isFinite(safePage) && safePage > 0) {
      recordsPage.value = safePage
    }
  } catch (error) {
    if (error.status !== 401) {
      ElMessage.error(`执行历史加载失败：${error.message}`)
    }
  } finally {
    recordsLoading.value = false
  }
}

function openRecords(row) {
  activeSchedule.value = row
  records.value = []
  recordsTotal.value = 0
  recordsPage.value = 1
  recordsVisible.value = true
  loadRecords()
}

function handleRecordsClosed() {
  activeSchedule.value = null
  records.value = []
  recordsTotal.value = 0
  recordsPage.value = 1
}

function handleRecordsPageChange(nextPage) {
  recordsPage.value = nextPage
  loadRecords()
}

async function runNow(row) {
  if (runningId.value != null) {
    return
  }
  try {
    await ElMessageBox.confirm(
      `立即按当前取数计划生成一次报表「${row.title}」？生成过程不会调用模型。`,
      '立即生成',
      {
        type: 'info',
        confirmButtonText: '生成',
        cancelButtonText: '取消',
        distinguishCancelAndClose: true
      }
    )
  } catch (error) {
    return
  }
  runningId.value = row.scheduleId
  try {
    const record = await runReportScheduleNow(row.scheduleId)
    ElMessage.success('报表已生成')
    if (record && record.fileId) {
      try {
        await downloadReportScheduleRecordFile({
          scheduleId: row.scheduleId,
          recordId: record.recordId,
          fileName: record.fileName
        })
      } catch (error) {
        ElMessage.warning(
          error && error.message ? `报表已生成，但自动下载失败：${error.message}` : '报表已生成，但自动下载失败'
        )
      }
    }
    if (recordsVisible.value && activeSchedule.value) {
      recordsPage.value = 1
      await loadRecords()
    }
    await loadSchedules()
  } catch (error) {
    if (error.status !== 401) {
      ElMessage.error(error && error.message ? `生成失败：${error.message}` : '生成失败，请稍后重试')
    }
  } finally {
    runningId.value = null
  }
}

async function downloadRecord(record) {
  if (!record || !record.fileId || downloadingRecordId.value != null) {
    return
  }
  downloadingRecordId.value = record.recordId
  try {
    await downloadReportScheduleRecordFile({
      scheduleId: record.scheduleId,
      recordId: record.recordId,
      fileName: record.fileName
    })
    ElMessage.success('报表已开始下载')
  } catch (error) {
    ElMessage.error(error && error.message ? `下载失败：${error.message}` : '下载失败')
  } finally {
    downloadingRecordId.value = null
  }
}

async function downloadTemplate(row) {
  try {
    await downloadReportScheduleTemplate({
      scheduleId: row.scheduleId,
      templateName: row.templateName
    })
    ElMessage.success('模板已开始下载')
  } catch (error) {
    ElMessage.error(error && error.message ? `模板下载失败：${error.message}` : '模板下载失败')
  }
}

function openEdit(row) {
  activeSchedule.value = row
  cronDraft.value = row.cronExpression
  editVisible.value = true
}

async function submitEdit() {
  if (!activeSchedule.value || savingCron.value) {
    return
  }
  const cron = String(cronDraft.value || '').trim()
  if (!cron) {
    ElMessage.warning('请选择执行频率或填写 Cron 表达式')
    return
  }
  if (cron === activeSchedule.value.cronExpression) {
    editVisible.value = false
    return
  }
  savingCron.value = true
  try {
    const updated = await updateReportScheduleCron({
      scheduleId: activeSchedule.value.scheduleId,
      cronExpression: cron
    })
    replaceRow(updated)
    editVisible.value = false
    ElMessage.success('执行时间已修改')
    await loadSchedules()
  } catch (error) {
    if (error.status !== 401) {
      ElMessage.error(
        error && error.message ? `修改执行时间失败：${error.message}` : '修改执行时间失败'
      )
    }
  } finally {
    savingCron.value = false
  }
}

async function toggleStatus(row) {
  const pausing = row.status === 'ACTIVE'
  try {
    await ElMessageBox.confirm(
      pausing
        ? `停止「${row.title}」后将不再按计划自动生成，任务与历史仍保留。是否继续？`
        : `恢复「${row.title}」后将按当前 Cron 表达式继续自动生成。是否继续？`,
      pausing ? '停止定时任务' : '恢复定时任务',
      {
        type: 'warning',
        confirmButtonText: pausing ? '停止' : '恢复',
        cancelButtonText: '取消',
        distinguishCancelAndClose: true
      }
    )
  } catch (error) {
    return
  }
  try {
    const updated = pausing
      ? await pauseReportSchedule(row.scheduleId)
      : await resumeReportSchedule(row.scheduleId)
    replaceRow(updated)
    ElMessage.success(pausing ? '定时任务已停止' : '定时任务已恢复')
    await loadSchedules()
  } catch (error) {
    if (error.status !== 401) {
      ElMessage.error(error && error.message ? `${pausing ? '停止' : '恢复'}失败：${error.message}` : '操作失败')
    }
  }
}

async function removeSchedule(row) {
  try {
    await ElMessageBox.confirm(
      `删除定时任务「${row.title}」后，Quartz 触发器、执行历史与模板快照都会删除，且无法恢复。是否继续？`,
      '删除定时任务',
      {
        type: 'warning',
        confirmButtonText: '删除',
        cancelButtonText: '取消',
        distinguishCancelAndClose: true
      }
    )
  } catch (error) {
    return
  }
  try {
    await deleteReportSchedule(row.scheduleId)
    ElMessage.success('定时任务已删除')
    if (items.value.length === 1 && page.value > 1) {
      page.value -= 1
    }
    await loadSchedules()
  } catch (error) {
    if (error.status !== 401) {
      ElMessage.error(error && error.message ? `删除失败：${error.message}` : '删除失败')
    }
  }
}
</script>

