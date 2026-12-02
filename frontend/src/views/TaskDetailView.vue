<script setup lang="ts">
import { canCancelTask, canDecideTaskApproval, isTaskActive, statusLabel, tasks } from '../api/tasks'
import { approvals } from '../api/approvals'
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { useQuery, useMutation, useQueryClient } from '@tanstack/vue-query'
import { ArrowLeft } from 'lucide-vue-next'
import Button from '../components/ui/button/Button.vue'
import PendingButton from '../components/PendingButton.vue'
import DataReadinessPanel from '../components/DataReadinessPanel.vue'
import AgentRunPanel from '../components/AgentRunPanel.vue'
import ApprovalPanel from '../components/ApprovalPanel.vue'
import RemediationPanel from '../components/RemediationPanel.vue'
import AttachmentPanel from '../components/AttachmentPanel.vue'
import StatusBadge from '../components/StatusBadge.vue'
import { describeTaskFailure } from '../utils/error-catalog'
import { noticeBox } from '../components/ui/recipes'
import { formatCompactWindow, shortId } from '../utils/format'
import { streamConnected } from '../run-event-synchronization'

type CockpitTab = 'timeline' | 'report' | 'subagents' | 'approvals' | 'attachments' | 'readiness' | 'remediation'

const route = useRoute()
const id = computed(() => String(route.params.id))
const client = useQueryClient()
const activeTab = ref<CockpitTab>('timeline')
const runCounts = ref({ steps: 0, children: 0, hasReport: false })

// Options are a computed so a stream state change re-applies them; a flag read inside the refetchInterval callback is never tracked.
const query = useQuery(computed(() => {
  const connected = streamConnected(id.value)
  return {
    queryKey: ['task', id.value],
    queryFn: () => tasks.get(id.value),
    refetchInterval: (q: { state: { data?: { status?: string } } }) => {
      const status = q.state.data?.status ?? ''
      return status && isTaskActive(status) && !connected ? 3000 : false
    },
  }
}))

const taskStatus = computed(() => query.data.value?.status ?? '')

const approvalsQuery = useQuery(computed(() => ({
  queryKey: ['approvals', id.value],
  queryFn: () => approvals.list(id.value),
  enabled: !!query.data.value,
  refetchInterval: canDecideTaskApproval(taskStatus.value) && !streamConnected(id.value) ? 2000 : false,
})))

const pendingApprovalCount = computed(() =>
  approvalsQuery.data.value?.filter(item => item.state === 'PENDING').length ?? 0,
)

const hasPendingApproval = computed(() =>
  taskStatus.value === 'WAITING_APPROVAL' || pendingApprovalCount.value > 0,
)

const failureGuide = computed(() =>
  describeTaskFailure(taskStatus.value, query.data.value?.failure),
)

const cancel = useMutation({
  mutationFn: () => tasks.cancel(id.value),
  onSuccess: async () => {
    await client.invalidateQueries({ queryKey: ['task', id.value] })
    await client.invalidateQueries({ queryKey: ['tasks'] })
  },
})

