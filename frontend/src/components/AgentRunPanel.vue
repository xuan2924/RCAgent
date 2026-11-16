<script setup lang="ts">
import { ref, watch } from 'vue'
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { FileSearch } from 'lucide-vue-next'
import { agent, subscribeRun, evidenceNavigation, type RunEvent, type StreamState } from '../api/agent'
import Button from './ui/button/Button.vue'
import ReportKnowledgeImport from './ReportKnowledgeImport.vue'
import RecommendationList from './RecommendationList.vue'
import RecoveryPanel from './RecoveryPanel.vue'
const props = defineProps<{ taskId: string; status: string }>()
const client = useQueryClient()
const state = ref<StreamState>('closed'), selectedRun = ref(''), reconnect = ref(0)
const children = useQuery({ queryKey: ['child-executions', () => props.taskId], queryFn: () => agent.children(props.taskId),
  refetchInterval: () => ['QUEUED', 'RUNNING', 'WAITING_APPROVAL'].includes(props.status) ? 3000 : false })
const childStates = { RUNNING: '分析中', COMPLETED: '子分析完成，非最终报告', FAILED: '分析失败', INTERRUPTED: '父运行中断或权限失效' }
const report = useQuery({ queryKey: ['report', () => props.taskId], queryFn: () => agent.report(props.taskId), refetchInterval: 3000 })
const events = useQuery({ queryKey: ['run-events', () => props.taskId],
  structuralSharing: (previous, incoming) => {
    const byId = new Map<string, RunEvent>()
    for (const event of [...((previous as RunEvent[] | undefined) ?? []), ...(incoming as RunEvent[])]) byId.set(event.id, event)
    return [...byId.values()].sort((a, b) => BigInt(a.id) < BigInt(b.id) ? -1 : 1).slice(-2000)
  }, queryFn: async () => {
  const result: RunEvent[] = []
  let cursor = '0'
  // Server bounds runs and calls; cap rendered history rather than unbounded DOM growth.
  for (let page = 0; page < 20; page++) {
    const batch = await agent.events(props.taskId, cursor); result.push(...batch)
    if (batch.length < 100) break
    cursor = batch.at(-1)!.id
  }
  return result
} })
const evidence = useQuery({ queryKey: ['run-evidence', () => props.taskId, selectedRun],
  queryFn: () => agent.evidence(props.taskId, selectedRun.value), enabled: () => !!selectedRun.value })
