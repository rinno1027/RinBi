
<template>
  <div class="cron-editor">
    <!-- 模式切换 -->
    <div class="cron-tabs">
      <button
        v-for="item in modes"
        :key="item.value"
        :class="{ active: mode === item.value }"
        @click="mode = item.value"
      >
        {{ item.label }}
      </button>
    </div>

    <div v-if="mode === 'every'" class="cron-content">
      <div class="form-line">
        <span>每隔</span>
        <input
          v-model.number="interval"
          type="number"
          :min="intervalUnit === 'minute' ? 5 : 1"
          :max="intervalUnit === 'minute' ? 59 : 23"
        >
        <select v-model="intervalUnit">
          <option value="minute">分钟</option>
          <option value="hour">小时</option>
        </select>
        <span>执行一次</span>
      </div>
      <div class="hint">高频任务会被后端拒绝，最小执行间隔为 5 分钟</div>
    </div>

    <div v-else-if="mode === 'daily'" class="cron-content">
      <div class="form-line">
        <span>每天</span>
        <TimeInput v-model="dailyTime" />
        <span>执行</span>
      </div>
    </div>

    <div v-else-if="mode === 'weekly'" class="cron-content">
      <div class="form-label">选择执行日期</div>
      <div class="week-list">
        <button
          v-for="day in weekOptions"
          :key="day.value"
          :class="{ selected: weekDays.includes(day.value) }"
          @click="toggleWeek(day.value)"
        >
          {{ day.label }}
        </button>
      </div>
      <div class="form-line">
        <span>执行时间</span>
        <TimeInput v-model="weeklyTime" />
      </div>
    </div>

    <div v-else-if="mode === 'monthly'" class="cron-content">
      <div class="form-line">
        <span>每月</span>
        <select v-model.number="monthDay">
          <option v-for="n in 31" :key="n" :value="n">
            {{ n }} 号
          </option>
          <option :value="-1">最后一天</option>
        </select>
        <span>执行</span>
      </div>
      <div class="form-line">
        <span>执行时间</span>
        <TimeInput v-model="monthlyTime" />
      </div>
    </div>

    <div v-else-if="mode === 'yearly'" class="cron-content">
      <div class="form-line">
        <span>每年</span>
        <select v-model.number="yearMonth">
          <option v-for="(m, i) in 12" :key="i" :value="i + 1">
            {{ i + 1 }} 月
          </option>
        </select>
        <select v-model.number="yearDay">
          <option v-for="n in 31" :key="n" :value="n">
            {{ n }} 日
          </option>
        </select>
      </div>
      <div class="form-line">
        <span>执行时间</span>
        <TimeInput v-model="yearlyTime" />
      </div>
    </div>

    <div v-else class="cron-content">
      <div class="form-label">Quartz Cron 表达式</div>
      <input
        v-model="customCron"
        class="cron-input"
        placeholder="例如：0 0 9 * * ?"
      >
      <div class="hint">
        格式：秒 分 时 日 月 星期 [年]
      </div>
    </div>

    <!-- 表达式预览 -->
    <div class="cron-preview">
      <div class="preview-heading">
        <span>生成的 Cron 表达式</span>
        <button class="copy-btn" @click="copyCron">复制</button>
      </div>

      <div class="cron-expression">{{ cronExpression }}</div>

      <div class="cron-description">
        <span class="status-dot" :class="{ error: !valid }"></span>
        {{ valid ? description : errorMessage }}
      </div>
    </div>

    <!-- 字段说明 -->
    <div class="cron-fields">
      <span>秒</span>
      <span>分钟</span>
      <span>小时</span>
      <span>日</span>
      <span>月</span>
      <span>星期</span>
      <span>年（可选）</span>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, watch, defineComponent, h } from 'vue'

const props = defineProps({
  modelValue: {
    type: String,
    default: '0 0 9 * * ?'
  }
})

const emit = defineEmits(['update:modelValue', 'change', 'confirm'])

// 时间选择器
const TimeInput = defineComponent({
  props: {
    modelValue: { type: String, default: '09:00' }
  },
  emits: ['update:modelValue'],
  setup(props, { emit }) {
    return () => h('input', {
      type: 'time',
      value: props.modelValue,
      class: 'time-input',
      onInput: e => emit('update:modelValue', e.target.value)
    })
  }
})

