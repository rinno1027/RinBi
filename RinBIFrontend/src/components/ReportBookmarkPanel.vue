<template>
  <section class="admin-page bookmarks-page">
    <div class="admin-toolbar">
      <div class="bookmarks-heading">
        <h2 class="bookmarks-title">报表收藏</h2>
        <span class="admin-toolbar-hint">
          收藏后可修改参数直接重新生成，不经过模型。模板为收藏时的独立快照，删除原会话不影响收藏。
        </span>
      </div>
      <div class="admin-toolbar-actions">
        <el-button size="small" :loading="loading" @click="loadBookmarks">刷新数据</el-button>
        <el-button size="small" type="primary" plain @click="$emit('close')">返回问答</el-button>
      </div>
    </div>

    <section class="admin-card">
      <div class="admin-filter-bar bookmark-filter-bar">
        <div class="admin-filter-left bookmark-filter-left">
          <el-input
            v-model="query.title"
            size="small"
            clearable
            class="bookmark-filter-input"
            placeholder="收藏名称"
            @keyup.enter="handleSearch"
            @clear="handleSearch"
          />
          <el-input
            v-model="query.template"
            size="small"
            clearable
            class="bookmark-filter-input"
            placeholder="模板名称"
            @keyup.enter="handleSearch"
            @clear="handleSearch"
          />
          <el-select
            v-model="query.database"
            size="small"
            clearable
            filterable
            class="bookmark-filter-source"
            placeholder="全部数据源"
            :loading="loadingDataSources"
            @change="handleSearch"
          >
            <el-option
              v-for="source in dataSources"
              :key="source.key"
              :label="source.name"
              :value="source.key"
            />
          </el-select>
          <el-date-picker
            v-model="query.dateRange"
            type="daterange"
            size="small"
            value-format="YYYY-MM-DD"
            range-separator="至"
            start-placeholder="收藏开始日期"
            end-placeholder="收藏结束日期"
            class="bookmark-filter-date"
            @change="handleSearch"
          />
          <el-button size="small" type="primary" @click="handleSearch">查询</el-button>
          <el-button size="small" @click="handleReset">重置</el-button>
        </div>
        <div class="admin-filter-right">
          <span class="admin-total">共 {{ total }} 条收藏</span>
        </div>
      </div>

      <el-table
        v-loading="loading"
        :data="items"
        size="small"
        :empty-text="
          hasFilters ? '没有符合筛选条件的收藏' : '暂无收藏，生成报表后点击「收藏」即可保存'
        "
        class="admin-table bookmark-table"
      >
      <el-table-column label="收藏名称" min-width="260">
        <template #default="{ row }">
          <div class="bookmark-title" :title="row.title">{{ row.title }}</div>
        </template>
      </el-table-column>

      <el-table-column label="模板" min-width="260">
        <template #default="{ row }">
          <div class="bookmark-template" :title="row.templateName">{{ row.templateName }}</div>
        </template>
      </el-table-column>

      <el-table-column label="数据源" width="130">
        <template #default="{ row }">
          <div class="bookmark-database">{{ row.databaseName || row.database }}</div>
        </template>
      </el-table-column>

      <!-- <el-table-column label="参数" min-width="220">
        <template #default="{ row }">
          <div v-if="row.params && row.params.length" class="bookmark-params">
            <span
              v-for="param in row.params"
              :key="`${row.bookmarkId}-${param.name}`"
              class="bookmark-param"
              :title="`${param.label || param.name} = ${param.value}`"
            >
              {{ param.label || param.name }}={{ param.value }}
            </span>
          </div>
          <span v-else class="bookmark-muted">无参数</span>
        </template>
      </el-table-column> -->

      <el-table-column label="收藏时间" width="150">
        <template #default="{ row }">
          <div class="bookmark-muted">{{ formatBookmarkTime(row.createdAt) }}</div>
        </template>
      </el-table-column>

      <el-table-column label="最近生成" width="150">
        <template #default="{ row }">
          <div v-if="row.lastGeneratedAt" class="bookmark-muted">
            {{ formatBookmarkTime(row.lastGeneratedAt) }}
          </div>
        </template>
      </el-table-column>

      <el-table-column label="摘要" min-width="260" show-overflow-tooltip>
        <template #default="{ row }">
          <span class="bookmark-summary-text">{{ row.summary || '—' }}</span>
        </template>
      </el-table-column>

      <el-table-column label="操作" width="185" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="openGenerate(row)">
            生成报表
          </el-button>
          <el-button link type="primary" size="small" @click="downloadTemplate(row)">模板</el-button>
          <el-button link type="danger" size="small" @click="removeBookmark(row)">
            删除
          </el-button>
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

    <el-dialog
      v-model="generateVisible"
      title="修改参数并生成报表"
      width="560px"
      append-to-body
      class="bookmark-generate-dialog"
      @closed="handleGenerateClosed"
    >
      <div v-if="activeBookmark" class="bookmark-generate-meta">
        <div class="bookmark-generate-title">{{ activeBookmark.title }}</div>
        <div v-if="activeBookmark.summary" class="bookmark-muted">
          摘要：{{ activeBookmark.summary }}
        </div>
        <div class="bookmark-muted">
          导出模型：{{ activeBookmark.modelName || '—' }} · 模板：{{ activeBookmark.templateName }} ·
          数据源：{{ activeBookmark.databaseName || activeBookmark.database }}
        </div>
      </div>

      <el-form v-if="generateParams.length" label-width="120px" class="bookmark-generate-form">
        <el-form-item
          v-for="param in generateParams"
          :key="param.name"
          :label="param.label || param.name"
        >
          <el-input
            v-model="param.value"
            clearable
            :placeholder="paramPlaceholder(param)"
          />
          <span v-if="param.type" class="bookmark-param-type">{{ param.type }}</span>
        </el-form-item>
      </el-form>
      <el-alert
        v-else
        type="info"
        :closable="false"
        show-icon
        title="该收藏没有可修改的 SQL 参数，直接点击生成即可。"
      />

      <p class="bookmark-generate-hint">
        生成时将按收藏时的模板与填充计划以及上述参数导出新的 Excel 文件，不会调用模型。
      </p>

      <div v-if="generatedReport" class="bookmark-result">
        <span class="bookmark-result-name" :title="generatedReport.fileName">
          {{ generatedReport.fileName }}
        </span>
        <el-button type="primary" size="small" @click="downloadGenerated">
          下载 Excel
        </el-button>
      </div>

      <template #footer>
        <el-button @click="generateVisible = false">取消</el-button>
        <el-button type="primary" :loading="generating" @click="submitGenerate">
          {{ generating ? '生成中…' : '生成并下载' }}
        </el-button>
      </template>
    </el-dialog>
  </section>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  deleteReportBookmark,
  downloadReportBookmarkTemplate,
  downloadReportFile,
  fetchReportBookmarks,
  generateReportFromBookmark
} from '../api/report'
import { fetchDatabases } from '../api/agent'

