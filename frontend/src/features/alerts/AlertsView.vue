<script setup lang="ts">
import dayjs from 'dayjs'
import { isTaskActive, statusLabel } from '../tasks/api'
import { errorText } from '../../shared/api/client'
import DataTable from '../../shared/ui/DataTable.vue'
import { computed, inject, ref } from 'vue'
import { RouterLink, routerKey } from 'vue-router'
import { useQuery } from '@tanstack/vue-query'
import { Bell, RefreshCw, Plus } from 'lucide-vue-next'
import { alerts, alertStatusLabel, type AlertSearch, type AlertStatus, type AlertSummary } from './api'
import Button from '../../shared/ui/button/Button.vue'
import PendingButton from '../../shared/ui/PendingButton.vue'
import HelpTip from '../../shared/ui/HelpTip.vue'
import StatusBadge from '../../shared/ui/StatusBadge.vue'
import ServiceDiscoveryBar from '../../shared/observability/ServiceDiscoveryBar.vue'
import ObservabilityToolbar from '../../shared/observability/ObservabilityToolbar.vue'
import SlideDrawer from '../../shared/ui/SlideDrawer.vue'
import JsonTreeViewer from '../../shared/ui/JsonTreeViewer.vue'
import { useServiceDiscovery } from '../../shared/observability/use-discovery'
import { formatCompactDateTime, shortId } from '../../shared/utils/format'
import { noticeBox, emptyState, fieldInput, detailsBox, summaryTrigger, inlineLink } from '../../shared/ui/recipes'

const router = inject(routerKey, null)
const serviceDiscovery = useServiceDiscovery()
const service = ref(''), status = ref<AlertStatus | ''>(''), validation = ref('')
const submitted = ref<AlertSearch>({}), before = ref<string>(), selected = ref<string | null>(null), eventBefore = ref<string>()

const records = useQuery({
  queryKey: computed(() => ['alerts', { ...submitted.value, before: before.value }] as const),
  queryFn: ({ queryKey, signal }) => alerts.list(queryKey[1], signal),
  refetchInterval: 5000,
})
const detail = useQuery({
  queryKey: computed(() => ['alert-detail', selected.value] as const),
  queryFn: ({ queryKey, signal }) => alerts.get(queryKey[1]!, signal),
  enabled: computed(() => selected.value !== null),
  refetchInterval: 5000,
})
const history = useQuery({
  queryKey: computed(() => ['alert-events', selected.value, eventBefore.value] as const),
  queryFn: ({ queryKey, signal }) => alerts.events(queryKey[1]!, queryKey[2], signal),
  enabled: computed(() => selected.value !== null),
  refetchInterval: 5000,
})

const items = computed(() => records.data.value?.items ?? [])
const firingCount = computed(() => items.value.filter(i => i.status === 'FIRING').length)
const activeTaskCount = computed(() => {
  const ids = new Set<string>()
  for (const item of items.value) {
    if (item.taskId && item.taskStatus && isTaskActive(item.taskStatus)) {
      ids.add(item.taskId)
    }
  }
  return ids.size
})
const resolvedCount = computed(() => items.value.filter(i => i.status === 'RESOLVED').length)

function search() {
  validation.value = ''
  const name = service.value.trim()
  if (name && !/^[a-zA-Z0-9._:-]{1,128}$/.test(name)) {
    validation.value = '服务名称须为 1–128 位字母、数字或 . _ : -'
    return
  }
  const next: AlertSearch = { service: name || undefined, status: status.value || undefined }
  const same = JSON.stringify(next) === JSON.stringify(submitted.value) && before.value === undefined
  submitted.value = next; before.value = undefined; selected.value = null; eventBefore.value = undefined
  if (same) void records.refetch()
}

function quickFilterStatus(nextStatus: AlertStatus | '') {
  status.value = nextStatus
  search()
}

function quickFilterService(svc: string) {
  service.value = svc
  search()
}

function select(id: string) {
  eventBefore.value = undefined
  selected.value = id
}

function diagnosisWindow(row: AlertSummary): { start: string; end: string } {
  const start = dayjs(row.startsAt)
  const last = dayjs(row.lastReceivedAt)
  const ends = row.endsAt ? dayjs(row.endsAt) : null
  const anchorStart = start.isValid()
    ? start
    : (last.isValid() ? last.subtract(15, 'minute') : dayjs().subtract(1, 'hour'))
  const anchorEnd = [anchorStart, last.isValid() ? last : anchorStart, ends?.isValid() ? ends : anchorStart]
    .reduce((latest, candidate) => (candidate.isAfter(latest) ? candidate : latest))
  let from = anchorStart.subtract(5, 'minute')
  let to = anchorEnd.add(5, 'minute')
  if (!to.isAfter(from)) to = from.add(15, 'minute')
  if (to.diff(from) > 86400000) from = to.subtract(86400000, 'millisecond')
  return { start: from.toISOString(), end: to.toISOString() }
}

