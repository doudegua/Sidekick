<script setup>
import {computed, nextTick, onMounted, onUnmounted, ref} from 'vue'
import {ElMessage} from 'element-plus'
import {accessHeader, get, post} from '@/net/index.js'
import {openTaskStream} from '@/net/sse.js'
import {parseStructured} from '@/utils/structured.js'

const presets = ref([])
const presetId = ref('customer')
const prompt = ref('')
const submitting = ref(false)
const taskId = ref(null)
const status = ref('')
const result = ref('')
const errorMessage = ref('')
const events = ref([])
const listRef = ref(null)
const rawVisible = ref(false)
const actionLoading = ref(false)
let stopStream = null

const preset = computed(() => presets.value.find((item) => item.id === presetId.value) || {})
const placeholder = computed(() => presetId.value === 'operations'
    ? '例如：分析近 7 天销售情况，看看哪个渠道退款率最高、接下来该做什么。'
    : '例如：客户 1 最近有什么问题？给出回复建议和处理优先级。')

const statusText = computed(() => {
  switch (status.value) {
    case 'PENDING': return '排队中'
    case 'RUNNING': return '执行中'
    case 'SUCCESS': return '已完成'
    case 'FAILED': return '失败'
    case 'TIMEOUT': return '超时'
    case 'ERROR': return '出错'
    default: return '未开始'
  }
})

const statusType = computed(() => {
  switch (status.value) {
    case 'SUCCESS': return 'success'
    case 'FAILED':
    case 'TIMEOUT':
    case 'ERROR': return 'danger'
    case 'RUNNING': return 'warning'
    default: return 'info'
  }
})

const structured = computed(() => parseStructured(result.value))

function describe(event) {
  const data = event.data || {}
  switch (event.type) {
    case 'task/snapshot':
      return {label: '任务快照', text: `当前状态：${data.status || '未知'}`, color: '#909399'}
    case 'task/start':
      return {label: '开始执行', text: `数字员工：${data.preset || presetId.value}`, color: '#409EFF'}
    case 'step/start':
      return {label: `第 ${data.step} 步`, text: `第 ${data.turn} 轮 · 第 ${data.step} 步`, color: '#909399'}
    case 'tool/call':
      return {label: '调用工具', text: `${data.name}(${data.arguments || ''})`, color: '#E6A23C'}
    case 'tool/result':
      return {label: '工具结果', text: data.text || '(空)', color: '#67C23A'}
    case 'assistant/message':
      return {label: '模型输出', text: data.text || '(无文本)', color: '#409EFF'}
    case 'turn/end':
      return {label: '本轮结束', text: `结束原因：${data.kind}`, color: data.kind === 'completed' ? '#67C23A' : '#F56C6C'}
    case 'task/end':
      return {
        label: '任务结束',
        text: `${data.status}${data.durationMs ? ` · ${data.durationMs}ms` : ''}`,
        color: data.status === 'SUCCESS' ? '#67C23A' : '#F56C6C',
      }
    default:
      return {label: event.type, text: JSON.stringify(data), color: '#909399'}
  }
}

function scrollToBottom() {
  nextTick(() => {
    const el = listRef.value
    if (el) {
      el.scrollTop = el.scrollHeight
    }
  })
}

function onEvent(event) {
  events.value.push(event)
  const data = event.data || {}
  if (event.type === 'task/snapshot') {
    status.value = data.status || status.value
  } else if (event.type === 'task/end') {
    status.value = data.status || status.value
    result.value = data.text || ''
    errorMessage.value = data.errorMessage || ''
    setTimeout(() => {
      stopStream?.()
      stopStream = null
    }, 50)
  }
  scrollToBottom()
}

function submit() {
  if (!prompt.value.trim()) {
    ElMessage.warning('先写下要 AI 员工做什么')
    return
  }
  stopStream?.()
  stopStream = null
  submitting.value = true
  events.value = []
  result.value = ''
  errorMessage.value = ''
  status.value = ''
  rawVisible.value = false

  post('/api/agent/task', {prompt: prompt.value.trim(), preset: presetId.value}, (id) => {
    submitting.value = false
    taskId.value = id
    status.value = 'PENDING'
    stopStream = openTaskStream(id, {
      headers: accessHeader(),
      onEvent,
      onError: (error) => {
        status.value = 'ERROR'
        errorMessage.value = error.message || '事件流断开'
      },
    })
  }, (message, code) => {
    submitting.value = false
    status.value = code === 429 ? 'ERROR' : ''
  })
}

function copyAction(action) {
  const text = `${action.title || ''}\n${action.detail || ''}`.trim()
  navigator.clipboard?.writeText(text)
      .then(() => ElMessage.success('已复制'))
      .catch(() => ElMessage.warning('复制失败，请手动选择'))
}

/** 把建议动作落库，形成可追踪的跟进记录 */
function recordAction(action) {
  if (!taskId.value) return
  actionLoading.value = true
  post('/api/agent/action', {
    taskId: taskId.value,
    type: 'follow_up',
    payload: JSON.stringify(action),
  }, () => {
    actionLoading.value = false
    ElMessage.success('已记录为跟进')
  }, () => {
    actionLoading.value = false
  })
}

onMounted(() => {
  get('/api/agent/presets', (data) => {
    presets.value = data
    if (data.length && !data.some((item) => item.id === presetId.value)) {
      presetId.value = data[0].id
    }
  })
})

onUnmounted(() => {
  stopStream?.()
})
</script>

