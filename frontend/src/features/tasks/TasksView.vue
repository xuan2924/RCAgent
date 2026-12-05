<script setup lang="ts">
import { computed, inject, ref, watch } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { routeLocationKey, useRouter } from 'vue-router'
import { DialogRoot, DialogOverlay, DialogContent, DialogTitle, DialogDescription, DialogClose } from 'reka-ui'
import { ClipboardList, Plus, RefreshCw, X } from 'lucide-vue-next'
import { tasks, statusLabel } from './api'
import { errorText } from '../../shared/api/client'
import TaskForm from './TaskForm.vue'
import Button from '../../shared/ui/button/Button.vue'
import StatusBadge from '../../shared/ui/StatusBadge.vue'
import ServiceDiscoveryBar from '../../shared/observability/ServiceDiscoveryBar.vue'
import ObservabilityToolbar from '../../shared/observability/ObservabilityToolbar.vue'
import { queryText, useObservationQuery } from '../../shared/observability/observation-navigation'
import { useServiceDiscovery } from '../../shared/observability/use-discovery'
import { formatCompactDateTime, formatCompactWindow, shortId } from '../../shared/utils/format'
import { noticeBox, emptyState } from '../../shared/ui/recipes'

const router = useRouter(), route = inject(routeLocationKey, null), before = ref<string>()
const modalOpen = ref(false)
const draftService = ref(''), draftSymptom = ref(''), draftStart = ref(''), draftEnd = ref('')
const serviceDiscovery = useServiceDiscovery()

const PAGE_SIZE = 20
const query = useQuery({
  queryKey: ['tasks', before],
  queryFn: ({ signal }) => tasks.list(before.value, PAGE_SIZE + 1, signal),
  refetchInterval: 5000,
})
const visibleTasks = computed(() => (query.data.value ?? []).slice(0, PAGE_SIZE))
const hasMore = computed(() => (query.data.value?.length ?? 0) > PAGE_SIZE)

function openModal(service = '', symptom = '', start = '', end = '') {
  draftService.value = service
  draftSymptom.value = symptom
  draftStart.value = start
  draftEnd.value = end
  modalOpen.value = true
}

watch(
  useObservationQuery(),
  q => {
    if (queryText(q.create) === '1') {
      openModal(queryText(q.service), queryText(q.symptom), queryText(q.start), queryText(q.end))
    }
  },
  { immediate: true },
)

watch(modalOpen, open => {
  if (!open && route?.query.create === '1') {
    void router.replace({ path: '/tasks', query: {} })
  }
})

