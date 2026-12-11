<script setup>
import {computed, nextTick, onUnmounted, ref} from 'vue'
import {ElMessage} from 'element-plus'
import {accessHeader, get, post} from '@/net/index.js'
import {openTaskStream} from '@/net/sse.js'

const prompt = ref('')
const submitting = ref(false)
const taskId = ref(null)
const status = ref('')
const result = ref('')
const errorMessage = ref('')
const events = ref([])
const listRef = ref(null)
let stopStream = null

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

/** 事件到展示文案/颜色的映射；没列的按默认处理，方便以后加事件类型 */
function describe(event) {
  const data = event.data || {}
  switch (event.type) {
    case 'task/snapshot':
      return {label: '任务快照', text: `当前状态：${data.status || '未知'}`, color: '#909399'}
    case 'task/start':
      return {label: '开始执行', text: `会话 ${String(data.sessionId || '').slice(0, 18)}…`, color: '#409EFF'}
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
    ElMessage.warning('先写下要 agent 做什么')
    return
  }
  stopStream?.()
  stopStream = null
  submitting.value = true
  events.value = []
  result.value = ''
  errorMessage.value = ''
  status.value = ''

  post('/api/agent/task', { prompt: prompt.value.trim() }, (id) => {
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
    // 429 是配额/频率限制，交给默认 failure 弹提示即可，这里只保留状态
    status.value = code === 429 ? 'ERROR' : ''
  })
}

onUnmounted(() => {
  stopStream?.()
})
</script>

<template>
  <div class="task-console">
    <div class="task-input">
      <el-card shadow="never">
        <template #header>
          <div class="card-header">
            <span>提交任务</span>
            <el-tag :type="statusType" size="small">{{ statusText }}</el-tag>
          </div>
        </template>
        <el-input
            v-model="prompt"
            type="textarea"
            :rows="4"
            maxlength="4000"
            show-word-limit
            placeholder="例如：用工具查询用户 admin 的邮箱，然后只回答邮箱。"
        />
        <div class="actions">
          <span class="hint">一次任务会消耗 token；提交有频率和每日额度限制。</span>
          <el-button type="primary" :loading="submitting" @click="submit">提交任务</el-button>
        </div>
      </el-card>
    </div>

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
            <span>最终结果</span>
            <el-tag :type="statusType" size="small">{{ statusText }}</el-tag>
          </div>
        </template>
        <el-alert v-if="errorMessage" :title="errorMessage" type="error" :closable="false"/>
        <pre v-else class="result-text">{{ result }}</pre>
      </el-card>
    </div>
  </div>
</template>

<style scoped>
.task-console {
  padding: 20px;
  max-width: 1080px;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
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
  max-height: 360px;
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

.result-text {
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