function diagnosisSymptom(row: AlertSummary): string {
  const alertTitle = row.name || '未命名告警'
  const summary = selected.value === row.id
    ? history.data.value?.items[0]?.annotations?.summary || history.data.value?.items[0]?.annotations?.description
    : undefined
  const detailText = summary ? `；摘要：${summary}` : ''
  return `告警「${alertTitle}」（来源：${row.source}，状态：${alertStatusLabel(row.status)}，发生时间：${row.startsAt}）${detailText}`
}

function launchDiagnosis(row: AlertSummary) {
  const window = diagnosisWindow(row)
  void router?.push({
    path: '/tasks',
    query: {
      create: '1',
      service: row.service ?? '',
      symptom: diagnosisSymptom(row),
      start: window.start,
      end: window.end,
    },
  })
}
</script>
<template>
  <div class="flex-1 flex flex-col min-h-0">
    <ObservabilityToolbar title="告警归档">
      <HelpTip text="通知与诊断任务各自记录状态，恢复通知不会自动关闭或覆盖已关联的诊断任务。" label="告警归档说明" />

      <!-- Segmented Stat Filter Bar -->
      <div class="inline-flex items-center bg-muted-surface border border-border rounded-md p-0.5 text-xs" role="group" aria-label="告警状态筛选">
        <button
          type="button"
          class="px-2.5 py-1 rounded border-0 bg-transparent text-secondary font-medium cursor-pointer transition-colors hover:text-foreground"
          :class="{ 'bg-surface! text-primary! font-semibold! shadow-selected-control!': !submitted.status }"
          @click="quickFilterStatus('')"
        >
          全部 <span class="font-mono ml-0.5">{{ items.length }}</span>
        </button>
        <button
          type="button"
          class="px-2.5 py-1 rounded border-0 bg-transparent text-secondary font-medium cursor-pointer transition-colors hover:text-foreground"
          :class="{ 'bg-surface! text-danger! font-semibold! shadow-selected-control!': submitted.status === 'FIRING' }"
          @click="quickFilterStatus('FIRING')"
        >
          触发中 <span class="font-mono ml-0.5">{{ firingCount }}</span>
        </button>
        <span class="px-2.5 py-1 text-info font-medium" title="当前页关联的活跃诊断任务数（按任务去重）">
          诊断中 <span class="font-mono ml-0.5">{{ activeTaskCount }}</span>
        </span>
        <button
          type="button"
          class="px-2.5 py-1 rounded border-0 bg-transparent text-secondary font-medium cursor-pointer transition-colors hover:text-foreground"
          :class="{ 'bg-surface! text-success! font-semibold! shadow-selected-control!': submitted.status === 'RESOLVED' }"
          @click="quickFilterStatus('RESOLVED')"
        >
          已恢复 <span class="font-mono ml-0.5">{{ resolvedCount }}</span>
        </button>
      </div>

      <form class="flex flex-wrap items-center gap-2 ml-auto" @submit.prevent="search">
        <input
          v-model="service"
          maxlength="128"
          placeholder="服务名筛选"
          aria-label="关联服务（可选）"
          class="w-36"
          :class="fieldInput"
        />
        <select v-model="status" aria-label="告警状态" class="w-28" :class="fieldInput">
          <option value="">全部通知</option>
          <option value="FIRING">触发通知</option>
          <option value="RESOLVED">恢复通知</option>
        </select>
        <PendingButton :pending="records.isFetching.value" reason="正在读取告警" type="submit">
          <RefreshCw :size="13" aria-hidden="true" />查询刷新
        </PendingButton>
      </form>

      <template #subbar>
        <ServiceDiscoveryBar
          class="w-full"
          :services="serviceDiscovery.services.value"
          :selected="service"
          :loading="serviceDiscovery.isFetching.value"
          :error="serviceDiscovery.error.value"
          :truncated="serviceDiscovery.truncated.value"
          :window-valid="serviceDiscovery.window.value !== null"
          :using-default-window="serviceDiscovery.usingDefaultWindow.value"
          label="快捷筛选服务："
          empty-text="最近 1 小时暂无已入库服务"
          @select="quickFilterService($event)"
          @refresh="serviceDiscovery.refresh()"
        />
        <p v-if="validation" role="alert" :class="noticeBox({ tone: 'danger' })" class="w-full m-0">{{ validation }}</p>
      </template>
    </ObservabilityToolbar>

    <section class="flex-1 bg-surface" aria-live="polite">
      <p class="p-4 text-xs text-secondary" v-if="records.isPending.value" role="status">正在读取告警…</p>
      <div v-else-if="errorText(records.error.value)" class="p-4">
        <div role="alert" :class="noticeBox({ tone: 'danger' })">
          <span>{{ errorText(records.error.value) }}</span>
          <Button variant="outline" @click="records.refetch()">重试</Button>
        </div>
      </div>
      <div v-else-if="!records.data.value?.items.length" class="p-6">
        <div :class="emptyState">
          <Bell :size="24" aria-hidden="true" />
          <p class="m-0 text-xs">暂无匹配的告警事件</p>
          <div class="flex items-center gap-2">
            <Button v-if="submitted.service || submitted.status" variant="outline" @click="service = ''; status = ''; search()">查看全部告警</Button>
            <Button variant="outline" @click="records.refetch()">刷新</Button>
          </div>
        </div>
      </div>
      <template v-else>
        <DataTable kind="alert" class="border-t-0">
          <table>
            <colgroup>
              <col />
              <col class="w-[var(--alert-status-width)]" />
              <col class="w-[var(--alert-task-width)]" />
              <col class="w-[var(--alert-time-width)]" />
              <col class="w-[var(--alert-action-width)]" />
            </colgroup>
            <thead>
              <tr>
                <th>告警 / 服务</th>
                <th>
                  <span class="inline-flex items-center gap-1">
                    通知状态
                    <HelpTip text="来自 Alertmanager 的最近通知态，已恢复表示收到 RESOLVED 通知。" />
                  </span>
                </th>
                <th>关联诊断</th>
                <th>最后接收</th>
                <th class="text-right">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr
                v-for="row in records.data.value.items"
                :key="row.id"
                :class="{ 'bg-selected/50': selected === row.id }"
              >
                <td>
                  <details :class="detailsBox">
                    <summary :class="[summaryTrigger, 'truncate font-medium text-foreground text-xs']">
                      {{ row.name || '未命名告警' }}
                    </summary>
                    <div class="mt-1 p-2 bg-muted border border-border-subtle rounded text-[11px] font-mono text-secondary space-y-0.5">
                      <div>名称：{{ row.name || '未命名告警' }}</div>
                      <div>来源：{{ row.source }} · ID：{{ row.id }}</div>
                    </div>
                  </details>
                  <div class="font-mono text-[11px] text-tertiary mt-0.5">{{ row.service || '未指定服务' }}</div>
                </td>
                <td>
                  <StatusBadge :status="row.status" :label="alertStatusLabel(row.status)" />
                </td>
                <td>
                  <template v-if="row.taskId">
                    <div class="flex items-center gap-2 flex-wrap">
                      <StatusBadge :status="row.taskStatus || 'QUEUED'" :label="row.taskStatus ? statusLabel(row.taskStatus) : '未知'" />
                      <RouterLink :to="`/tasks/${row.taskId}`" :class="inlineLink" class="text-xs">
                        查看诊断
                      </RouterLink>
                    </div>
                  </template>
                  <div v-else class="flex items-center gap-1.5 flex-wrap">
                    <span class="text-tertiary text-[11px]">未关联</span>
                    <HelpTip text="可能处于诊断冷却期、告警已恢复或不在自动建单范围" label="未关联原因" />
                    <Button variant="outline" type="button" class="h-6 px-2 text-[11px]" @click="launchDiagnosis(row)">
                      <Plus :size="11" aria-hidden="true" />发起诊断
                    </Button>
                  </div>
                </td>
                <td class="font-mono text-[11px] text-secondary" :title="row.lastReceivedAt">
                  {{ formatCompactDateTime(row.lastReceivedAt) }}
                </td>
                <td class="text-right">
                  <Button variant="outline" class="h-7 text-xs" @click="select(row.id)">查看通知</Button>
                </td>
              </tr>
            </tbody>
          </table>
        </DataTable>

        <div v-if="before || records.data.value.hasMore" class="px-4 py-2.5 border-t border-border bg-muted/40 flex items-center gap-2">
          <Button v-if="before" variant="outline" class="h-7 text-xs" @click="before = undefined">返回最新</Button>
          <Button v-if="records.data.value.hasMore" variant="outline" class="h-7 text-xs" @click="before = records.data.value.nextCursor ?? undefined">更早归档</Button>
        </div>
      </template>
    </section>

    <SlideDrawer
      :open="selected !== null"
      title="告警通知详情"
      :description="selected ? `#${shortId(selected)}` : ''"
      width-class="w-[min(520px,95vw)]"
      @update:open="!$event && (selected = null)"
    >
      <div v-if="selected" class="space-y-4">
        <p class="text-xs text-secondary" v-if="detail.isPending.value" role="status">正在读取告警身份…</p>
        <div v-else-if="errorText(detail.error.value)" :class="noticeBox({ tone: 'danger' })" role="alert">
          <span>{{ errorText(detail.error.value) }}</span>
          <Button variant="outline" @click="detail.refetch()">重试身份查询</Button>
        </div>
        <div v-else-if="detail.data.value" class="p-3 bg-muted border border-border-subtle rounded-md space-y-2 text-xs">
          <div class="flex items-center justify-between gap-2">
            <StatusBadge :status="detail.data.value.alert.status" :label="alertStatusLabel(detail.data.value.alert.status)" />
            <span class="font-mono text-[11px] text-tertiary" :title="detail.data.value.alert.startsAt">
              发生 {{ formatCompactDateTime(detail.data.value.alert.startsAt) }}
            </span>
          </div>
          <div class="font-mono text-[11px] text-secondary">
            来源：{{ detail.data.value.alert.source }} · 服务：{{ detail.data.value.alert.service || '未指定服务' }}
          </div>
          <div v-if="Object.keys(detail.data.value.labels).length" class="flex flex-wrap gap-1.5 pt-1">
            <span
              v-for="(val, key) in detail.data.value.labels"
              :key="String(key)"
              class="px-2 py-0.5 rounded bg-surface border border-border-subtle font-mono text-[11px] text-foreground"
            >
              {{ key }}={{ val }}
            </span>
          </div>
          <details :class="detailsBox" class="pt-1">
            <summary :class="summaryTrigger" class="text-[11px] text-tertiary">查看原始标签 JSON</summary>
            <div class="mt-1.5">
              <JsonTreeViewer :data="detail.data.value.labels" :default-expand-depth="2" />
            </div>
          </details>
        </div>

        <div class="space-y-2">
          <h4 class="m-0 text-xs font-semibold text-foreground">通知事件流水</h4>
          <p class="text-xs text-secondary" v-if="history.isPending.value" role="status">正在读取通知事件…</p>
          <div v-else-if="errorText(history.error.value)" :class="noticeBox({ tone: 'danger' })" role="alert">
            <span>{{ errorText(history.error.value) }}</span>
            <Button variant="outline" @click="history.refetch()">重试通知查询</Button>
          </div>
          <div v-else-if="!history.data.value?.items.length" :class="emptyState">
            <Bell :size="20" aria-hidden="true" />
            <p class="m-0 text-xs">暂无通知事件</p>
            <Button variant="outline" @click="history.refetch()">刷新通知</Button>
          </div>
          <ul v-else class="list-none p-0 m-0 flex flex-col gap-2.5">
            <li v-for="event in history.data.value.items" :key="event.id" class="p-3 bg-surface border border-border rounded-md space-y-1.5 text-xs">
              <div class="flex items-center justify-between gap-2">
                <StatusBadge :status="event.status" :label="alertStatusLabel(event.status)" />
                <span class="font-mono text-[11px] text-tertiary">
                  投递 {{ event.deliveries }} 次 · 省略 {{ event.truncatedAlerts }}
                </span>
              </div>
              <div class="font-mono text-[11px] text-secondary">
                发生 {{ formatCompactDateTime(event.startsAt) }} · 恢复 {{ formatCompactDateTime(event.endsAt) }}
              </div>
              <p v-if="event.truncatedAlerts > 0" :class="noticeBox({ tone: 'warning' })">
                发送端报告曾省略 {{ event.truncatedAlerts }} 条告警
              </p>
              <div v-if="Object.keys(event.annotations).length" class="border border-border-subtle rounded bg-muted/50 divide-y divide-border-subtle text-xs">
                <div v-for="(val, key) in event.annotations" :key="String(key)" class="px-2.5 py-1.5 space-y-0.5">
                  <span class="font-mono text-[10px] text-tertiary block">{{ key }}</span>
                  <span class="text-foreground break-words">{{ val }}</span>
                </div>
              </div>
              <details :class="detailsBox">
                <summary :class="summaryTrigger" class="text-[11px] text-tertiary">分组与接收方</summary>
                <div class="mt-1 font-mono text-[11px] text-secondary space-y-0.5 break-all">
                  <div>event: {{ event.id }}</div>
                  <div>group: {{ event.groupId }} ({{ event.groupKey }})</div>
                  <div>receiver: {{ event.receiver }}</div>
                </div>
              </details>
            </li>
          </ul>

          <div v-if="eventBefore || history.data.value?.hasMore" class="flex items-center gap-2 pt-1">
            <Button v-if="eventBefore" variant="outline" class="h-7 text-xs" @click="eventBefore = undefined">返回最新通知</Button>
            <Button v-if="history.data.value?.hasMore" variant="outline" class="h-7 text-xs" @click="eventBefore = history.data.value.nextCursor ?? undefined">更早通知</Button>
          </div>
        </div>
      </div>
    </SlideDrawer>
  </div>
</template>
