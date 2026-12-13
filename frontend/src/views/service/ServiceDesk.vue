<script setup>
import {computed, nextTick, onMounted, onUnmounted, ref} from 'vue'
import {ElMessage} from 'element-plus'
import {accessHeader, get, post} from '@/net/index.js'
import {openTaskStream} from '@/net/sse.js'
import {parseStructured} from '@/utils/structured.js'

const STATUS_TEXT = {
  OPEN: '待处理', PROCESSING: '处理中', RESOLVED: '已解决', CLOSED: '已关闭',
}
const STATUS_TYPE = {
  OPEN: 'danger', PROCESSING: 'warning', RESOLVED: 'success', CLOSED: 'info',
}
const PRIORITY_TEXT = {1: '低', 2: '中', 3: '高'}

const queue = ref([])
const filterStatus = ref('OPEN')
const loading = ref(false)
const selectedId = ref(null)
const detail = ref(null)
const customer = ref(null)
const note = ref('')

const createVisible = ref(false)
const creating = ref(false)
const draft = ref({customerId: 1, type: '咨询', priority: 2, content: ''})

const knowledgeKeyword = ref('')
const knowledgeResults = ref([])
const knowledgeLoading = ref(false)

const aiRunning = ref(false)
const aiText = ref('')
const aiParsed = ref(null)
const aiTools = ref([])
const aiError = ref('')
const aiTaskId = ref(null)
let stopAi = null

const ticket = computed(() => detail.value?.ticket || null)
const actions = computed(() => detail.value?.actions || [])
const profile = computed(() => customer.value?.profile || detail.value?.customer || null)

function statusText(status) {
  return STATUS_TEXT[status] || status
}

function statusType(status) {
  return STATUS_TYPE[status] || 'info'
}

function fmtTime(value) {
  if (!value) return ''
  return String(value).replace('T', ' ').slice(0, 16)
}

function loadQueue() {
  loading.value = true
  const params = new URLSearchParams()
  if (filterStatus.value) params.set('status', filterStatus.value)
  get(`/api/ticket/queue?${params}`, (data) => {
    queue.value = data
    loading.value = false
    if (data.length && !selectedId.value) {
      selectTicket(data[0])
    }
  }, () => {
    loading.value = false
  })
}

function selectTicket(row) {
  selectedId.value = row.id
  note.value = ''
  stopAi?.()
  stopAi = null
  aiText.value = ''
  aiParsed.value = null
  aiTools.value = []
  aiError.value = ''
  loadDetail(row.id)
}

function loadDetail(id) {
  get(`/api/ticket/${id}`, (data) => {
    detail.value = data
    if (data?.ticket?.customerId) {
      get(`/api/customer/${data.ticket.customerId}`, (result) => {
        customer.value = result
      })
    }
  })
}

function refreshAll() {
  loadQueue()
  if (selectedId.value) loadDetail(selectedId.value)
}

function transition(target) {
  if (!ticket.value) return
  post(`/api/ticket/${ticket.value.id}/status`, {status: target, note: note.value},
      () => {
        ElMessage.success('状态已更新')
        note.value = ''
        refreshAll()
      })
}

function assignMe() {
  if (!ticket.value) return
  post(`/api/ticket/${ticket.value.id}/assign`, {assignee: '当前坐席'}, () => {
    ElMessage.success('已指派')
    refreshAll()
  })
}

function createTicket() {
  if (!draft.value.content.trim()) {
    ElMessage.warning('先填写工单内容')
    return
  }
  creating.value = true
  post('/api/ticket', draft.value, () => {
    creating.value = false
    createVisible.value = false
    draft.value.content = ''
    ElMessage.success('工单已创建')
    filterStatus.value = 'OPEN'
    loadQueue()
  }, () => {
    creating.value = false
  })
}

function searchKnowledge() {
  if (!knowledgeKeyword.value.trim()) return
  knowledgeLoading.value = true
  get(`/api/knowledge/search?keyword=${encodeURIComponent(knowledgeKeyword.value)}&limit=5`, (data) => {
    knowledgeResults.value = data
    knowledgeLoading.value = false
  }, () => {
    knowledgeLoading.value = false
  })
}

