<script setup>
import {nextTick, onMounted, onUnmounted, ref, watch} from 'vue'
import * as echarts from 'echarts'
import {ElMessage} from 'element-plus'
import {accessHeader, get, post} from '@/net/index.js'
import {openTaskStream} from '@/net/sse.js'

const days = ref(7)
const loading = ref(false)
const summary = ref({totals: {}, points: []})
const channels = ref([])
const products = ref([])

const trendRef = ref(null)
const channelRef = ref(null)
let trendChart = null
let channelChart = null

const aiRunning = ref(false)
const aiText = ref('')
const aiTools = ref([])
const aiError = ref('')
let stopAiStream = null

function fmtMoney(value) {
  const number = Number(value || 0)
  return '¥' + number.toLocaleString('zh-CN', {maximumFractionDigits: 2})
}

function fmtNumber(value) {
  return Number(value || 0).toLocaleString('zh-CN')
}

function load() {
  loading.value = true
  get(`/api/sales/summary?days=${days.value}`, (data) => {
    summary.value = data
    loading.value = false
    nextTick(renderTrend)
  }, (message) => {
    loading.value = false
    ElMessage.warning(message)
  })
  get(`/api/sales/channels?days=${days.value}`, (data) => {
    channels.value = data
    nextTick(renderChannels)
  })
  get(`/api/sales/top-products?days=${days.value}&limit=8`, (data) => {
    products.value = data
  })
}

function renderTrend() {
  if (!trendRef.value) return
  trendChart ??= echarts.init(trendRef.value)
  const points = summary.value.points || []
  trendChart.setOption({
    tooltip: {trigger: 'axis'},
    legend: {data: ['GMV', '退款金额'], top: 0},
    grid: {left: 48, right: 16, top: 36, bottom: 28},
    xAxis: {
      type: 'category',
      data: points.map((p) => String(p.day).slice(5)),
    },
    yAxis: {type: 'value'},
    series: [
      {
        name: 'GMV',
        type: 'line',
        smooth: true,
        symbolSize: 6,
        data: points.map((p) => Number(p.gmv)),
        areaStyle: {opacity: 0.12},
        itemStyle: {color: '#409EFF'},
      },
      {
        name: '退款金额',
        type: 'bar',
        barWidth: 10,
        data: points.map((p) => Number(p.refundAmount)),
        itemStyle: {color: '#F56C6C', opacity: 0.7},
      },
    ],
  }, true)
}

function renderChannels() {
  if (!channelRef.value) return
  channelChart ??= echarts.init(channelRef.value)
  channelChart.setOption({
    tooltip: {trigger: 'axis'},
    grid: {left: 48, right: 16, top: 24, bottom: 28},
    xAxis: {type: 'category', data: channels.value.map((c) => c.channel)},
    yAxis: {type: 'value'},
    series: [{
      type: 'bar',
      barWidth: 32,
      data: channels.value.map((c) => Number(c.gmv)),
      itemStyle: {
        color: (params) => ['#409EFF', '#67C23A', '#E6A23C', '#909399'][params.dataIndex % 4],
        borderRadius: [4, 4, 0, 0],
      },
      label: {show: true, position: 'top', formatter: (p) => fmtMoney(p.value)},
    }],
  }, true)
}

function resizeAll() {
  trendChart?.resize()
  channelChart?.resize()
}

watch(days, () => load())