watch(() => props.taskId, () => { selectedRun.value = '' })
watch([() => props.taskId, () => props.status, reconnect], ([id, status], _, cleanup) => {
  if (!['QUEUED', 'RUNNING', 'WAITING_APPROVAL'].includes(status)) { state.value = 'closed'; void events.refetch(); void report.refetch(); void children.refetch(); return }
  if (typeof EventSource === 'undefined') return
  const close = subscribeRun(id, event => {
    client.setQueryData<RunEvent[]>(['run-events', id], old => {
      const list = old ?? []
      return list.some(item => item.id === event.id) ? list : [...list, event].sort((a, b) => BigInt(a.id) < BigInt(b.id) ? -1 : 1).slice(-2000)
    })
    if (event.type === 'EVIDENCE_SAVED') void evidence.refetch()
    if (event.type === 'REPORT_DRAFT') void report.refetch()
    if (event.type.startsWith('CHILD_')) void children.refetch()
    if (event.type.startsWith('APPROVAL_')) {
      void client.invalidateQueries({ queryKey: ['approvals', id] }); void client.invalidateQueries({ queryKey: ['task', id] })
    }
  }, value => { state.value = value }, () => {
    void events.refetch(); void report.refetch(); void children.refetch(); void client.invalidateQueries({ queryKey: ['approvals', id] }); void client.invalidateQueries({ queryKey: ['task', id] })
  })
  cleanup(close)
}, { immediate: true })
const streamLabels = { connecting: '正在连接事件流', connected: '事件流已连接', reconnecting: '连接中断，正在重连；任务状态以服务器为准', failed: '事件连接失败；请检查登录状态后重试', closed: '事件流未连接；以下为持久化记录' }
</script>
<template>
  <RecoveryPanel :task-id="taskId" @evidence="selectedRun = $event" />
  <section class="panel log-results" aria-label="诊断运行记录">
    <div class="section-heading"><h2>执行记录与证据</h2><span class="badge">{{ streamLabels[state] }}</span></div>
    <Button v-if="state === 'failed'" variant="outline" @click="reconnect++">重新连接事件流</Button>
    <p class="help">仅展示工具与证据摘要，不展示模型内部思考。点击运行记录可查看该次运行的证据。</p>
    <p v-if="events.isPending.value" role="status">正在读取运行记录…</p>
    <p v-else-if="events.error.value" class="error" role="alert">{{ events.error.value.message }} <Button variant="outline" @click="events.refetch()">重试</Button></p>
    <div v-else-if="!events.data.value?.length" class="empty"><FileSearch aria-hidden="true" /><p>暂无运行记录。任务开始后将在此显示查询与证据。</p></div>
    <ol v-else class="task-list">
      <li v-for="event in events.data.value" :key="event.id" class="log-record">
        <div class="section-heading">
          <time>{{ event.createdAt }}</time>
          <span class="badge">{{ event.type }}</span>
        </div>
        <p>{{ event.summary }}</p>
        <Button variant="outline" @click="selectedRun = event.runId">查看此运行证据</Button>
      </li>
    </ol>
    <template v-if="selectedRun">
      <h3>运行 {{ selectedRun }}</h3>
      <p v-if="evidence.isPending.value" role="status">正在读取证据…</p>
      <p v-else-if="evidence.error.value" class="error" role="alert">{{ evidence.error.value.message }} <Button variant="outline" @click="evidence.refetch()">重试</Button></p>
      <p v-else-if="!evidence.data.value?.length" class="notice">此运行尚无已保存证据。</p>
      <details v-for="item in evidence.data.value" :id="`evidence-${item.id}`" :key="item.id" class="log-record">
        <summary>{{ item.source }} · {{ item.id }} · {{ item.hasObservations ? '有观测，覆盖未知' : '未获得观测' }}</summary>
        <RouterLink v-if="evidenceNavigation(item.content)" :to="evidenceNavigation(item.content)!">查看关联信号与图表</RouterLink>
        <pre class="evidence-message">{{ item.content }}</pre>
      </details>
    </template>
  </section>
  <section class="panel log-results" aria-label="子角色分析">
    <h2>子角色分析</h2><p class="help">独立上下文、共享本运行证据。子角色结论由主 Agent 汇总；角色完成或失败均不是服务健康结论。</p>
    <p v-if="children.isPending.value" role="status">正在读取子角色记录…</p>
    <p v-else-if="children.error.value" class="error" role="alert">{{ children.error.value.message }} <Button variant="outline" @click="children.refetch()">重试</Button></p>
    <div v-else-if="!children.data.value?.length" class="empty"><FileSearch aria-hidden="true" /><p>暂无委派记录；主 Agent 可自主选择直接查询。</p></div>
    <details v-for="child in children.data.value ?? []" :key="child.id" class="log-record">
      <summary>{{ child.role }} · {{ childStates[child.status] }}</summary>
      <p>{{ child.goal }}</p><p class="help">子执行 {{ child.id }} · 父运行 {{ child.runId }}</p>
      <time>{{ child.createdAt }}</time><p class="help">结束时间：{{ child.completedAt ?? '暂无' }}</p>
      <p v-if="child.failure" class="error">失败类型：{{ child.failure }}</p>
      <Button variant="outline" @click="selectedRun = child.runId">查看共享证据</Button>
      <template v-if="child.report">
        <h3>子分析结果（非最终报告）</h3><p>{{ child.report.summary }}</p>
        <ul><li v-for="(cause, i) in child.report.causes" :key="i">{{ cause.description }}<p class="help">依据：{{ cause.evidenceIds.join('、') }}</p></li></ul>
        <ul><li v-for="(observation, i) in child.report.observations" :key="i">{{ observation.description }}<p class="help">依据：{{ observation.evidenceIds.join('、') }}</p></li></ul>
        <h3>数据缺失与不确定性</h3><ul><li v-for="(item, i) in [...child.report.missingData, ...child.report.uncertainties]" :key="i">{{ item }}</li></ul>
        <RecommendationList :items="child.report.recommendations" />
      </template>
    </details>
  </section>
  <section class="panel log-results" aria-label="诊断报告">
    <h2>诊断报告</h2><p class="help">任务成功完成后发布。引用仅说明依据，不能单独证明因果。</p>
    <p v-if="report.isPending.value" role="status">正在读取报告…</p>
    <p v-else-if="report.error.value" class="error" role="alert">{{ report.error.value.message }} <Button variant="outline" @click="report.refetch()">重试</Button></p>
    <p v-else-if="!report.data.value?.report" class="notice">尚无已发布报告；任务未完成、取消或失败均不代表服务健康。</p>
    <template v-else>
      <span class="badge">{{ report.data.value.report.verdict === 'CANDIDATES' ? '候选原因' : '证据不足，无法确定' }}</span>
      <p>{{ report.data.value.report.summary }}</p>
      <ReportKnowledgeImport v-if="report.data.value.runId" :key="report.data.value.runId" :task-id="taskId" :run-id="report.data.value.runId" />
      <Button v-if="report.data.value.runId" variant="outline" @click="selectedRun = report.data.value.runId">查看报告引用的证据</Button>
      <h3>受影响服务</h3><p>{{ report.data.value.report.affectedServices.join('、') || '暂无观测支持的服务' }}</p>
      <h3>候选原因</h3>
      <ul><li v-for="(cause, i) in report.data.value.report.causes" :key="i">{{ cause.description }}<p class="help">依据：{{ cause.evidenceIds.join('、') }}</p></li></ul>
      <h3>疑似故障源</h3>
      <ul><li v-for="(source, i) in report.data.value.report.suspectedSources ?? []" :key="i">{{ source.service }}<p class="help">依据：{{ source.evidenceIds.join('、') }}</p></li></ul>
      <h3>关联调用链</h3>
      <ul><li v-for="(trace, i) in report.data.value.report.relatedTraces ?? []" :key="i">{{ trace.traceId }}<p class="help">依据：{{ trace.evidenceIds.join('、') }}。从报告证据进入对应调用链页面。</p></li></ul>
      <h3>关键观测</h3>
      <ul><li v-for="(observation, i) in report.data.value.report.observations" :key="i">{{ observation.description }}<p class="help">引用：{{ observation.evidenceIds.join('、') }}</p></li></ul>
      <h3>数据缺失与不确定性</h3>
      <ul><li v-for="(item, i) in [...report.data.value.report.missingData, ...report.data.value.report.uncertainties]" :key="i">{{ item }}</li></ul>
      <RecommendationList :items="report.data.value.report.recommendations" />
    </template>
  </section>
</template>