function aiAnalyze() {
  if (!ticket.value || aiRunning.value) return
  aiRunning.value = true
  aiError.value = ''
  aiText.value = ''
  aiParsed.value = null
  aiTools.value = []
  stopAi?.()
  const prompt = `工单 #${ticket.value.id}：客户 ${ticket.value.customerId}，`
      + `类型 ${ticket.value.type}，优先级 ${ticket.value.priority}，内容：${ticket.value.content}。`
      + '请查询客户画像、订单、未结工单和知识库，给出处理建议；'
      + '如果知识库有相关政策请引用来源。不要自动修改工单状态。'
  post('/api/agent/task', {prompt, preset: 'customer'}, (id) => {
    aiTaskId.value = id
    stopAi = openTaskStream(id, {
      headers: accessHeader(),
      onEvent: (event) => {
        const data = event.data || {}
        if (event.type === 'tool/call') {
          aiTools.value.push(data.name)
        } else if (event.type === 'assistant/message' && data.text) {
          aiText.value = data.text
        } else if (event.type === 'task/end') {
          aiRunning.value = false
          if (data.status === 'SUCCESS') {
            aiParsed.value = parseStructured(data.text || aiText.value)
          } else {
            aiError.value = data.errorMessage || data.status
          }
        }
      },
      onError: (error) => {
        aiRunning.value = false
        aiError.value = error.message || '事件流断开'
      },
    })
  }, (message) => {
    aiRunning.value = false
    aiError.value = message
  })
}

function adoptSuggestion() {
  if (!ticket.value || !aiTaskId.value) return
  post('/api/agent/action', {
    taskId: aiTaskId.value,
    type: 'follow_up',
    payload: JSON.stringify({ticketId: ticket.value.id, summary: aiParsed.value?.summary || aiText.value}),
  }, () => ElMessage.success('已记录采纳'), () => {
  })
}

onMounted(() => {
  loadQueue()
})

onUnmounted(() => {
  stopAi?.()
})
</script>