const modes = [
  { label: '按间隔', value: 'every' },
  { label: '每天', value: 'daily' },
  { label: '每周', value: 'weekly' },
  { label: '每月', value: 'monthly' },
  { label: '每年', value: 'yearly' },
  { label: '自定义', value: 'custom' }
]

const weekOptions = [
  { label: '周日', value: 1 },
  { label: '周一', value: 2 },
  { label: '周二', value: 3 },
  { label: '周三', value: 4 },
  { label: '周四', value: 5 },
  { label: '周五', value: 6 },
  { label: '周六', value: 7 }
]

const mode = ref('daily')

const interval = ref(5)
const intervalUnit = ref('minute')

watch(intervalUnit, (unit) => {
  if (unit === 'minute') {
    interval.value = Math.min(59, Math.max(5, Number(interval.value) || 5))
  } else {
    interval.value = Math.min(23, Math.max(1, Number(interval.value) || 1))
  }
})

const dailyTime = ref('09:00')
const weeklyTime = ref('09:00')
const monthlyTime = ref('09:00')
const yearlyTime = ref('09:00')

const weekDays = ref([2, 3, 4, 5, 6])
const monthDay = ref(1)
const yearMonth = ref(1)
const yearDay = ref(1)

const customCron = ref(props.modelValue)

const timeParts = time => {
  const [hour, minute] = time.split(':').map(Number)
  return { hour, minute }
}

const formatTime = time => {
  const { hour, minute } = timeParts(time)
  return `0 ${minute} ${hour}`
}

const cronExpression = computed(() => {
  switch (mode.value) {
    case 'every': {
      const isMinute = intervalUnit.value === 'minute'
      const min = isMinute ? 5 : 1
      const max = isMinute ? 59 : 23
      const value = Math.min(max, Math.max(min, Number(interval.value) || min))
      return isMinute ? `0 0/${value} * * * ?` : `0 0 0/${value} * * ?`
    }

    case 'daily':
      return `${formatTime(dailyTime.value)} * * ?`

    case 'weekly': {
      if (!weekDays.value.length) return ''
      const days = [...weekDays.value].sort((a, b) => a - b).join(',')
      return `${formatTime(weeklyTime.value)} ? * ${days}`
    }

    case 'monthly':
      return `${formatTime(monthlyTime.value)} ${
        monthDay.value === -1 ? 'L' : monthDay.value
      } * ?`

    case 'yearly':
      return `${formatTime(yearlyTime.value)} ${yearDay.value} ${yearMonth.value} ?`

    case 'custom':
      return customCron.value.trim()

    default:
      return ''
  }
})