const runSubTab = computed<'timeline' | 'report' | 'subagents'>({
  get: () => (activeTab.value === 'report' || activeTab.value === 'subagents' ? activeTab.value : 'timeline'),
  set: val => { activeTab.value = val },
})
</script>
<template>
  <div class="flex-1 flex flex-col min-h-0 lg:h-full lg:overflow-hidden">
    <!-- 48px Sticky Cockpit Header -->
    <header class="sticky top-0 z-30 min-h-12 px-4 py-1.5 bg-surface/95 backdrop-blur-md border-b border-border flex items-center justify-between gap-3 flex-wrap shrink-0">
      <div class="flex items-center gap-2.5 min-w-0 flex-wrap">
        <RouterLink
          to="/tasks"
          class="inline-flex items-center gap-1 text-xs font-medium text-secondary hover:text-foreground no-underline px-2 py-1 rounded hover:bg-muted-surface transition-colors"
        >
          <ArrowLeft :size="14" aria-hidden="true" />
          <span>诊断工作台</span>
        </RouterLink>
        <div class="h-4 w-px bg-border" aria-hidden="true" />
        <template v-if="query.data.value">
          <h1 class="m-0 text-sm font-semibold tracking-tight text-foreground truncate">{{ query.data.value.service }}</h1>
          <code class="font-mono text-xs text-tertiary bg-muted-surface px-1.5 py-0.5 rounded border border-border-subtle" :title="query.data.value.id">
            #{{ shortId(query.data.value.id) }}
          </code>
          <StatusBadge :status="query.data.value.status" :label="statusLabel(query.data.value.status)" />
          <span
            class="hidden md:inline-block text-xs text-tertiary font-mono tabular-nums"
            :title="`UTC 窗口: ${query.data.value.start} → ${query.data.value.end}`"
          >
            {{ formatCompactWindow(query.data.value.start, query.data.value.end) }} · {{ query.data.value.createdBy }}
          </span>
        </template>
        <h1 v-else class="m-0 text-sm font-semibold text-foreground">诊断详情</h1>
      </div>

      <div v-if="query.data.value" class="flex items-center gap-2 shrink-0">
        <PendingButton
          v-if="canCancelTask(query.data.value.status)"
          :pending="cancel.isPending.value"
          reason="正在确认取消结果，请等待"
          @click="cancel.mutate()"
        >
          取消任务
        </PendingButton>
      </div>
    </header>

    <p class="p-4 text-xs text-secondary" v-if="query.isPending.value" role="status">正在读取任务…</p>
    <div v-else-if="query.error.value" class="p-4">
      <div role="alert" :class="noticeBox({ tone: 'danger' })">
        <span>{{ query.error.value.message }}</span>
        <Button variant="outline" @click="query.refetch()">重试</Button>
      </div>
    </div>

    <template v-else-if="query.data.value">
      <!-- Symptom Strip -->
      <div class="px-4 py-2 bg-muted/60 border-b border-border text-xs text-secondary flex items-center justify-between gap-2 flex-wrap shrink-0">
        <span class="truncate" :title="query.data.value.symptom">
          <strong class="font-medium text-foreground">现象：</strong>{{ query.data.value.symptom }}
        </span>
        <span v-if="query.data.value.status === 'QUEUED'" class="text-info font-medium">任务排队等待执行</span>
      </div>

      <p v-if="cancel.error.value" role="alert" :class="noticeBox({ tone: 'danger' })" class="mx-4 mt-3">{{ cancel.error.value.message }}</p>

      <div v-if="hasPendingApproval" class="px-4 pt-3 space-y-2 shrink-0" role="status">
        <p :class="noticeBox({ tone: 'warning' })" class="m-0">
          当前有待人工审批的操作，请核对下方工具参数、指纹与剩余有效期后尽快决策。
        </p>
        <ApprovalPanel
          :key="`approval-top-${query.data.value.id}`"
          :task-id="query.data.value.id"
          :status="query.data.value.status"
        />
      </div>

      <!-- Secondary Cockpit Tab Bar -->
      <div class="h-10 px-4 bg-surface border-b border-border flex items-center justify-between gap-4 overflow-x-auto shrink-0">
        <nav class="flex items-center gap-5 h-full shrink-0" aria-label="驾驶舱视图">
          <button
            type="button"
            class="h-full flex items-center gap-1.5 text-xs font-medium border-0 border-b-2 bg-transparent cursor-pointer whitespace-nowrap transition-colors"
            :class="activeTab === 'timeline' ? 'border-primary text-primary' : 'border-transparent text-secondary hover:text-foreground'"
            @click="activeTab = 'timeline'"
          >
            <span>调查时间轴</span>
            <span class="px-1.5 rounded text-[11px] font-mono bg-muted-surface text-secondary">{{ runCounts.steps }}</span>
          </button>
          <button
            type="button"
            class="h-full flex items-center gap-1.5 text-xs font-medium border-0 border-b-2 bg-transparent cursor-pointer whitespace-nowrap transition-colors"
            :class="activeTab === 'report' ? 'border-primary text-primary' : 'border-transparent text-secondary hover:text-foreground'"
            @click="activeTab = 'report'"
          >
            <span>诊断报告</span>
            <span
              class="px-1.5 rounded text-[11px] font-mono"
              :class="runCounts.hasReport ? 'bg-success-subtle text-success' : 'bg-muted-surface text-secondary'"
            >
              {{ runCounts.hasReport ? '已发布' : '待生成' }}
            </span>
          </button>
          <button
            type="button"
            class="h-full flex items-center gap-1.5 text-xs font-medium border-0 border-b-2 bg-transparent cursor-pointer whitespace-nowrap transition-colors"
            :class="activeTab === 'subagents' ? 'border-primary text-primary' : 'border-transparent text-secondary hover:text-foreground'"
            @click="activeTab = 'subagents'"
          >
            <span>子智能体</span>
            <span class="px-1.5 rounded text-[11px] font-mono bg-muted-surface text-secondary">{{ runCounts.children }}</span>
          </button>
          <button
            v-if="!hasPendingApproval"
            type="button"
            class="h-full flex items-center gap-1.5 text-xs font-medium border-0 border-b-2 bg-transparent cursor-pointer whitespace-nowrap transition-colors"
            :class="activeTab === 'approvals' ? 'border-primary text-primary' : 'border-transparent text-secondary hover:text-foreground'"
            @click="activeTab = 'approvals'"
          >
            <span>审批</span>
            <span class="px-1.5 rounded text-[11px] font-mono bg-muted-surface text-secondary">{{ approvalsQuery.data.value?.length ?? 0 }}</span>
          </button>
          <button
            type="button"
            class="h-full flex items-center gap-1.5 text-xs font-medium border-0 border-b-2 bg-transparent cursor-pointer whitespace-nowrap transition-colors"
            :class="activeTab === 'attachments' ? 'border-primary text-primary' : 'border-transparent text-secondary hover:text-foreground'"
            @click="activeTab = 'attachments'"
          >
            <span>附件</span>
          </button>
          <button
            type="button"
            class="h-full flex items-center gap-1.5 text-xs font-medium border-0 border-b-2 bg-transparent cursor-pointer whitespace-nowrap transition-colors"
            :class="activeTab === 'readiness' ? 'border-primary text-primary' : 'border-transparent text-secondary hover:text-foreground'"
            @click="activeTab = 'readiness'"
          >
            <span>观测预检</span>
          </button>
          <button
            v-if="query.data.value.status === 'COMPLETED'"
            type="button"
            class="h-full flex items-center gap-1.5 text-xs font-medium border-0 border-b-2 bg-transparent cursor-pointer whitespace-nowrap transition-colors"
            :class="activeTab === 'remediation' ? 'border-primary text-primary' : 'border-transparent text-secondary hover:text-foreground'"
            @click="activeTab = 'remediation'"
          >
            <span>模拟恢复</span>
          </button>
        </nav>
      </div>

      <!-- Tab Content Area -->
      <div class="flex-1 flex flex-col min-h-0">
        <AgentRunPanel
          v-show="activeTab === 'timeline' || activeTab === 'report' || activeTab === 'subagents'"
          :key="query.data.value.id"
          v-model:active-tab="runSubTab"
          hide-tabs
          :task-id="query.data.value.id"
          :status="query.data.value.status"
          :task-start="query.data.value.start"
          :task-end="query.data.value.end"
          :failure-title="failureGuide?.title ?? null"
          :failure-detail="failureGuide?.code ?? null"
          :failure-hint="failureGuide?.hint ?? null"
          @counts="runCounts = $event"
          @open-readiness="activeTab = 'readiness'"
        />

        <div v-if="!hasPendingApproval" v-show="activeTab === 'approvals'" class="flex-1 overflow-y-auto p-4 lg:p-5">
          <div class="max-w-5xl mx-auto">
            <ApprovalPanel
              :key="`approval-${query.data.value.id}`"
              :task-id="query.data.value.id"
              :status="query.data.value.status"
            />
          </div>
        </div>

        <div v-show="activeTab === 'attachments'" class="flex-1 overflow-y-auto p-4 lg:p-5">
          <div class="max-w-5xl mx-auto">
            <AttachmentPanel
              :key="`attachments-${query.data.value.id}`"
              :task-id="query.data.value.id"
            />
          </div>
        </div>

        <div v-show="activeTab === 'readiness'" class="flex-1 overflow-y-auto p-4 lg:p-5">
          <div class="max-w-5xl mx-auto">
            <DataReadinessPanel
              v-if="!query.isPending.value"
              :key="`readiness-${query.data.value.id}`"
              :task-id="query.data.value.id"
            />
          </div>
        </div>

        <div v-if="query.data.value.status === 'COMPLETED'" v-show="activeTab === 'remediation'" class="flex-1 overflow-y-auto p-4 lg:p-5">
          <div class="max-w-5xl mx-auto">
            <RemediationPanel
              :key="`remediation-${query.data.value.id}`"
              :task-id="query.data.value.id"
            />
          </div>
        </div>
      </div>
    </template>
  </div>
</template>