<template>
  <div class="task-console">
    <el-card shadow="never" class="input-card">
      <template #header>
        <div class="card-header">
          <span>选择数字员工</span>
          <el-tag :type="statusType" size="small">{{ statusText }}</el-tag>
        </div>
      </template>

      <el-radio-group v-model="presetId" class="preset-group">
        <el-radio-button v-for="item in presets" :key="item.id" :value="item.id">
          {{ item.name }}
        </el-radio-button>
      </el-radio-group>
      <div class="preset-desc">{{ preset.description }}</div>

      <el-input
          v-model="prompt"
          type="textarea"
          :rows="4"
          maxlength="4000"
          show-word-limit
          :placeholder="placeholder"
          style="margin-top: 12px"
      />
      <div class="actions">
        <span class="hint">一次任务会消耗 token；提交有频率和每日额度限制。</span>
        <el-button type="primary" :loading="submitting" @click="submit">派给 {{ preset.name || 'AI 员工' }}</el-button>
      </div>
    </el-card>

    <div v-if="taskId" class="task-run">
      <el-card shadow="never">
        <template #header>
          <div class="card-header">
            <span>执行过程</span>
            <span class="task-id">任务 #{{ taskId }}</span>
          </div>
        </template>
        <div ref="listRef" class="event-list">
          <el-timeline v-if="events.length">
            <el-timeline-item
                v-for="(event, index) in events"
                :key="index"
                :color="describe(event).color"
                :timestamp="new Date(event.at).toLocaleTimeString()"
            >
              <div class="event-title">{{ describe(event).label }}</div>
              <pre class="event-text">{{ describe(event).text }}</pre>
            </el-timeline-item>
          </el-timeline>
          <el-empty v-else description="等待任务事件…" :image-size="72"/>
        </div>
      </el-card>

      <el-card v-if="result || errorMessage" shadow="never" style="margin-top: 16px">
        <template #header>
          <div class="card-header">
            <span>结论</span>
            <el-tag :type="statusType" size="small">{{ statusText }}</el-tag>
          </div>
        </template>

        <el-alert v-if="errorMessage" :title="errorMessage" type="error" :closable="false"/>

        <template v-else-if="structured">
          <div class="summary">{{ structured.summary }}</div>

          <div v-if="structured.findings?.length" class="section">
            <div class="section-title">关键发现</div>
            <ul class="bullet">
              <li v-for="(item, index) in structured.findings" :key="index">{{ item }}</li>
            </ul>
          </div>

          <div v-if="structured.risks?.length" class="section">
            <div class="section-title">风险</div>
            <el-alert
                v-for="(risk, index) in structured.risks"
                :key="index"
                :title="risk"
                type="warning"
                :closable="false"
                class="risk"
            />
          </div>

          <div v-if="structured.actions?.length" class="section">
            <div class="section-title">建议动作</div>
            <div v-for="(action, index) in structured.actions" :key="index" class="action-item">
              <div class="action-main">
                <div class="action-title">{{ action.title }}</div>
                <div class="action-detail">{{ action.detail }}</div>
              </div>
              <div class="action-buttons">
                <el-button size="small" @click="copyAction(action)">复制</el-button>
                <el-button size="small" type="primary" :loading="actionLoading" @click="recordAction(action)">
                  记录跟进
                </el-button>
              </div>
            </div>
          </div>

          <div v-if="structured.citations?.length" class="section">
            <div class="section-title">数据来源</div>
            <el-tag v-for="(cite, index) in structured.citations" :key="index" size="small" class="cite">
              {{ cite }}
            </el-tag>
          </div>

          <el-collapse v-model="rawVisible" style="margin-top: 8px">
            <el-collapse-item title="查看原始输出" name="raw">
              <pre class="result-text">{{ result }}</pre>
            </el-collapse-item>
          </el-collapse>
        </template>

        <template v-else>
          <pre class="result-text">{{ result }}</pre>
        </template>
      </el-card>
    </div>
  </div>
</template>

<style scoped>
.task-console {
  padding: 20px;
  max-width: 1080px;
}

.input-card :deep(.el-card__body) {
  padding-top: 8px;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.preset-group {
  margin-bottom: 6px;
}

.preset-desc {
  font-size: 12px;
  color: #909399;
}

.actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 12px;
}

.hint {
  font-size: 12px;
  color: #909399;
}

.event-list {
  max-height: 320px;
  overflow-y: auto;
  padding-right: 8px;
}

.event-title {
  font-weight: 600;
  margin-bottom: 2px;
}

.event-text {
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
  font-size: 12px;
  color: #606266;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}

.task-id {
  font-size: 12px;
  color: #909399;
}

.summary {
  font-size: 15px;
  line-height: 1.7;
  padding: 12px;
  background: #f5f7fa;
  border-radius: 6px;
}

:global(html.dark .summary) {
  background: #2b2d30;
}

.section {
  margin-top: 16px;
}

.section-title {
  font-weight: 600;
  margin-bottom: 8px;
}

.bullet {
  margin: 0;
  padding-left: 20px;
  line-height: 1.8;
}

.risk {
  margin-bottom: 6px;
}

.action-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 12px;
  border: 1px solid #ebeef5;
  border-radius: 6px;
  margin-bottom: 8px;
}

:global(html.dark .action-item) {
  border-color: #3a3d42;
}

.action-title {
  font-weight: 600;
}

.action-detail {
  font-size: 12px;
  color: #909399;
  margin-top: 2px;
}

.action-buttons {
  display: flex;
  gap: 8px;
  flex-shrink: 0;
}

.cite {
  margin-right: 6px;
}

.result-text {
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