// Cron 基础校验
const validateCron = cron => {
  const fields = cron.trim().split(/\s+/)

  if (fields.length !== 6 && fields.length !== 7) {
    return 'Quartz 表达式必须包含 6 或 7 个字段'
  }

  if (fields[3] !== '?' && fields[5] !== '?') {
    return '日期和星期字段不能同时指定，必须有一个使用 ?'
  }

  const ranges = [
    [0, 59],
    [0, 59],
    [0, 23],
    [1, 31],
    [1, 12],
    [1, 7],
    [1970, 2199]
  ]

  for (let i = 0; i < fields.length; i++) {
    const field = fields[i]

    if (field === '*' || field === '?' || field === 'L' || field === 'LW') {
      continue
    }

    if (/^[0-9]+$/.test(field)) {
      const n = Number(field)
      if (n < ranges[i][0] || n > ranges[i][1]) {
        return `第 ${i + 1} 个字段超出范围`
      }
      continue
    }

    // 支持常用 Quartz 字符及列表、范围、步长
    if (!/^[0-9A-Z*?,/#LW\-]+$/i.test(field)) {
      return `第 ${i + 1} 个字段包含非法字符`
    }
  }

  return ''
}

const errorMessage = computed(() => validateCron(cronExpression.value))
const valid = computed(() => !errorMessage.value)

// 中文说明
const description = computed(() => {
  switch (mode.value) {
    case 'every':
      return `每隔 ${interval.value} ${
        { minute: '分钟', hour: '小时' }[intervalUnit.value]
      } 执行一次`

    case 'daily':
      return `每天 ${dailyTime.value} 执行`

    case 'weekly':
      return `每周 ${
        weekOptions
          .filter(d => weekDays.value.includes(d.value))
          .map(d => d.label)
          .join('、')
      } ${weeklyTime.value} 执行`

    case 'monthly':
      return `每月 ${
        monthDay.value === -1 ? '最后一天' : `${monthDay.value} 号`
      } ${monthlyTime.value} 执行`

    case 'yearly':
      return `每年 ${yearMonth.value} 月 ${yearDay.value} 日 ${yearlyTime.value} 执行`

    case 'custom':
      return '自定义 Quartz Cron 表达式'

    default:
      return ''
  }
})

// 周几选择
const toggleWeek = day => {
  if (weekDays.value.includes(day)) {
    weekDays.value = weekDays.value.filter(d => d !== day)
  } else {
    weekDays.value = [...weekDays.value, day]
  }
}

// 输出
watch(cronExpression, value => {
  emit('update:modelValue', value)
  emit('change', value)
})

// 外部 v-model 更新：尽量反解为可视化模式，无法识别时进入自定义模式。
watch(() => props.modelValue, value => {
  const text = String(value || '').trim()
  if (!text || text === cronExpression.value) {
    return
  }
  if (!applyCron(text)) {
    mode.value = 'custom'
    customCron.value = text
  }
})

function timeText(hour, minute) {
  return `${String(hour).padStart(2, '0')}:${String(minute).padStart(2, '0')}`
}

function applyCron(value) {
  const fields = String(value || '').trim().split(/\s+/)
  if (fields.length !== 6 || fields[0] !== '0') {
    return false
  }
  const [, minuteField, hourField, dayField, monthField, weekField] = fields
  if (/^0\/\d+$/.test(minuteField) && hourField === '*'
      && dayField === '*' && monthField === '*' && weekField === '?') {
    mode.value = 'every'
    intervalUnit.value = 'minute'
    interval.value = Math.min(59, Math.max(5, Number(minuteField.slice(2)) || 5))
    return true
  }
  if (minuteField === '0' && /^0\/\d+$/.test(hourField)
      && dayField === '*' && monthField === '*' && weekField === '?') {
    mode.value = 'every'
    intervalUnit.value = 'hour'
    interval.value = Math.min(23, Math.max(1, Number(hourField.slice(2)) || 1))
    return true
  }
  if (!/^\d+$/.test(minuteField) || !/^\d+$/.test(hourField)) {
    return false
  }
  const minute = Number(minuteField)
  const hour = Number(hourField)
  if (dayField === '*' && monthField === '*' && weekField === '?') {
    mode.value = 'daily'
    dailyTime.value = timeText(hour, minute)
    return true
  }
  if (dayField === '?' && monthField === '*' && /^[\dA-Z,]+$/.test(weekField)) {
    const dayNames = { SUN: 1, MON: 2, TUE: 3, WED: 4, THU: 5, FRI: 6, SAT: 7 }
    const days = weekField.split(',').map(item => (
      /^\d+$/.test(item) ? Number(item) : dayNames[item]
    )).filter(day => day >= 1 && day <= 7)
    if (!days.length) {
      return false
    }
    mode.value = 'weekly'
    weekDays.value = days
    weeklyTime.value = timeText(hour, minute)
    return true
  }
  if ((/^\d+$/.test(dayField) || dayField === 'L') && monthField === '*' && weekField === '?') {
    mode.value = 'monthly'
    monthDay.value = dayField === 'L' ? -1 : Number(dayField)
    monthlyTime.value = timeText(hour, minute)
    return true
  }
  if (/^\d+$/.test(dayField) && /^\d+$/.test(monthField) && weekField === '?') {
    mode.value = 'yearly'
    yearDay.value = Number(dayField)
    yearMonth.value = Number(monthField)
    yearlyTime.value = timeText(hour, minute)
    return true
  }
  return false
}

// 初始值同步到可视化控件。
if (String(props.modelValue || '').trim() && !applyCron(String(props.modelValue).trim())) {
  mode.value = 'custom'
  customCron.value = String(props.modelValue).trim()
}

const confirm = () => {
  if (!valid.value) return
  emit('confirm', cronExpression.value)
}

const copyCron = async () => {
  try {
    await navigator.clipboard.writeText(cronExpression.value)
  } catch {
    // 剪贴板不可用时可手动复制
  }
}

const reset = () => {
  mode.value = 'daily'
  interval.value = 5
  intervalUnit.value = 'minute'
  dailyTime.value = '09:00'
  weeklyTime.value = '09:00'
  monthlyTime.value = '09:00'
  yearlyTime.value = '09:00'
  weekDays.value = [2, 3, 4, 5, 6]
  monthDay.value = 1
  yearMonth.value = 1
  yearDay.value = 1
  customCron.value = '0 0 9 * * ?'
}
</script>

<style scoped>
.cron-editor {
  width: 100%;
  max-width: 620px;
  box-sizing: border-box;
  padding: 22px;
  background: #fff;
  border: 1px solid #e5e7eb;
  border-radius: 10px;
  color: #303133;
  font-size: 14px;
}

.cron-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 22px;
}