<template>
  <div class="service-desk">
    <div class="toolbar">
      <div>
        <h3 style="margin: 0">客服工作台</h3>
        <div class="subtitle">工单闭环：查看队列 → 客户 360 → AI 建议 → 流转/关闭，所有操作留审计。</div>
      </div>
      <div class="toolbar-actions">
        <el-select v-model="filterStatus" size="small" style="width: 110px" @change="loadQueue">
          <el-option label="全部" value=""/>
          <el-option v-for="(text, value) in STATUS_TEXT" :key="value" :label="text" :value="value"/>
        </el-select>
        <el-button size="small" type="primary" @click="createVisible = true">新建工单</el-button>
      </div>
    </div>

    <el-row :gutter="16">
      <el-col :span="9">
        <el-card shadow="never" v-loading="loading">
          <template #header>待办队列</template>
          <div v-if="!queue.length" class="empty">当前筛选下没有工单</div>
          <div
              v-for="row in queue"
              :key="row.id"
              class="queue-item"
              :class="{active: row.id === selectedId}"
              @click="selectTicket(row)"
          >
            <div class="queue-head">
              <span class="queue-title">#{{ row.id }} {{ row.type }}</span>
              <el-tag :type="statusType(row.status)" size="small">{{ statusText(row.status) }}</el-tag>
            </div>
            <div class="queue-line">
              {{ row.customerName || '客户' + row.customerId }} · 优先级 {{ PRIORITY_TEXT[row.priority] || row.priority }}
              · {{ fmtTime(row.createdAt) }}
            </div>
            <div class="queue-content">{{ row.content }}</div>
          </div>
        </el-card>
      </el-col>

      <el-col :span="15">
        <el-card v-if="ticket" shadow="never">
          <template #header>
            <div class="card-header">
              <span>工单 #{{ ticket.id }} · {{ ticket.type }}</span>
              <el-tag :type="statusType(ticket.status)">{{ statusText(ticket.status) }}</el-tag>
            </div>
          </template>

          <div class="content">{{ ticket.content }}</div>

          <div class="toolbar-line">
            <el-tag size="small">优先级 {{ PRIORITY_TEXT[ticket.priority] || ticket.priority }}</el-tag>
            <el-tag size="small" type="info">处理人 {{ ticket.assignee || '未指派' }}</el-tag>
            <el-tag size="small" type="info">客户 {{ profile?.name || ticket.customerId }}</el-tag>
            <el-button v-if="!ticket.assignee" size="small" @click="assignMe">指派给我</el-button>
          </div>

          <el-input v-model="note" size="small" placeholder="操作备注（可选）" style="margin: 10px 0"/>
          <div class="status-actions">
            <el-button v-if="ticket.status === 'OPEN'" size="small" type="primary"
                       @click="transition('PROCESSING')">开始处理</el-button>
            <el-button v-if="ticket.status === 'PROCESSING'" size="small" type="success"
                       @click="transition('RESOLVED')">标记解决</el-button>
            <el-button v-if="ticket.status === 'RESOLVED'" size="small" type="warning"
                       @click="transition('PROCESSING')">重新打开</el-button>
            <el-button v-if="ticket.status !== 'CLOSED'" size="small" @click="transition('CLOSED')">关闭工单</el-button>
            <el-button size="small" :loading="aiRunning" @click="aiAnalyze">让 AI 给建议</el-button>
          </div>

          <el-divider content-position="left">客户 360</el-divider>
          <div v-if="profile" class="customer-box">
            <div class="customer-line">
              {{ profile.name }} · {{ profile.city }} · 等级 {{ profile.level }}
              <el-tag v-if="profile.vip" size="small" type="danger">VIP</el-tag>
              · 累计消费 ¥{{ profile.totalSpend }}
            </div>
            <div class="muted">手机 {{ profile.phone }} · 最近活跃 {{ fmtTime(profile.lastActiveAt) }}</div>
            <div class="mini-title">最近订单</div>
            <div v-for="order in (customer?.recentOrders || [])" :key="order.orderNo" class="mini-line">
              {{ order.orderNo }} · {{ order.productName }} · ¥{{ order.amount }} · {{ order.status }}
            </div>
            <div class="mini-title">未结工单</div>
            <div v-for="item in (customer?.openTickets || [])" :key="item.id" class="mini-line">
              #{{ item.id }} {{ item.type }} · {{ statusText(item.status) }} · {{ item.content }}
            </div>
          </div>

          <el-divider content-position="left">操作时间线</el-divider>
          <el-timeline v-if="actions.length">
            <el-timeline-item
                v-for="action in actions"
                :key="action.id"
                :timestamp="fmtTime(action.createdAt)"
            >
              {{ action.operatorName }} {{ action.action }}
              {{ action.toStatus ? `→ ${statusText(action.toStatus)}` : '' }}
              <span v-if="action.note" class="muted">（{{ action.note }}）</span>
            </el-timeline-item>
          </el-timeline>
          <div v-else class="muted">暂无记录</div>

          <el-divider content-position="left">AI 建议</el-divider>
          <el-alert v-if="aiError" :title="aiError" type="error" :closable="false"/>
          <div v-if="aiTools.length" class="tool-chips">
            <el-tag v-for="tool in [...new Set(aiTools)]" :key="tool" size="small" type="warning">{{ tool }}</el-tag>
          </div>
          <div v-if="aiRunning && !aiText" class="muted">agent 正在查数据…</div>
          <template v-if="aiParsed">
            <div class="ai-summary">{{ aiParsed.summary }}</div>
            <ul v-if="aiParsed.findings?.length" class="bullet">
              <li v-for="(item, index) in aiParsed.findings" :key="index">{{ item }}</li>
            </ul>
            <el-alert v-for="(risk, index) in (aiParsed.risks || [])" :key="index" :title="risk" type="warning" :closable="false"/>
            <div v-for="(action, index) in (aiParsed.actions || [])" :key="index" class="ai-action">
              <b>{{ action.title }}</b>
              <div class="muted">{{ action.detail }}</div>
            </div>
            <el-button size="small" type="primary" @click="adoptSuggestion">采纳并记录</el-button>
          </template>
          <pre v-else-if="aiText" class="ai-text">{{ aiText }}</pre>
        </el-card>
        <el-card v-else shadow="never" class="empty-card">
          <el-empty description="左侧选一条工单"/>
        </el-card>
      </el-col>
    </el-row>

    <el-card shadow="never" style="margin-top: 16px">
      <template #header>知识库检索</template>
      <div class="knowledge-bar">
        <el-input v-model="knowledgeKeyword" size="small" placeholder="例如：退款、七天无理由、发票" @keyup.enter="searchKnowledge"/>
        <el-button size="small" :loading="knowledgeLoading" @click="searchKnowledge">搜索</el-button>
      </div>
      <div v-for="article in knowledgeResults" :key="article.id" class="knowledge-item">
        <div class="knowledge-title">[{{ article.category }}] {{ article.title }}</div>
        <div class="muted">{{ article.snippet }}</div>
      </div>
    </el-card>

    <el-dialog v-model="createVisible" title="新建工单" width="480px">
      <el-form label-width="80px">
        <el-form-item label="客户 id">
          <el-input-number v-model="draft.customerId" :min="1"/>
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="draft.type">
            <el-option v-for="type in ['咨询', '物流', '售后', '投诉']" :key="type" :label="type" :value="type"/>
          </el-select>
        </el-form-item>
        <el-form-item label="优先级">
          <el-radio-group v-model="draft.priority">
            <el-radio-button :value="1">低</el-radio-button>
            <el-radio-button :value="2">中</el-radio-button>
            <el-radio-button :value="3">高</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="内容">
          <el-input v-model="draft.content" type="textarea" :rows="3" maxlength="512" show-word-limit/>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button size="small" @click="createVisible = false">取消</el-button>
        <el-button size="small" type="primary" :loading="creating" @click="createTicket">创建</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.service-desk {
  padding: 20px;
  max-width: 1280px;
}
.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 16px;
}
.subtitle {
  font-size: 12px;
  color: #909399;
  margin-top: 4px;
}
.toolbar-actions {
  display: flex;
  gap: 8px;
  align-items: center;
}
.queue-item {
  padding: 10px;
  border-radius: 6px;
  cursor: pointer;
  border: 1px solid transparent;
  margin-bottom: 8px;
}
.queue-item:hover {
  background: #f5f7fa;
}
:global(html.dark .queue-item:hover) {
  background: #2b2d30;
}
.queue-item.active {
  border-color: #409EFF;
  background: #ecf5ff;
}
:global(html.dark .queue-item.active) {
  background: #1d2a3a;
}
.queue-head {
  display: flex;
  justify-content: space-between;
  font-weight: 600;
}
.queue-line {
  font-size: 12px;
  color: #909399;
  margin: 4px 0;
}
.queue-content {
  font-size: 13px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.content {
  font-size: 15px;
  padding: 10px;
  background: #f5f7fa;
  border-radius: 6px;
}
:global(html.dark .content) {
  background: #2b2d30;
}
.toolbar-line {
  display: flex;
  gap: 8px;
  align-items: center;
  margin-top: 10px;
  flex-wrap: wrap;
}
.status-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.customer-line {
  font-size: 14px;
  font-weight: 600;
}
.muted {
  color: #909399;
  font-size: 12px;
  margin-top: 4px;
}
.mini-title {
  font-size: 12px;
  color: #909399;
  margin-top: 10px;
  margin-bottom: 4px;
}
.mini-line {
  font-size: 13px;
  line-height: 1.8;
}
.tool-chips {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  margin-bottom: 8px;
}
.ai-summary {
  font-weight: 600;
  margin-bottom: 8px;
}
.bullet {
  margin: 0 0 8px;
  padding-left: 20px;
  line-height: 1.8;
}
.ai-action {
  border: 1px solid #ebeef5;
  border-radius: 6px;
  padding: 8px;
  margin-bottom: 8px;
}
:global(html.dark .ai-action) {
  border-color: #3a3d42;
}
.ai-text {
  white-space: pre-wrap;
  font-size: 13px;
}
.empty {
  color: #909399;
  text-align: center;
  padding: 20px;
}
.empty-card {
  min-height: 300px;
}
.knowledge-bar {
  display: flex;
  gap: 8px;
  margin-bottom: 10px;
}
.knowledge-item {
  padding: 6px 0;
  border-bottom: 1px dashed #ebeef5;
}
.knowledge-title {
  font-weight: 600;
  font-size: 13px;
}
</style>