function onCreated(id: string) {
  modalOpen.value = false
  void router.push(`/tasks/${id}`)
}
</script>
<template>
  <div class="flex-1 flex flex-col min-h-0">
    <ObservabilityToolbar title="诊断任务">
      <span v-if="visibleTasks.length" class="text-xs font-mono text-tertiary">
        {{ visibleTasks.length }} 条
      </span>
      <div class="flex items-center gap-2 ml-auto">
        <Button variant="outline" type="button" @click="query.refetch()">
          <RefreshCw :size="13" aria-hidden="true" />刷新
        </Button>
        <Button type="button" @click="openModal()">
          <Plus :size="14" aria-hidden="true" />发起诊断
        </Button>
      </div>

      <template #subbar>
        <ServiceDiscoveryBar
          class="w-full"
          :services="serviceDiscovery.services.value"
          :loading="serviceDiscovery.isFetching.value"
          :error="serviceDiscovery.error.value"
          :truncated="serviceDiscovery.truncated.value"
          :window-valid="serviceDiscovery.window.value !== null"
          :using-default-window="serviceDiscovery.usingDefaultWindow.value"
          label="快捷发起诊断："
          empty-text="最近 1 小时暂无已入库服务"
          @select="openModal($event, '', serviceDiscovery.window.value?.start ?? '', serviceDiscovery.window.value?.end ?? '')"
          @refresh="serviceDiscovery.refresh()"
        />
      </template>
    </ObservabilityToolbar>

    <DialogRoot v-model:open="modalOpen">
      <DialogOverlay class="fixed inset-0 z-40 bg-foreground/25 backdrop-blur-[1px]" />
      <DialogContent class="fixed top-1/2 left-1/2 -translate-x-1/2 -translate-y-1/2 z-50 w-[min(560px,94vw)] max-h-[90vh] bg-surface border border-border rounded-lg shadow-modal p-5 overflow-y-auto flex flex-col gap-3">
        <div class="flex items-center justify-between gap-3 pb-2 border-b border-border-subtle">
          <DialogTitle as="h3" class="m-0 text-sm font-semibold text-foreground">新建诊断任务</DialogTitle>
          <DialogClose as-child>
            <Button variant="outline" type="button" aria-label="关闭弹窗" class="h-7 px-2">
              <X :size="14" aria-hidden="true" />关闭
            </Button>
          </DialogClose>
        </div>
        <DialogDescription class="sr-only">填写目标服务、故障现象与观测时间范围以发起诊断任务。</DialogDescription>
        <TaskForm :initial-service="draftService" :initial-symptom="draftSymptom" :initial-start="draftStart" :initial-end="draftEnd" @created="onCreated" />
      </DialogContent>
    </DialogRoot>

    <section class="flex-1 bg-surface">
      <p class="p-4 text-xs text-secondary" v-if="query.isPending.value" role="status">正在读取任务…</p>
      <div v-else-if="errorText(query.error.value)" class="p-4">
        <p :class="noticeBox({ tone: 'danger' })" role="alert">{{ errorText(query.error.value) }}</p>
      </div>
      <div v-else-if="!visibleTasks.length" class="p-6">
        <div :class="emptyState">
          <ClipboardList :size="24" aria-hidden="true" />
          <p class="m-0 text-xs">{{ before ? '该页暂无更早诊断任务' : '暂无诊断任务' }}</p>
          <Button v-if="before" variant="outline" type="button" @click="before = undefined">
            返回最新
          </Button>
          <Button v-else variant="outline" type="button" @click="openModal()">
            <Plus :size="13" aria-hidden="true" />发起诊断
          </Button>
        </div>
      </div>
      <template v-else>
        <ul class="list-none p-0 m-0 divide-y divide-border-subtle border-b border-border">
          <li v-for="task in visibleTasks" :key="task.id" class="transition-colors hover:bg-muted/70">
            <RouterLink :to="`/tasks/${task.id}`" class="block px-4 py-3 text-inherit no-underline focus-visible:outline-none focus-visible:bg-selected/40">
              <div class="flex items-center justify-between gap-3 flex-wrap mb-1">
                <div class="flex items-center gap-2 min-w-0">
                  <strong class="text-xs font-semibold text-foreground">{{ task.service }}</strong>
                  <code class="font-mono text-[11px] bg-muted-surface text-secondary px-1.5 py-0.5 rounded border border-border-subtle" :title="task.id">
                    #{{ shortId(task.id) }}
                  </code>
                </div>
                <StatusBadge :status="task.status" :label="statusLabel(task.status)" />
              </div>
              <p class="m-0 text-xs text-secondary line-clamp-2 leading-relaxed">{{ task.symptom }}</p>
              <div class="flex items-center justify-between flex-wrap gap-2 mt-1.5 text-[11px] font-mono text-tertiary tabular-nums">
                <span :title="`UTC: ${task.start} → ${task.end}`">窗口 {{ formatCompactWindow(task.start, task.end) }}</span>
                <span :title="task.createdAt">{{ formatCompactDateTime(task.createdAt) }} · {{ task.createdBy }}</span>
              </div>
            </RouterLink>
          </li>
        </ul>

        <div v-if="before || hasMore" class="px-4 py-2.5 bg-muted/40 flex items-center gap-2">
          <Button v-if="before" variant="outline" class="h-7 text-xs" @click="before = undefined">返回最新</Button>
          <Button v-if="hasMore" variant="outline" class="h-7 text-xs" @click="before = visibleTasks.at(-1)?.id">更早任务</Button>
        </div>
      </template>
    </section>
  </div>
</template>