.cron-title {
  font-size: 18px;
  font-weight: 600;
}

.cron-subtitle {
  color: #909399;
  font-size: 12px;
  margin-top: 6px;
}

.cron-tag {
  color: #409eff;
  background: #ecf5ff;
  padding: 4px 10px;
  border-radius: 4px;
  font-size: 12px;
}

.cron-tabs {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  border-bottom: 1px solid #ebeef5;
  padding-bottom: 14px;
}

.cron-tabs button,
.week-list button {
  border: 1px solid #dcdfe6;
  background: #fff;
  border-radius: 5px;
  padding: 8px 13px;
  cursor: pointer;
  color: #606266;
}

.cron-tabs button.active,
.week-list button.selected {
  color: #409eff;
  background: #ecf5ff;
  border-color: #409eff;
}

.cron-content {
  min-height: 125px;
  padding: 22px 0;
}

.form-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin: 14px 0;
}

.form-line input,
.form-line select,
.cron-input {
  box-sizing: border-box;
  height: 36px;
  border: 1px solid #dcdfe6;
  border-radius: 5px;
  padding: 0 10px;
  outline: none;
  color: #303133;
}

.form-line input:focus,
.form-line select:focus,
.cron-input:focus {
  border-color: #409eff;
}

.form-line input[type="number"] {
  width: 75px;
}

.form-line select {
  min-width: 100px;
}

.time-input {
  width: 125px;
}

.form-label {
  margin-bottom: 12px;
  color: #606266;
}

.week-list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.hint {
  color: #909399;
  font-size: 12px;
  margin-top: 12px;
}

.cron-input {
  width: 100%;
  font-family: monospace;
}

.cron-preview {
  background: #f5f7fa;
  border-radius: 7px;
  padding: 16px;
}

.preview-heading {
  display: flex;
  justify-content: space-between;
  align-items: center;
  color: #606266;
  font-size: 13px;
}

.copy-btn {
  border: none;
  background: transparent;
  color: #409eff;
  cursor: pointer;
}

.cron-expression {
  font-family: monospace;
  font-size: 18px;
  font-weight: 600;
  color: #303133;
  margin: 13px 0;
  word-break: break-all;
}

.cron-description {
  color: #67c23a;
  font-size: 13px;
}

.status-dot {
  display: inline-block;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #67c23a;
  margin-right: 5px;
}

.status-dot.error {
  background: #f56c6c;
}

.cron-fields {
  display: grid;
  grid-template-columns: repeat(7, 1fr);
  gap: 5px;
  margin-top: 15px;
}

.cron-fields span {
  text-align: center;
  color: #909399;
  font-size: 11px;
}

.cron-footer {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 22px;
}

.cron-footer button {
  padding: 9px 20px;
  border-radius: 5px;
  cursor: pointer;
}

.reset-btn {
  background: #fff;
  border: 1px solid #dcdfe6;
  color: #606266;
}

.confirm-btn {
  background: #409eff;
  border: 1px solid #409eff;
  color: #fff;
}

.confirm-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

@media (max-width: 480px) {
  .cron-editor {
    padding: 14px;
  }

  .cron-tabs {
    gap: 6px;
  }

  .cron-tabs button {
    padding: 7px 9px;
  }

  .cron-fields {
    grid-template-columns: repeat(4, 1fr);
    row-gap: 10px;
  }
}
</style>
