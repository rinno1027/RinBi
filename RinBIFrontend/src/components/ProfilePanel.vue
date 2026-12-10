<template>
  <el-dialog
    :model-value="true"
    title="个人中心"
    width="min(520px, 94vw)"
    append-to-body
    :close-on-click-modal="false"
    class="profile-dialog"
    @close="$emit('close')"
  >
    <div class="profile-summary">
      <span class="profile-avatar">{{ userInitial }}</span>
      <div class="profile-identity">
        <strong class="profile-name">{{ displayName }}</strong>
        <span class="profile-handle">
          @{{ username }}
          <el-tag size="small" effect="plain" :type="isAdmin ? 'warning' : 'info'">
            {{ isAdmin ? '管理员' : '普通用户' }}
          </el-tag>
        </span>
      </div>
    </div>

    <div class="profile-section-head">
      <span class="profile-section-title">修改密码</span>
      <span class="profile-section-hint">长度 8-64 位</span>
    </div>
    <p class="profile-hint">
      修改成功后，当前登录保持有效，其他设备上的登录会话会立即失效。
    </p>

    <el-form
      ref="formRef"
      :model="form"
      :rules="rules"
      label-width="88px"
      class="profile-form"
      @submit.prevent
    >
      <el-form-item label="原密码" prop="oldPassword">
        <el-input
          v-model="form.oldPassword"
          type="password"
          show-password
          autocomplete="current-password"
          placeholder="请输入当前密码"
          @keyup.enter="submit"
        />
      </el-form-item>
      <el-form-item label="新密码" prop="newPassword">
        <el-input
          v-model="form.newPassword"
          type="password"
          show-password
          autocomplete="new-password"
          placeholder="请输入 8-64 位新密码"
          @keyup.enter="submit"
        />
      </el-form-item>
      <el-form-item label="确认密码" prop="confirmPassword">
        <el-input
          v-model="form.confirmPassword"
          type="password"
          show-password
          autocomplete="new-password"
          placeholder="请再次输入新密码"
          @keyup.enter="submit"
        />
      </el-form-item>
    </el-form>

    <template #footer>
      <el-button @click="$emit('close')">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="submit">
        保存新密码
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { changePassword } from '../api/auth'
import { confirmPasswordValidator, validatePassword } from '../utils/password'

const props = defineProps({
  currentUser: {
    type: Object,
    default: null
  }
})

const emit = defineEmits(['close'])

const formRef = ref(null)
const submitting = ref(false)
const form = reactive({
  oldPassword: '',
  newPassword: '',
  confirmPassword: ''
})

const rules = {
  oldPassword: [{ required: true, message: '请输入原密码', trigger: 'blur' }],
  newPassword: [{ validator: validatePassword, trigger: ['blur', 'change'] }],
  confirmPassword: [
    {
      validator: confirmPasswordValidator(() => form.newPassword),
      trigger: ['blur', 'change']
    }
  ]
}

const displayName = computed(
  () => props.currentUser?.displayName || props.currentUser?.username || '当前用户'
)
const username = computed(() => props.currentUser?.username || '—')
const isAdmin = computed(() => props.currentUser?.role === 'ADMIN')
const userInitial = computed(() =>
  String(displayName.value).trim().charAt(0).toUpperCase()
)

function resetForm() {
  form.oldPassword = ''
  form.newPassword = ''
  form.confirmPassword = ''
  formRef.value?.clearValidate()
}

async function submit() {
  if (submitting.value) {
    return
  }
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) {
    return
  }
  submitting.value = true
  try {
    await changePassword(form.oldPassword, form.newPassword)
    ElMessage.success('密码修改成功，其他设备上的登录会话已失效')
    resetForm()
    emit('close')
  } catch (error) {
    ElMessage.error(error?.message || '密码修改失败')
  } finally {
    submitting.value = false
  }
}
</script>
