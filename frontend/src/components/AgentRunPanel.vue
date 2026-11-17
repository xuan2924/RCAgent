<script setup lang="ts">
import StatusBadge from './StatusBadge.vue'
import { isTaskActive } from '../api/tasks'
import { computed, nextTick, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { useQuery } from '@tanstack/vue-query'
import { ChevronDown, ChevronRight, ExternalLink, FileSearch, GitBranch } from 'lucide-vue-next'
import { agent, evidenceNavigation } from '../api/agent'
import { useRunEventSynchronization } from '../run-event-synchronization'
import Button from './ui/button/Button.vue'
import ReportKnowledgeImport from './ReportKnowledgeImport.vue'
import RecommendationList from './RecommendationList.vue'
import RecoveryPanel from './RecoveryPanel.vue'
import EvidenceChips from './EvidenceChips.vue'
import {
  panelCard, itemCard, noticeBox, emptyState, sectionHeader, sectionTitle,
  subTitle, bodyText, helpText, codeBlock, detailsBox, summaryTrigger,
  inlineLink, traceLinkChip,
} from './ui/recipes'

const props = defineProps<{
  taskId: string
  status: string
  taskStart?: string
  taskEnd?: string
}>()

const selectedRun = ref('')
const activeEvidenceId = ref('')
const active = computed(() => isTaskActive(props.status))
const auditExpanded = ref(isTaskActive(props.status))

const { events, state, reconnect } = useRunEventSynchronization(() => props.taskId, () => props.status)

const children = useQuery({
  queryKey: ['child-executions', () => props.taskId],
  queryFn: () => agent.children(props.taskId),
  refetchInterval: () => (isTaskActive(props.status) ? 3000 : false),
})

const report = useQuery({
  queryKey: ['report', () => props.taskId],
  queryFn: () => agent.report(props.taskId),
  refetchInterval: () => (isTaskActive(props.status) ? 3000 : false),
})

const evidence = useQuery({
  queryKey: ['run-evidence', () => props.taskId, selectedRun],
  queryFn: () => agent.evidence(props.taskId, selectedRun.value),
  enabled: () => !!selectedRun.value,
})

watch(() => props.taskId, () => {
  selectedRun.value = ''
  activeEvidenceId.value = ''
})

watch(() => props.status, next => {
  if (!isTaskActive(next)) {
    void report.refetch()
    void children.refetch()
  }
})

const evidenceSourceMap = computed(() => {
  const map: Record<string, string> = {}
  for (const item of evidence.data.value ?? []) {
    map[item.id] = item.source
  }
  return map
})

function scrollToEvidence(id: string) {
  void nextTick(() => {
    const el = document.getElementById(`evidence-${id}`)
    el?.scrollIntoView?.({ behavior: 'smooth', block: 'center' })
  })
}

watch([() => evidence.data.value, activeEvidenceId], ([items, targetId]) => {
  if (!targetId || !items?.some(item => item.id === targetId)) return
  scrollToEvidence(targetId)
})

function openRunEvidence(runId: string) {
  if (!runId) return
  auditExpanded.value = true
  selectedRun.value = runId
}

function jumpToEvidence(evidenceId: string, runId?: string | null) {
  const targetRun = runId || report.data.value?.runId || selectedRun.value
  if (!targetRun) return
  auditExpanded.value = true
  selectedRun.value = targetRun
  activeEvidenceId.value = evidenceId
  if (evidence.data.value?.some(item => item.id === evidenceId)) {
    scrollToEvidence(evidenceId)
  }
}

function traceLocation(traceId: string) {
  const query: Record<string, string> = { traceId }
  if (props.taskStart) query.start = props.taskStart
  if (props.taskEnd) query.end = props.taskEnd
  return { path: '/traces', query }
}

function navFor(content: string) {
  return evidenceNavigation(content)
}

const navLabels: Record<string, string> = {
  '/traces': '调用链',
  '/logs': '日志',
  '/metrics': '指标',
  '/evidence': '证据关联',
}

function navTargetLabel(path: string) {
  return navLabels[path] ?? '观测信号'
}

const childStates = {
  RUNNING: '分析中',
  COMPLETED: '子分析完成，非最终报告',
  FAILED: '分析失败',
  INTERRUPTED: '父运行中断或权限失效',
}

const streamLabels = {
  connecting: '正在连接事件流',
  connected: '事件流已连接',
  reconnecting: '连接中断，正在重连；任务状态以服务器为准',
  failed: '事件连接失败；请检查登录状态后重试',
  closed: '事件流未连接；以下为持久化记录',
}
</script>
<template>
  <div class="col-span-12 flex flex-col gap-4 min-w-0">
    <!-- 诊断报告：任务结束后置顶主视区，运行中位于下方 -->
    <section
      :class="[panelCard, active ? 'order-2' : 'order-1']"
      aria-label="诊断报告"
    >
      <div :class="sectionHeader">
        <h2 :class="sectionTitle">诊断报告</h2>
        <StatusBadge
          v-if="report.data.value?.report"
          :tone="report.data.value.report.verdict === 'CANDIDATES' ? 'info' : 'warning'"
          :dot="false"
        >
          {{ report.data.value.report.verdict === 'CANDIDATES' ? '候选原因' : '证据不足，无法确定' }}
        </StatusBadge>
      </div>
      <p :class="helpText">任务成功完成后发布。引用仅说明依据，不能单独证明因果。</p>
      <p :class="bodyText" v-if="report.isPending.value" role="status">正在读取报告…</p>
      <p v-else-if="report.error.value" :class="noticeBox({ tone: 'danger' })" role="alert">
        {{ report.error.value.message }}
        <Button variant="outline" @click="report.refetch()">重试</Button>
      </p>
      <p v-else-if="!report.data.value?.report" :class="noticeBox({ tone: 'evidence' })">
        尚无已发布报告；任务未完成、取消或失败均不代表服务健康。
      </p>
      <template v-else>
        <p :class="[bodyText, 'text-[0.9375rem] font-medium text-foreground']">{{ report.data.value.report.summary }}</p>
        <div class="flex flex-wrap items-center gap-2 my-2">
          <Button v-if="report.data.value.runId" variant="outline" @click="openRunEvidence(report.data.value.runId)">查看报告引用的证据</Button>
        </div>
        <ReportKnowledgeImport v-if="report.data.value.runId" :key="report.data.value.runId" :task-id="taskId" :run-id="report.data.value.runId" />

        <h3 :class="subTitle">受影响服务</h3>
        <p :class="bodyText">{{ report.data.value.report.affectedServices.join('、') || '暂无观测支持的服务' }}</p>

        <h3 :class="subTitle">候选原因</h3>
        <p v-if="!report.data.value.report.causes.length" :class="helpText">暂无候选原因。</p>
        <ul v-else class="list-none p-0 m-0 flex flex-col gap-2">
          <li v-for="(cause, i) in report.data.value.report.causes" :key="i" :class="itemCard()">
            <p :class="bodyText">{{ cause.description }}</p>
            <EvidenceChips
              :evidence-ids="cause.evidenceIds"
              :run-id="report.data.value.runId"
              :sources="evidenceSourceMap"
              label="依据："
              @select="jumpToEvidence"
            />
          </li>
        </ul>

        <h3 :class="subTitle">疑似故障源</h3>
        <p v-if="!report.data.value.report.suspectedSources?.length" :class="helpText">暂无明确疑似故障源。</p>
        <ul v-else class="list-none p-0 m-0 flex flex-col gap-2">
          <li v-for="(source, i) in report.data.value.report.suspectedSources" :key="i" :class="itemCard()">
            <p :class="bodyText" class="font-medium">{{ source.service }}</p>
            <EvidenceChips
              :evidence-ids="source.evidenceIds"
              :run-id="report.data.value.runId"
              :sources="evidenceSourceMap"
              label="依据："
              @select="jumpToEvidence"
            />
          </li>
        </ul>

        <h3 :class="subTitle">关联调用链</h3>
        <p v-if="!report.data.value.report.relatedTraces?.length" :class="helpText">暂无关联调用链。</p>
        <ul v-else class="list-none p-0 m-0 flex flex-col gap-2">
          <li v-for="(trace, i) in report.data.value.report.relatedTraces" :key="i" :class="itemCard()">
            <div class="flex items-center justify-between gap-2 flex-wrap">
              <RouterLink
                :to="traceLocation(trace.traceId)"
                :class="traceLinkChip"
                :aria-label="`查看调用链 ${trace.traceId} 瀑布图`"
              >
                <GitBranch :size="13" aria-hidden="true" />
                <span>{{ trace.traceId }}</span>
                <ExternalLink :size="12" aria-hidden="true" />
              </RouterLink>
              <span class="text-[0.75rem] text-secondary">点击跳转调用链瀑布图</span>
            </div>
            <EvidenceChips
              :evidence-ids="trace.evidenceIds"
              :run-id="report.data.value.runId"
              :sources="evidenceSourceMap"
              label="依据："
              @select="jumpToEvidence"
            />
          </li>
        </ul>

        <h3 :class="subTitle">关键观测</h3>
        <p v-if="!report.data.value.report.observations.length" :class="helpText">暂无关键观测。</p>
        <ul v-else class="list-none p-0 m-0 flex flex-col gap-2">
          <li v-for="(observation, i) in report.data.value.report.observations" :key="i" :class="itemCard()">
            <p :class="bodyText">{{ observation.description }}</p>
            <EvidenceChips
              :evidence-ids="observation.evidenceIds"
              :run-id="report.data.value.runId"
              :sources="evidenceSourceMap"
              label="引用："
              @select="jumpToEvidence"
            />
          </li>
        </ul>

        <h3 :class="subTitle">数据缺失与不确定性</h3>
        <ul v-if="report.data.value.report.missingData.length || report.data.value.report.uncertainties.length">
          <li v-for="(item, i) in [...report.data.value.report.missingData, ...report.data.value.report.uncertainties]" :key="i">{{ item }}</li>
        </ul>
        <p v-else :class="helpText">无额外说明。</p>

        <RecommendationList :items="report.data.value.report.recommendations" />
      </template>
    </section>

    <!-- 运行过程审计区：运行中置顶且默认展开，终态默认折叠（可一键展开或点击证据芯片自动展开） -->
    <div :class="[active ? 'order-1' : 'order-2', 'flex flex-col gap-4 min-w-0']">
      <div v-if="!active" :class="panelCard" class="py-3">
        <div class="flex items-center justify-between gap-3 flex-wrap">
          <div>
            <h2 :class="sectionTitle" class="mb-0.5">运行过程审计与原始证据</h2>
            <p :class="helpText" class="mb-0">
              运行事件 {{ events.data.value?.length ?? 0 }} 条 · 子角色 {{ children.data.value?.length ?? 0 }} 个 · 含安全检查点与原始证据明细
            </p>
          </div>
          <Button
            variant="outline"
            :aria-expanded="auditExpanded"
            @click="auditExpanded = !auditExpanded"
          >
            <component :is="auditExpanded ? ChevronDown : ChevronRight" :size="15" aria-hidden="true" />
            {{ auditExpanded ? '收起运行审计' : '展开运行事件与子角色详情' }}
          </Button>
        </div>
      </div>

      <div v-show="active || auditExpanded" class="flex flex-col gap-4 min-w-0">
        <RecoveryPanel :task-id="taskId" :status="status" @evidence="openRunEvidence($event)" />

        <section :class="panelCard" aria-label="诊断运行记录">
          <div :class="sectionHeader">
            <h2 :class="sectionTitle">执行记录与证据</h2>
            <StatusBadge tone="default" :dot="false">{{ streamLabels[state] }}</StatusBadge>
          </div>
          <Button v-if="state === 'failed'" variant="outline" @click="reconnect()">重新连接事件流</Button>
          <p :class="helpText">仅展示工具与证据摘要，不展示模型内部思考。点击运行记录可查看该次运行的证据。</p>
          <p :class="bodyText" v-if="events.isPending.value" role="status">正在读取运行记录…</p>
          <p v-else-if="events.error.value" :class="noticeBox({ tone: 'danger' })" role="alert">
            {{ events.error.value.message }}
            <Button variant="outline" @click="events.refetch()">重试</Button>
          </p>
          <div v-else-if="!events.data.value?.length" :class="emptyState">
            <FileSearch aria-hidden="true" />
            <p :class="bodyText">暂无运行记录。任务开始后将在此显示查询与证据。</p>
          </div>
          <ol v-else class="list-none p-0 m-0 flex flex-col gap-2">
            <li v-for="event in events.data.value" :key="event.id" :class="itemCard()">
              <div :class="sectionHeader">
                <time>{{ event.createdAt }}</time>
                <StatusBadge tone="default" :dot="false">{{ event.type }}</StatusBadge>
              </div>
              <p :class="bodyText">{{ event.summary }}</p>
              <Button variant="outline" @click="openRunEvidence(event.runId)">查看此运行证据</Button>
            </li>
          </ol>

          <template v-if="selectedRun">
            <h3 :class="subTitle">运行 {{ selectedRun }}</h3>
            <p :class="bodyText" v-if="evidence.isPending.value" role="status">正在读取证据…</p>
            <p v-else-if="evidence.error.value" :class="noticeBox({ tone: 'danger' })" role="alert">
              {{ evidence.error.value.message }}
              <Button variant="outline" @click="evidence.refetch()">重试</Button>
            </p>
            <p v-else-if="!evidence.data.value?.length" :class="noticeBox({ tone: 'evidence' })">此运行尚无已保存证据。</p>
            <details
              v-for="item in evidence.data.value"
              :id="`evidence-${item.id}`"
              :key="item.id"
              :open="activeEvidenceId === item.id || undefined"
              :class="[itemCard({ highlight: activeEvidenceId === item.id }), detailsBox]"
            >
              <summary :class="summaryTrigger">{{ item.source }} · {{ item.id }} · {{ item.hasObservations ? '有观测，覆盖未知' : '未获得观测' }}</summary>
              <RouterLink
                v-if="navFor(item.content)"
                :class="inlineLink"
                class="mt-2"
                :to="navFor(item.content)!"
              >
                <ExternalLink :size="14" aria-hidden="true" />
                <span>查看关联信号与图表（{{ navTargetLabel(navFor(item.content)!.path) }}）</span>
              </RouterLink>
              <pre :class="codeBlock">{{ item.content }}</pre>
            </details>
          </template>
        </section>

        <section :class="panelCard" aria-label="子角色分析">
          <h2 :class="sectionTitle">子角色分析</h2>
          <p :class="helpText">独立上下文、共享本运行证据。子角色结论由主 Agent 汇总；角色完成或失败均不是服务健康结论。</p>
          <p :class="bodyText" v-if="children.isPending.value" role="status">正在读取子角色记录…</p>
          <p v-else-if="children.error.value" :class="noticeBox({ tone: 'danger' })" role="alert">
            {{ children.error.value.message }}
            <Button variant="outline" @click="children.refetch()">重试</Button>
          </p>
          <div v-else-if="!children.data.value?.length" :class="emptyState">
            <FileSearch aria-hidden="true" />
            <p :class="bodyText">暂无委派记录；主 Agent 可自主选择直接查询。</p>
          </div>
          <details v-for="child in children.data.value ?? []" :key="child.id" :class="[itemCard(), detailsBox]">
            <summary :class="summaryTrigger">{{ child.role }} · {{ childStates[child.status] }}</summary>
            <p :class="bodyText" class="mt-2">{{ child.goal }}</p>
            <p :class="helpText">子执行 {{ child.id }} · 父运行 {{ child.runId }}</p>
            <time>{{ child.createdAt }}</time>
            <p :class="helpText">结束时间：{{ child.completedAt ?? '暂无' }}</p>
            <p v-if="child.failure" :class="noticeBox({ tone: 'danger' })">失败类型：{{ child.failure }}</p>
            <Button variant="outline" @click="openRunEvidence(child.runId)">查看共享证据</Button>
            <template v-if="child.report">
              <h3 :class="subTitle">子分析结果（非最终报告）</h3>
              <p :class="bodyText">{{ child.report.summary }}</p>
              <ul class="list-none p-0 m-0 flex flex-col gap-1.5">
                <li v-for="(cause, i) in child.report.causes" :key="i">
                  <p :class="bodyText">{{ cause.description }}</p>
                  <EvidenceChips
                    :evidence-ids="cause.evidenceIds"
                    :run-id="child.runId"
                    :sources="evidenceSourceMap"
                    label="依据："
                    @select="jumpToEvidence"
                  />
                </li>
              </ul>
              <ul class="list-none p-0 m-0 flex flex-col gap-1.5 mt-1.5">
                <li v-for="(observation, i) in child.report.observations" :key="i">
                  <p :class="bodyText">{{ observation.description }}</p>
                  <EvidenceChips
                    :evidence-ids="observation.evidenceIds"
                    :run-id="child.runId"
                    :sources="evidenceSourceMap"
                    label="依据："
                    @select="jumpToEvidence"
                  />
                </li>
              </ul>
              <h3 :class="subTitle">数据缺失与不确定性</h3>
              <ul><li v-for="(item, i) in [...child.report.missingData, ...child.report.uncertainties]" :key="i">{{ item }}</li></ul>
              <RecommendationList :items="child.report.recommendations" />
            </template>
          </details>
        </section>
      </div>
    </div>
  </div>
</template>