defineEmits(['close'])

const items = ref([])
const loading = ref(false)
const page = ref(1)
const size = ref(10)
const total = ref(0)

const dataSources = ref([])
const loadingDataSources = ref(false)
let bookmarkRequestSequence = 0
const query = reactive({
  title: '',
  template: '',
  database: '',
  dateRange: []
})
const hasFilters = computed(
  () =>
    Boolean(String(query.title || '').trim()) ||
    Boolean(String(query.template || '').trim()) ||
    Boolean(query.database) ||
    (Array.isArray(query.dateRange) && query.dateRange.length > 0)
)

const generateVisible = ref(false)
const generating = ref(false)
const activeBookmark = ref(null)
const generateParams = ref([])
const generatedReport = ref(null)

onMounted(() => {
  loadBookmarks()
  loadDataSources()
})

async function loadDataSources() {
  if (loadingDataSources.value) {
    return
  }
  loadingDataSources.value = true
  try {
    const data = await fetchDatabases()
    dataSources.value = Array.isArray(data)
      ? data.filter((source) => source && source.key)
      : []
  } catch (error) {
    if (error.status !== 401) {
      ElMessage.error(`数据源加载失败：${error.message}`)
    }
  } finally {
    loadingDataSources.value = false
  }
}

function searchParams() {
  const range = Array.isArray(query.dateRange) ? query.dateRange : []
  return {
    title: String(query.title || '').trim(),
    template: String(query.template || '').trim(),
    database: query.database || '',
    startDate: range[0] || '',
    endDate: range[1] || ''
  }
}