function runAi() {
  if (aiRunning.value) return
  aiRunning.value = true
  aiError.value = ''
  aiText.value = ''
  aiTools.value = []
  stopAiStream?.()

  const prompt = `请用工具查询最近 ${days.value} 天的销售汇总、渠道对比和商品榜，`
      + '先用三句话总结经营情况，再给出三条可执行的运营建议。只依据工具返回的数据，不要编造。'
  post('/api/agent/task', {prompt}, (id) => {
    stopAiStream = openTaskStream(id, {
      headers: accessHeader(),
      onEvent: (event) => {
        const data = event.data || {}
        if (event.type === 'tool/call') {
          aiTools.value.push(data.name)
        } else if (event.type === 'assistant/message' && data.text) {
          aiText.value = data.text
        } else if (event.type === 'task/end') {
          aiRunning.value = false
          if (data.status !== 'SUCCESS') {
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

onMounted(() => {
  load()
  window.addEventListener('resize', resizeAll)
})

onUnmounted(() => {
  window.removeEventListener('resize', resizeAll)
  trendChart?.dispose()
  channelChart?.dispose()
  stopAiStream?.()
})
</script>

<template>
  <div class="sales-board">
    <div class="toolbar">
      <div>
        <h3 style="margin: 0">经营看板</h3>
        <div class="subtitle">数据来自内部订单库；同一查询会被两级缓存，刷新不再打库。</div>
      </div>
      <el-radio-group v-model="days" size="small">
        <el-radio-button :value="7">近 7 天</el-radio-button>
        <el-radio-button :value="14">近 14 天</el-radio-button>
        <el-radio-button :value="30">近 30 天</el-radio-button>
      </el-radio-group>
    </div>

    <el-row :gutter="16" class="kpis">
      <el-col :span="6">
        <el-card shadow="never"><div class="kpi-label">GMV</div>
          <div class="kpi-value">{{ fmtMoney(summary.totals.gmv) }}</div></el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="never"><div class="kpi-label">订单数</div>
          <div class="kpi-value">{{ fmtNumber(summary.totals.orders) }}</div></el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="never"><div class="kpi-label">客单价</div>
          <div class="kpi-value">{{ fmtMoney(summary.totals.avgOrder) }}</div></el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="never"><div class="kpi-label">退款金额</div>
          <div class="kpi-value danger">{{ fmtMoney(summary.totals.refundAmount) }}</div></el-card>
      </el-col>
    </el-row>

    <el-row :gutter="16">
      <el-col :span="14">
        <el-card shadow="never" v-loading="loading">
          <template #header>每日 GMV 与退款</template>
          <div ref="trendRef" class="chart"></div>
        </el-card>
      </el-col>
      <el-col :span="10">
        <el-card shadow="never">
          <template #header>渠道 GMV 对比</template>
          <div ref="channelRef" class="chart"></div>
        </el-card>
      </el-col>
    </el-row>

    <el-row :gutter="16" style="margin-top: 16px">
      <el-col :span="12">
        <el-card shadow="never">
          <template #header>商品榜</template>
          <el-table :data="products" size="small">
            <el-table-column type="index" label="#" width="48"/>
            <el-table-column prop="productName" label="商品"/>
            <el-table-column prop="orders" label="订单数" width="90"/>
            <el-table-column label="GMV" width="120">
              <template #default="{ row }">{{ fmtMoney(row.gmv) }}</template>
            </el-table-column>
          </el-table>
        </el-card>
      </el-col>
      <el-col :span="12">
        <el-card shadow="never">
          <template #header>
            <div class="card-header">
              <span>AI 经营解读</span>
              <el-button size="small" type="primary" :loading="aiRunning" @click="runAi">
                让 AI 解读
              </el-button>
            </div>
          </template>
          <el-alert v-if="aiError" :title="aiError" type="error" :closable="false"/>
          <template v-else>
            <div v-if="aiTools.length" class="tool-chips">
              <el-tag v-for="(tool, index) in [...new Set(aiTools)]" :key="index" size="small" type="warning">
                {{ tool }}
              </el-tag>
            </div>
            <div v-if="aiRunning && !aiText" class="ai-wait">agent 正在查询并分析…</div>
            <pre v-if="aiText" class="ai-text">{{ aiText }}</pre>
            <el-empty v-if="!aiRunning && !aiText" description="点右侧按钮，让 agent 读数据给结论" :image-size="60"/>
          </template>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<style scoped>
.sales-board {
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

.kpis {
  margin-bottom: 16px;
}

.kpi-label {
  font-size: 12px;
  color: #909399;
}

.kpi-value {
  font-size: 22px;
  font-weight: 600;
  margin-top: 6px;
}

.kpi-value.danger {
  color: #F56C6C;
}

.chart {
  height: 300px;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.tool-chips {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  margin-bottom: 8px;
}

.ai-wait {
  color: #909399;
  font-size: 13px;
}

.ai-text {
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
  font-size: 13px;
  line-height: 1.7;
}
</style>
