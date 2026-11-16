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
  <section class="bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)] mt-[var(--spacing-section)] [.grid>&]:mt-0" aria-label="诊断运行记录">
    <div class="flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0"><h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">执行记录与证据</h2><span class="inline-flex items-center gap-[0.325rem] rounded-full p-[0.15rem_0.55rem] bg-badge-subtle text-badge border border-badge-border text-[0.725rem] font-semibold tracking-[0.01em] whitespace-nowrap leading-[1.35]">{{ streamLabels[state] }}</span></div>
    <Button v-if="state === 'failed'" variant="outline" @click="reconnect++">重新连接事件流</Button>
    <p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">仅展示工具与证据摘要，不展示模型内部思考。点击运行记录可查看该次运行的证据。</p>
    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="events.isPending.value" role="status">正在读取运行记录…</p>
    <p v-else-if="events.error.value" class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere" role="alert">{{ events.error.value.message }} <Button variant="outline" @click="events.refetch()">重试</Button></p>
    <div v-else-if="!events.data.value?.length" class="flex min-h-[170px] flex-col items-center justify-center gap-[0.65rem] text-tertiary [background:linear-gradient(180deg,rgba(248,250,252,0.6)_0%,rgba(241,245,249,0.4)_100%)] [border:1px_dashed_var(--color-border)] rounded-[0.675rem] p-[1.5rem_1.25rem] text-center m-[0.4rem_0] [&_svg]:text-[#94a3b8] [&_svg]:[stroke-width:1.6]"><FileSearch aria-hidden="true" /><p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">暂无运行记录。任务开始后将在此显示查询与证据。</p></div>
    <ol v-else class="list-none p-0 m-0 flex flex-col gap-2 [&_>_li]:border [&_>_li]:border-border-subtle [&_>_li]:rounded-[0.625rem] [&_>_li]:bg-surface [&_>_li]:[transition:all_0.2s_var(--ease-out-expo)] [&_>_li:hover]:border-input-border [&_>_li:hover]:shadow-subtle [&_>_li:hover]:[transform:translateY(-1px)]">
      <li v-for="event in events.data.value" :key="event.id" class="p-[0.85rem_1rem] m-[0.5rem_0] bg-muted border border-border-subtle rounded-[0.625rem] wrap-anywhere [transition:border-color_0.2s_var(--ease-out-expo),background-color_0.2s_var(--ease-out-expo)] [ol>&]:m-0 [&:hover]:border-border [&_time]:text-secondary [&_time]:text-[length:var(--text-help)] [&_time]:tabular-nums [&_details]:text-secondary [&_details]:text-[length:var(--text-help)] [&_details]:tabular-nums [&_pre]:font-mono [&_pre]:text-[0.78125rem] [&_pre]:leading-[1.55] [&_pre]:whitespace-pre-wrap [&_pre]:wrap-anywhere [&_pre]:bg-[#0f172a] [&_pre]:text-[#e2e8f0] [&_pre]:p-[0.65rem_0.85rem] [&_pre]:rounded-[0.45rem] [&_pre]:[border:1px_solid_#1e293b] [&_pre]:m-[0.45rem_0] [&_pre]:overflow-x-auto">
        <div class="flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0">
          <time>{{ event.createdAt }}</time>
          <span class="inline-flex items-center gap-[0.325rem] rounded-full p-[0.15rem_0.55rem] bg-badge-subtle text-badge border border-badge-border text-[0.725rem] font-semibold tracking-[0.01em] whitespace-nowrap leading-[1.35]">{{ event.type }}</span>
        </div>
        <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">{{ event.summary }}</p>
        <Button variant="outline" @click="selectedRun = event.runId">查看此运行证据</Button>
      </li>
    </ol>
    <template v-if="selectedRun">
      <h3 class="text-[0.875rem] font-semibold tracking-[-0.01em] leading-[1.4] text-foreground m-[0.85rem_0_0.35rem]">运行 {{ selectedRun }}</h3>
      <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="evidence.isPending.value" role="status">正在读取证据…</p>
      <p v-else-if="evidence.error.value" class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere" role="alert">{{ evidence.error.value.message }} <Button variant="outline" @click="evidence.refetch()">重试</Button></p>
      <p v-else-if="!evidence.data.value?.length" class="m-[0.5rem_0] leading-[1.5] [&:last-child]:mb-0 bg-evidence-subtle text-[#115e59] p-[0.6rem_0.9rem] [border:1px_solid_#99f6e4] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem]">此运行尚无已保存证据。</p>
      <details v-for="item in evidence.data.value" :id="`evidence-${item.id}`" :key="item.id" class="rounded-[0.625rem] [&_>_summary]:cursor-pointer [&_>_summary]:font-medium [&_>_summary]:text-foreground [&_>_summary]:p-[0.25rem_0] [&_>_summary]:select-none [&_>_summary]:[transition:color_0.18s_var(--ease-out-expo)] [&_>_summary:hover]:text-primary p-[0.85rem_1rem] m-[0.5rem_0] bg-muted border border-border-subtle wrap-anywhere [transition:border-color_0.2s_var(--ease-out-expo),background-color_0.2s_var(--ease-out-expo)] [ol>&]:m-0 [&:hover]:border-border [&_time]:text-secondary [&_time]:text-[length:var(--text-help)] [&_time]:tabular-nums [&_details]:text-secondary [&_details]:text-[length:var(--text-help)] [&_details]:tabular-nums [&_pre]:font-mono [&_pre]:text-[0.78125rem] [&_pre]:leading-[1.55] [&_pre]:whitespace-pre-wrap [&_pre]:wrap-anywhere [&_pre]:bg-[#0f172a] [&_pre]:text-[#e2e8f0] [&_pre]:p-[0.65rem_0.85rem] [&_pre]:rounded-[0.45rem] [&_pre]:[border:1px_solid_#1e293b] [&_pre]:m-[0.45rem_0] [&_pre]:overflow-x-auto">
        <summary class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary">{{ item.source }} · {{ item.id }} · {{ item.hasObservations ? '有观测，覆盖未知' : '未获得观测' }}</summary>
        <RouterLink class="text-primary [text-decoration:none] font-medium [transition:color_0.18s_var(--ease-out-expo),opacity_0.18s_var(--ease-out-expo)] [&:hover]:text-primary-hover [&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary" v-if="evidenceNavigation(item.content)" :to="evidenceNavigation(item.content)!">查看关联信号与图表</RouterLink>
        <pre class="font-mono text-[0.78125rem] leading-[1.55] whitespace-pre-wrap wrap-anywhere bg-[#0f172a] text-[#e2e8f0] p-[0.65rem_0.85rem] rounded-[0.45rem] [border:1px_solid_#1e293b] m-[0.45rem_0] overflow-x-auto [&:is(h3,p)]:font-sans [&:is(h3,p)]:bg-transparent [&:is(h3,p)]:text-inherit [&:is(h3,p)]:p-0 [&:is(h3,p)]:border-0 [&:is(h3,p)]:m-[0_0_0.25rem]">{{ item.content }}</pre>
      </details>
    </template>
  </section>
  <section class="bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)] mt-[var(--spacing-section)] [.grid>&]:mt-0" aria-label="子角色分析">
    <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">子角色分析</h2><p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">独立上下文、共享本运行证据。子角色结论由主 Agent 汇总；角色完成或失败均不是服务健康结论。</p>
    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="children.isPending.value" role="status">正在读取子角色记录…</p>
    <p v-else-if="children.error.value" class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere" role="alert">{{ children.error.value.message }} <Button variant="outline" @click="children.refetch()">重试</Button></p>
    <div v-else-if="!children.data.value?.length" class="flex min-h-[170px] flex-col items-center justify-center gap-[0.65rem] text-tertiary [background:linear-gradient(180deg,rgba(248,250,252,0.6)_0%,rgba(241,245,249,0.4)_100%)] [border:1px_dashed_var(--color-border)] rounded-[0.675rem] p-[1.5rem_1.25rem] text-center m-[0.4rem_0] [&_svg]:text-[#94a3b8] [&_svg]:[stroke-width:1.6]"><FileSearch aria-hidden="true" /><p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">暂无委派记录；主 Agent 可自主选择直接查询。</p></div>
    <details v-for="child in children.data.value ?? []" :key="child.id" class="rounded-[0.625rem] [&_>_summary]:cursor-pointer [&_>_summary]:font-medium [&_>_summary]:text-foreground [&_>_summary]:p-[0.25rem_0] [&_>_summary]:select-none [&_>_summary]:[transition:color_0.18s_var(--ease-out-expo)] [&_>_summary:hover]:text-primary p-[0.85rem_1rem] m-[0.5rem_0] bg-muted border border-border-subtle wrap-anywhere [transition:border-color_0.2s_var(--ease-out-expo),background-color_0.2s_var(--ease-out-expo)] [ol>&]:m-0 [&:hover]:border-border [&_time]:text-secondary [&_time]:text-[length:var(--text-help)] [&_time]:tabular-nums [&_details]:text-secondary [&_details]:text-[length:var(--text-help)] [&_details]:tabular-nums [&_pre]:font-mono [&_pre]:text-[0.78125rem] [&_pre]:leading-[1.55] [&_pre]:whitespace-pre-wrap [&_pre]:wrap-anywhere [&_pre]:bg-[#0f172a] [&_pre]:text-[#e2e8f0] [&_pre]:p-[0.65rem_0.85rem] [&_pre]:rounded-[0.45rem] [&_pre]:[border:1px_solid_#1e293b] [&_pre]:m-[0.45rem_0] [&_pre]:overflow-x-auto">
      <summary class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary">{{ child.role }} · {{ childStates[child.status] }}</summary>
      <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">{{ child.goal }}</p><p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">子执行 {{ child.id }} · 父运行 {{ child.runId }}</p>
      <time>{{ child.createdAt }}</time><p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">结束时间：{{ child.completedAt ?? '暂无' }}</p>
      <p v-if="child.failure" class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere">失败类型：{{ child.failure }}</p>
      <Button variant="outline" @click="selectedRun = child.runId">查看共享证据</Button>
      <template v-if="child.report">
        <h3 class="text-[0.875rem] font-semibold tracking-[-0.01em] leading-[1.4] text-foreground m-[0.85rem_0_0.35rem]">子分析结果（非最终报告）</h3><p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">{{ child.report.summary }}</p>
        <ul><li v-for="(cause, i) in child.report.causes" :key="i">{{ cause.description }}<p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">依据：{{ cause.evidenceIds.join('、') }}</p></li></ul>
        <ul><li v-for="(observation, i) in child.report.observations" :key="i">{{ observation.description }}<p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">依据：{{ observation.evidenceIds.join('、') }}</p></li></ul>
        <h3 class="text-[0.875rem] font-semibold tracking-[-0.01em] leading-[1.4] text-foreground m-[0.85rem_0_0.35rem]">数据缺失与不确定性</h3><ul><li v-for="(item, i) in [...child.report.missingData, ...child.report.uncertainties]" :key="i">{{ item }}</li></ul>
        <RecommendationList :items="child.report.recommendations" />
      </template>
    </details>
  </section>
  <section class="bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)] mt-[var(--spacing-section)] [.grid>&]:mt-0" aria-label="诊断报告">
    <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">诊断报告</h2><p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">任务成功完成后发布。引用仅说明依据，不能单独证明因果。</p>
    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="report.isPending.value" role="status">正在读取报告…</p>
    <p v-else-if="report.error.value" class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere" role="alert">{{ report.error.value.message }} <Button variant="outline" @click="report.refetch()">重试</Button></p>
    <p v-else-if="!report.data.value?.report" class="m-[0.5rem_0] leading-[1.5] [&:last-child]:mb-0 bg-evidence-subtle text-[#115e59] p-[0.6rem_0.9rem] [border:1px_solid_#99f6e4] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem]">尚无已发布报告；任务未完成、取消或失败均不代表服务健康。</p>
    <template v-else>
      <span class="inline-flex items-center gap-[0.325rem] rounded-full p-[0.15rem_0.55rem] bg-badge-subtle text-badge border border-badge-border text-[0.725rem] font-semibold tracking-[0.01em] whitespace-nowrap leading-[1.35]">{{ report.data.value.report.verdict === 'CANDIDATES' ? '候选原因' : '证据不足，无法确定' }}</span>
      <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">{{ report.data.value.report.summary }}</p>
      <ReportKnowledgeImport v-if="report.data.value.runId" :key="report.data.value.runId" :task-id="taskId" :run-id="report.data.value.runId" />
      <Button v-if="report.data.value.runId" variant="outline" @click="selectedRun = report.data.value.runId">查看报告引用的证据</Button>
      <h3 class="text-[0.875rem] font-semibold tracking-[-0.01em] leading-[1.4] text-foreground m-[0.85rem_0_0.35rem]">受影响服务</h3><p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">{{ report.data.value.report.affectedServices.join('、') || '暂无观测支持的服务' }}</p>
      <h3 class="text-[0.875rem] font-semibold tracking-[-0.01em] leading-[1.4] text-foreground m-[0.85rem_0_0.35rem]">候选原因</h3>
      <ul><li v-for="(cause, i) in report.data.value.report.causes" :key="i">{{ cause.description }}<p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">依据：{{ cause.evidenceIds.join('、') }}</p></li></ul>
      <h3 class="text-[0.875rem] font-semibold tracking-[-0.01em] leading-[1.4] text-foreground m-[0.85rem_0_0.35rem]">疑似故障源</h3>
      <ul><li v-for="(source, i) in report.data.value.report.suspectedSources ?? []" :key="i">{{ source.service }}<p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">依据：{{ source.evidenceIds.join('、') }}</p></li></ul>
      <h3 class="text-[0.875rem] font-semibold tracking-[-0.01em] leading-[1.4] text-foreground m-[0.85rem_0_0.35rem]">关联调用链</h3>
      <ul><li v-for="(trace, i) in report.data.value.report.relatedTraces ?? []" :key="i">{{ trace.traceId }}<p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">依据：{{ trace.evidenceIds.join('、') }}。从报告证据进入对应调用链页面。</p></li></ul>
      <h3 class="text-[0.875rem] font-semibold tracking-[-0.01em] leading-[1.4] text-foreground m-[0.85rem_0_0.35rem]">关键观测</h3>
      <ul><li v-for="(observation, i) in report.data.value.report.observations" :key="i">{{ observation.description }}<p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">引用：{{ observation.evidenceIds.join('、') }}</p></li></ul>
      <h3 class="text-[0.875rem] font-semibold tracking-[-0.01em] leading-[1.4] text-foreground m-[0.85rem_0_0.35rem]">数据缺失与不确定性</h3>
      <ul><li v-for="(item, i) in [...report.data.value.report.missingData, ...report.data.value.report.uncertainties]" :key="i">{{ item }}</li></ul>
      <RecommendationList :items="report.data.value.report.recommendations" />
    </template>
  </section>
</template>