async function loadBookmarks() {
  // 过滤条件变化较快时允许并发请求，由请求序号保证只采用最后一次响应。
  const sequence = ++bookmarkRequestSequence
  loading.value = true
  try {
    const filters = searchParams()
    const data = await fetchReportBookmarks({
      page: page.value,
      size: size.value,
      ...filters
    })
    if (sequence !== bookmarkRequestSequence) {
      return
    }
    items.value = Array.isArray(data && data.items) ? data.items : []
    total.value = Number(data && data.total) || 0
    const safePage = Number(data && data.page)
    if (Number.isFinite(safePage) && safePage > 0) {
      page.value = safePage
    }
  } catch (error) {
    if (sequence !== bookmarkRequestSequence) {
      return
    }
    if (error.status !== 401) {
      ElMessage.error(`报表收藏加载失败：${error.message}`)
    }
  } finally {
    if (sequence === bookmarkRequestSequence) {
      loading.value = false
    }
  }
}

function handleSearch() {
  page.value = 1
  loadBookmarks()
}

function handleReset() {
  query.title = ''
  query.template = ''
  query.database = ''
  query.dateRange = []
  page.value = 1
  loadBookmarks()
}

function handlePageChange(nextPage) {
  page.value = nextPage
  loadBookmarks()
}

async function downloadTemplate(row) {
  try {
    await downloadReportBookmarkTemplate({
      bookmarkId: row.bookmarkId,
      templateName: row.templateName
    })
    ElMessage.success('模板已开始下载')
  } catch (error) {
    ElMessage.error(error && error.message ? `模板下载失败：${error.message}` : '模板下载失败')
  }
}

async function removeBookmark(row) {
  try {
    await ElMessageBox.confirm(
      `删除收藏「${row.title}」后将同时删除其模板快照，且无法恢复。是否继续？`,
      '删除报表收藏',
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
    await deleteReportBookmark(row.bookmarkId)
    ElMessage.success('报表收藏已删除')
    if (items.value.length === 1 && page.value > 1) {
      page.value -= 1
    }
    await loadBookmarks()
  } catch (error) {
    if (error.status !== 401) {
      ElMessage.error(`删除失败：${error.message}`)
    }
  }
}

function openGenerate(row) {
  activeBookmark.value = row
  generatedReport.value = null
  generateParams.value = (Array.isArray(row.params) ? row.params : []).map((param) => ({
    name: param.name,
    label: param.label,
    type: param.type,
    value: param.value === null || param.value === undefined ? '' : String(param.value)
  }))
  generateVisible.value = true
}

function handleGenerateClosed() {
  generating.value = false
  generatedReport.value = null
  activeBookmark.value = null
  generateParams.value = []
}

// 收藏时间需要展示年份，避免跨年收藏混淆。
function formatBookmarkTime(value) {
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

function paramPlaceholder(param) {
  const type = String(param.type || '').toUpperCase()
  if (type === 'NUMBER') {
    return '请输入数字，例如 2026'
  }
  if (type === 'DATE') {
    return '请输入日期，例如 2026-01-01 或 2026-01-01 00:00:00'
  }
  if (type === 'BOOLEAN') {
    return 'true / false'
  }
  return '请输入参数值'
}


async function submitGenerate() {
  if (!activeBookmark.value || generating.value) {
    return
  }
  generating.value = true
  generatedReport.value = null
  try {
    const response = await generateReportFromBookmark({
      bookmarkId: activeBookmark.value.bookmarkId,
      params: generateParams.value.map((param) => ({
        name: param.name,
        value: param.value
      }))
    })
    const report = response && response.report
    if (!report || !report.fileId) {
      throw new Error('后端未返回报表文件')
    }
    generatedReport.value = report
    try {
      await downloadReportFile({ fileId: report.fileId, fileName: report.fileName })
      ElMessage.success('报表已重新生成并开始下载')
    } catch (error) {
      ElMessage.warning(
        error && error.message
          ? `报表已生成，但自动下载失败：${error.message}`
          : '报表已生成，但自动下载失败，请点击下方按钮下载'
      )
    }
    await loadBookmarks()
  } catch (error) {
    if (error.status !== 401) {
      ElMessage.error(
        error && error.message ? `生成报表失败：${error.message}` : '生成报表失败，请稍后重试'
      )
    }
  } finally {
    generating.value = false
  }
}

async function downloadGenerated() {
  if (!generatedReport.value) {
    return
  }
  try {
    await downloadReportFile({
      fileId: generatedReport.value.fileId,
      fileName: generatedReport.value.fileName
    })
    ElMessage.success('报表已开始下载')
  } catch (error) {
    ElMessage.error(error && error.message ? `下载失败：${error.message}` : '下载失败')
  }
}
</script>

