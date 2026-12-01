<template>
  <section class="admin-console">
    <div class="admin-console-tabs" role="tablist">
      <button
        v-for="tab in tabs"
        :key="tab.key"
        type="button"
        role="tab"
        class="admin-console-tab"
        :class="{ active: activeTab === tab.key }"
        :aria-selected="activeTab === tab.key"
        @click="activeTab = tab.key"
      >
        {{ tab.label }}
      </button>
    </div>

    <AdminPanel
      v-if="activeTab === 'users'"
      :current-user="currentUser"
      @close="$emit('close')"
    />
    <DataSourcePanel
      v-else-if="activeTab === 'datasources'"
      @close="$emit('close')"
    />
    <ModelPanel v-else-if="activeTab === 'models'" @close="$emit('close')" />
    <RulePanel
      v-else
      :current-user="currentUser"
      @close="$emit('close')"
      @changed="$emit('changed')"
    />
  </section>
</template>

<script setup>
import { computed, ref } from 'vue'
import AdminPanel from './AdminPanel.vue'
import DataSourcePanel from './DataSourcePanel.vue'
import ModelPanel from './ModelPanel.vue'
import RulePanel from './RulePanel.vue'

const props = defineProps({
  currentUser: {
    type: Object,
    default: null
  },
  initialTab: {
    type: String,
    default: 'users'
  }
})

defineEmits(['close', 'changed'])

const isAdmin = computed(() => props.currentUser?.role === 'ADMIN')

/**
 * 管理员看到用户 / 数据源 / 模型 / 统计规则四个标签；
 * 普通用户只会进入统计规则（App 中仅管理员显示控制台入口，这里再做一层兜底）。
 */
const tabs = computed(() =>
  isAdmin.value
    ? [
        { key: 'users', label: '用户管理' },
        { key: 'datasources', label: '数据源管理' },
        { key: 'models', label: '模型配置' },
        { key: 'rules', label: '统计规则' }
      ]
    : [{ key: 'rules', label: '统计规则' }]
)

const knownTab = tabs.value.some((tab) => tab.key === props.initialTab)
const activeTab = ref(knownTab ? props.initialTab : tabs.value[0].key)
</script>
