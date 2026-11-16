<script setup lang="ts">
import { computed, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { useQuery } from '@tanstack/vue-query'
import { Bell, Flame, Activity, CheckCircle2, Inbox, RefreshCw } from 'lucide-vue-next'
import { alerts, alertStatusLabel, type AlertSearch, type AlertStatus } from '../api/alerts'
import { statusLabel } from '../api/tasks'
import Button from '../components/ui/button/Button.vue'
import PendingButton from '../components/PendingButton.vue'
import HelpTip from '../components/HelpTip.vue'
import StatusBadge from '../components/StatusBadge.vue'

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
const activeTaskCount = computed(() => items.value.filter(i => i.taskStatus && ['QUEUED', 'RUNNING', 'WAITING_APPROVAL'].includes(i.taskStatus)).length)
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

function select(id: string) { eventBefore.value = undefined; selected.value = id }
function time(value: string | null) { return value ? new Date(value).toLocaleString() : '-' }
</script>
<template>
  <header class="m-[0_0_1rem] pb-[0.85rem] [border-bottom:1px_solid_var(--color-border-subtle)] flex items-start justify-between gap-4 flex-wrap">
    <div>
      <div class="flex items-center gap-2">
        <h1 class="text-[1.375rem] font-bold tracking-[-0.025em] leading-[1.25] text-foreground m-[0_0_0.25rem]">告警归档</h1>
        <HelpTip text="通知与调查分开记录。恢复通知不代表服务已获验证恢复，也不会直接结束诊断任务。" />
      </div>
      <p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">汇聚 Alertmanager 告警通知并关联诊断任务；恢复通知不等于服务已验证恢复。</p>
    </div>
  </header>

  <div class="grid grid-cols-[repeat(auto-fit,minmax(185px,1fr))] gap-[0.85rem] mb-4" aria-label="告警状态概览">
    <button
      type="button"
      class="bg-surface border border-border rounded-[0.675rem] p-[0.85rem_1rem] shadow-subtle flex flex-col gap-1 text-left [transition:all_0.18s_var(--ease-out-expo)] cursor-pointer [&:hover]:border-input-border [&:hover]:shadow-card [&:hover]:[transform:translateY(-1px)]"
      :class="{ 'border-primary! bg-[#f5f7ff]!': submitted.status === 'FIRING' }"
      @click="quickFilterStatus('FIRING')"
    >
      <span class="flex items-center justify-between gap-[0.4rem] text-[0.75rem] font-semibold text-secondary">
        <span class="flex items-center gap-1.5"><Flame :size="14" class="text-danger" aria-hidden="true" />触发中通知</span>
        <StatusBadge status="FIRING" label="FIRING" />
      </span>
      <span class="text-[1.5rem] font-bold tracking-[-0.03em] leading-[1.2] text-foreground tabular-nums">{{ firingCount }}</span>
      <span class="text-[0.725rem] text-tertiary">当前列表触发态告警</span>
    </button>

    <div class="bg-surface border border-border rounded-[0.675rem] p-[0.85rem_1rem] shadow-subtle flex flex-col gap-1 text-left [transition:all_0.18s_var(--ease-out-expo)] cursor-pointer [&:hover]:border-input-border [&:hover]:shadow-card [&:hover]:[transform:translateY(-1px)]">
      <span class="flex items-center justify-between gap-[0.4rem] text-[0.75rem] font-semibold text-secondary">
        <span class="flex items-center gap-1.5"><Activity :size="14" class="text-info" aria-hidden="true" />关联诊断运行中</span>
        <StatusBadge status="RUNNING" label="DIAGNOSING" />
      </span>
      <span class="text-[1.5rem] font-bold tracking-[-0.03em] leading-[1.2] text-foreground tabular-nums">{{ activeTaskCount }}</span>
      <span class="text-[0.725rem] text-tertiary">已关联活跃调查任务</span>
    </div>

    <button
      type="button"
      class="bg-surface border border-border rounded-[0.675rem] p-[0.85rem_1rem] shadow-subtle flex flex-col gap-1 text-left [transition:all_0.18s_var(--ease-out-expo)] cursor-pointer [&:hover]:border-input-border [&:hover]:shadow-card [&:hover]:[transform:translateY(-1px)]"
      :class="{ 'border-primary! bg-[#f5f7ff]!': submitted.status === 'RESOLVED' }"
      @click="quickFilterStatus('RESOLVED')"
    >
      <span class="flex items-center justify-between gap-[0.4rem] text-[0.75rem] font-semibold text-secondary">
        <span class="flex items-center gap-1.5"><CheckCircle2 :size="14" class="text-success" aria-hidden="true" />恢复通知</span>
        <StatusBadge status="RESOLVED" label="RESOLVED" />
      </span>
      <span class="text-[1.5rem] font-bold tracking-[-0.03em] leading-[1.2] text-foreground tabular-nums">{{ resolvedCount }}</span>
      <span class="text-[0.725rem] text-tertiary">仅代表通知恢复，非验证结论</span>
    </button>

    <button
      type="button"
      class="bg-surface border border-border rounded-[0.675rem] p-[0.85rem_1rem] shadow-subtle flex flex-col gap-1 text-left [transition:all_0.18s_var(--ease-out-expo)] cursor-pointer [&:hover]:border-input-border [&:hover]:shadow-card [&:hover]:[transform:translateY(-1px)]"
      :class="{ 'border-primary! bg-[#f5f7ff]!': !submitted.status }"
      @click="quickFilterStatus('')"
    >
      <span class="flex items-center justify-between gap-[0.4rem] text-[0.75rem] font-semibold text-secondary">
        <span class="flex items-center gap-1.5"><Inbox :size="14" class="text-secondary" aria-hidden="true" />当前页归档</span>
        <span class="inline-flex items-center gap-[0.325rem] rounded-full p-[0.15rem_0.55rem] bg-neutral-subtle text-neutral border border-badge-border text-[0.725rem] font-semibold tracking-[0.01em] whitespace-nowrap leading-[1.35] border-neutral-border">ALL</span>
      </span>
      <span class="text-[1.5rem] font-bold tracking-[-0.03em] leading-[1.2] text-foreground tabular-nums">{{ items.length }}</span>
      <span class="text-[0.725rem] text-tertiary">{{ submitted.service || '全部服务' }}</span>
    </button>
  </div>

  <section class="bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)]" aria-live="polite">
    <div class="flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0">
      <div>
        <div class="flex items-center gap-2">
          <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">告警与诊断列表</h2>
          <HelpTip text="留空查看全部服务；列表按首次归档时间倒序，接收时间以本地时区显示。重复事件合并归档，关联任务保持自身执行状态。" />
        </div>
        <p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden m-0">{{ submitted.service || '全部服务' }} / {{ submitted.status ? alertStatusLabel(submitted.status) : '全部通知' }}</p>
      </div>

      <form class="flex flex-row gap-2 flex-[0_1_auto] [&_>_button]:[align-self:flex-start] [&_>_button]:mt-auto [&_>_span]:[align-self:flex-start] [&_>_span]:mt-auto flex-wrap items-end items-center m-0 flex-none" @submit.prevent="search">
        <label class="flex flex-col gap-1 text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface min-w-[130px] flex-[1_1_150px]" style="flex: 0 1 180px; min-width: 150px">
          <span class="sr-only">关联服务（可选）</span>
          <input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]" v-model="service" maxlength="128" placeholder="服务名 (如 order-service)" aria-label="关联服务（可选）" />
        </label>
        <label class="flex flex-col gap-1 text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface min-w-[115px] flex-[0_1_140px]">
          <span class="sr-only">告警状态</span>
          <select class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary bg-surface text-foreground border border-input-border rounded-[0.4375rem] p-[0.35rem_0.625rem] text-[0.8125rem] leading-[1.4] min-h-[34px] w-full min-w-0 shadow-[0_1px_2px_rgba(15,23,42,0.02)] [transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:hover]:border-[#94a3b8] [&:focus]:border-primary [&:focus]:shadow-focus [&:focus]:[outline:none]" v-model="status" aria-label="告警状态">
            <option value="">全部通知</option>
            <option value="FIRING">触发通知</option>
            <option value="RESOLVED">恢复通知</option>
          </select>
        </label>
        <div class="inline-flex items-center gap-2 ml-auto h-[34px]">
          <PendingButton :pending="records.isFetching.value" reason="正在读取告警，请等待本次查询结束" type="submit">查询告警</PendingButton>
          <Button variant="outline" type="button" @click="records.refetch()">
            <RefreshCw :size="13" aria-hidden="true" />刷新列表
          </Button>
        </div>
      </form>
    </div>

    <p v-if="validation" class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere" role="alert">{{ validation }}</p>
    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="records.isPending.value" role="status">正在读取告警…</p>
    <div v-else-if="records.error.value" class="text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere" role="alert">
      {{ records.error.value.message }}
      <Button variant="outline" @click="records.refetch()">重试</Button>
    </div>
    <template v-else>
      <p v-if="records.isFetching.value" class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden" role="status">正在刷新，当前显示上次读取结果。</p>
      <div v-if="!records.data.value?.items.length" class="flex min-h-[170px] flex-col items-center justify-center gap-[0.65rem] text-tertiary [background:linear-gradient(180deg,rgba(248,250,252,0.6)_0%,rgba(241,245,249,0.4)_100%)] [border:1px_dashed_var(--color-border)] rounded-[0.675rem] p-[1.5rem_1.25rem] text-center m-[0.4rem_0] [&_svg]:text-[#94a3b8] [&_svg]:[stroke-width:1.6]">
        <Bell :size="28" aria-hidden="true" />
        <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">暂无匹配的告警归档，不表示服务没有异常。</p>
        <div class="flex flex-wrap items-center justify-center gap-[0.4rem] mt-1 text-[0.75rem] text-secondary">
          <span>试试筛选常见服务：</span>
          <button type="button" class="inline-flex items-center gap-1 p-[0.2rem_0.6rem] rounded-full border border-border bg-surface text-primary font-mono text-[0.725rem] font-medium cursor-pointer [transition:all_0.15s_ease] [&:hover]:bg-selected [&:hover]:border-badge-border [&:hover]:[transform:translateY(-1px)]" @click="quickFilterService('order-service')">order-service</button>
          <button type="button" class="inline-flex items-center gap-1 p-[0.2rem_0.6rem] rounded-full border border-border bg-surface text-primary font-mono text-[0.725rem] font-medium cursor-pointer [transition:all_0.15s_ease] [&:hover]:bg-selected [&:hover]:border-badge-border [&:hover]:[transform:translateY(-1px)]" @click="quickFilterService('gateway-service')">gateway-service</button>
          <Button variant="outline" @click="records.refetch()">刷新归档</Button>
        </div>
      </div>
      <div v-else class="overflow-x-auto mt-[0.85rem] border border-border rounded-[0.675rem] bg-surface [&_table]:w-full [&_table]:border-collapse [&_table]:table-fixed [&_table]:text-[0.8125rem] [&_table]:tabular-nums [&_caption]:text-left [&_caption]:text-secondary [&_caption]:text-[0.75rem] [&_caption]:p-[0.55rem_0.85rem] [&_caption]:bg-muted [&_caption]:[border-bottom:1px_solid_var(--color-border)] [&_th]:text-left [&_th]:text-[0.725rem] [&_th]:font-semibold [&_th]:uppercase [&_th]:tracking-[0.03em] [&_th]:text-secondary [&_th]:bg-muted [&_th]:[border-bottom:1px_solid_var(--color-border)] [&_th]:p-[0.55rem_0.85rem] [&_td]:text-left [&_td]:[border-bottom:1px_solid_var(--color-border-subtle)] [&_td]:p-[0.6rem_0.85rem] [&_td]:wrap-anywhere [&_td]:align-top [&_tbody_tr]:[transition:background-color_0.15s_var(--ease-out-expo)] [&_tbody_tr:hover]:bg-muted [&_tbody_tr:last-child_td]:[border-bottom:none] [&_th:first-child]:w-auto [&_table]:min-w-[var(--alert-table-width)]">
        <table>
          <caption>展开名称查看完整标识；告警状态与诊断状态分别展示。</caption>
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
              <th>告警状态</th>
              <th>关联诊断</th>
              <th>最后接收（本地）</th>
              <th>通知记录</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in records.data.value.items" :key="row.id">
              <td>
                <details class="rounded-[0.45rem] [&_>_summary]:cursor-pointer [&_>_summary]:font-medium [&_>_summary]:text-foreground [&_>_summary]:p-[0.25rem_0] [&_>_summary]:select-none [&_>_summary]:[transition:color_0.18s_var(--ease-out-expo)] [&_>_summary:hover]:text-primary">
                  <summary class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary cursor-pointer overflow-hidden text-ellipsis whitespace-nowrap font-medium">{{ row.name || '未命名告警' }}</summary>
                  <div class="wrap-anywhere text-[length:var(--text-help)] text-secondary bg-surface border border-border-subtle rounded-[0.45rem] p-[0.6rem] mt-[0.4rem]">
                    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">{{ row.name || '未命名告警' }}</p>
                    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">{{ row.service || '未指定服务' }}</p>
                    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">来源：{{ row.source }}</p>
                    <code class="font-mono text-[0.78125em] bg-muted-surface text-[#1e293b] p-[0.125rem_0.4rem] rounded-[0.325rem] border border-border-subtle">{{ row.id }}</code>
                  </div>
                </details>
                <small class="block text-tertiary text-[0.725rem] wrap-anywhere mt-[0.2rem]">{{ row.service || '未指定服务' }}</small>
              </td>
              <td>
                <StatusBadge :status="row.status" :label="alertStatusLabel(row.status)" />
              </td>
              <td>
                <template v-if="row.taskId">
                  <StatusBadge :status="row.taskStatus || 'QUEUED'" :label="row.taskStatus ? statusLabel(row.taskStatus) : '暂无任务状态'" />
                  <div>
                    <RouterLink :to="`/tasks/${row.taskId}`" class="text-primary [text-decoration:none] font-medium [transition:color_0.18s_var(--ease-out-expo),opacity_0.18s_var(--ease-out-expo)] [&:hover]:text-primary-hover [&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary inline-block mt-1 text-[0.78125rem]">查看诊断</RouterLink>
                  </div>
                </template>
                <span v-else class="text-tertiary text-xs">未关联任务</span>
              </td>
              <td>{{ time(row.lastReceivedAt) }}</td>
              <td><Button variant="outline" @click="select(row.id)">查看通知</Button></td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="flex flex-wrap items-center gap-[0.6rem] mt-[0.85rem]">
        <Button v-if="before" variant="outline" @click="before = undefined">返回最新归档</Button>
        <Button v-if="records.data.value?.hasMore" variant="outline" @click="before = records.data.value.nextCursor ?? undefined">更早的归档</Button>
      </div>
    </template>
  </section>

  <section v-if="selected" class="bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)] mt-[var(--spacing-section)] [.grid>&]:mt-0" aria-live="polite">
    <div class="flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0">
      <div>
        <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">通知历史</h2>
        <p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">首次分组与接收方随事件保留；重复投递计数不是请求总量，也不是完整 HTTP 投递日志。</p>
      </div>
      <Button variant="outline" @click="selected = null">关闭详情</Button>
    </div>
    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="detail.isPending.value" role="status">正在读取告警身份…</p>
    <div v-else-if="detail.error.value" class="text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere" role="alert">
      {{ detail.error.value.message }}
      <Button variant="outline" @click="detail.refetch()">重试身份查询</Button>
    </div>
    <div v-else-if="detail.data.value" class="wrap-anywhere text-[length:var(--text-help)] text-secondary bg-surface border border-border-subtle rounded-[0.45rem] p-[0.6rem] mt-[0.4rem]">
      <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">当前归档状态：{{ alertStatusLabel(detail.data.value.alert.status) }} / 当前发生时间：{{ time(detail.data.value.alert.startsAt) }}</p>
      <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">来源：{{ detail.data.value.alert.source }} / 服务：{{ detail.data.value.alert.service || '未指定服务' }}</p>
      <code class="font-mono text-[0.78125em] bg-muted-surface text-[#1e293b] p-[0.125rem_0.4rem] rounded-[0.325rem] border border-border-subtle">{{ selected }}</code>
      <pre class="font-mono text-[0.78125rem] leading-[1.55] whitespace-pre-wrap wrap-anywhere bg-[#0f172a] text-[#e2e8f0] p-[0.65rem_0.85rem] rounded-[0.45rem] [border:1px_solid_#1e293b] m-[0.45rem_0] overflow-x-auto">{{ JSON.stringify(detail.data.value.labels, null, 2) }}</pre>
    </div>
    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="history.isPending.value" role="status">正在读取通知事件…</p>
    <div v-else-if="history.error.value" class="text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere" role="alert">
      {{ history.error.value.message }}
      <Button variant="outline" @click="history.refetch()">重试通知查询</Button>
    </div>
    <template v-else>
      <p v-if="history.isFetching.value" class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden" role="status">正在刷新通知，当前显示上次读取结果。</p>
      <div v-if="!history.data.value?.items.length" class="flex min-h-[170px] flex-col items-center justify-center gap-[0.65rem] text-tertiary [background:linear-gradient(180deg,rgba(248,250,252,0.6)_0%,rgba(241,245,249,0.4)_100%)] [border:1px_dashed_var(--color-border)] rounded-[0.675rem] p-[1.5rem_1.25rem] text-center m-[0.4rem_0] [&_svg]:text-[#94a3b8] [&_svg]:[stroke-width:1.6]">
        <Bell :size="28" aria-hidden="true" />
        <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">暂无可读取的通知事件。</p>
        <Button variant="outline" @click="history.refetch()">刷新通知</Button>
      </div>
      <ul v-else class="list-none p-0 m-0 flex flex-col gap-2 [&_>_li]:border [&_>_li]:border-border-subtle [&_>_li]:rounded-[0.625rem] [&_>_li]:bg-surface [&_>_li]:[transition:all_0.2s_var(--ease-out-expo)] [&_>_li:hover]:border-input-border [&_>_li:hover]:shadow-subtle [&_>_li:hover]:[transform:translateY(-1px)]">
        <li v-for="event in history.data.value.items" :key="event.id" class="p-[0.85rem_1rem] m-[0.5rem_0] bg-muted border border-border-subtle rounded-[0.625rem] wrap-anywhere [transition:border-color_0.2s_var(--ease-out-expo),background-color_0.2s_var(--ease-out-expo)] [ol>&]:m-0 [&:hover]:border-border [&_time]:text-secondary [&_time]:text-[length:var(--text-help)] [&_time]:tabular-nums [&_details]:text-secondary [&_details]:text-[length:var(--text-help)] [&_details]:tabular-nums [&_pre]:font-mono [&_pre]:text-[0.78125rem] [&_pre]:leading-[1.55] [&_pre]:whitespace-pre-wrap [&_pre]:wrap-anywhere [&_pre]:bg-[#0f172a] [&_pre]:text-[#e2e8f0] [&_pre]:p-[0.65rem_0.85rem] [&_pre]:rounded-[0.45rem] [&_pre]:[border:1px_solid_#1e293b] [&_pre]:m-[0.45rem_0] [&_pre]:overflow-x-auto">
          <StatusBadge :status="event.status" :label="alertStatusLabel(event.status)" />
          <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">发生时间：{{ time(event.startsAt) }} / 通知恢复时间：{{ time(event.endsAt) }}</p>
          <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">已归档投递次数：{{ event.deliveries }} / 最大省略数：{{ event.truncatedAlerts }}</p>
          <p v-if="event.truncatedAlerts > 0" class="m-[0.5rem_0] leading-[1.5] [&:last-child]:mb-0 bg-evidence-subtle text-[#115e59] p-[0.6rem_0.9rem] [border:1px_solid_#99f6e4] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem]">曾报告省略告警，不能将缺失项视为恢复。</p>
          <p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">省略数仅是发送端报告，不代表所有告警或观测均已完整到达。</p>
          <pre class="font-mono text-[0.78125rem] leading-[1.55] whitespace-pre-wrap wrap-anywhere bg-[#0f172a] text-[#e2e8f0] p-[0.65rem_0.85rem] rounded-[0.45rem] [border:1px_solid_#1e293b] m-[0.45rem_0] overflow-x-auto">{{ JSON.stringify(event.annotations, null, 2) }}</pre>
          <details class="rounded-[0.45rem] [&_>_summary]:cursor-pointer [&_>_summary]:font-medium [&_>_summary]:text-foreground [&_>_summary]:p-[0.25rem_0] [&_>_summary]:select-none [&_>_summary]:[transition:color_0.18s_var(--ease-out-expo)] [&_>_summary:hover]:text-primary">
            <summary class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary">标识与分组信息</summary>
            <div class="wrap-anywhere text-[length:var(--text-help)] text-secondary bg-surface border border-border-subtle rounded-[0.45rem] p-[0.6rem] mt-[0.4rem]">
              <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">事件：{{ event.id }}</p>
              <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">业务分组：{{ event.groupId }}</p>
              <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">首次外部分组：{{ event.groupKey }}</p>
              <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">首次接收方：{{ event.receiver }}</p>
              <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">首次受理：{{ time(event.firstReceivedAt) }}</p>
              <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">最近受理：{{ time(event.lastReceivedAt) }}</p>
            </div>
          </details>
        </li>
      </ul>
      <div class="flex flex-wrap items-center gap-[0.6rem] mt-[0.85rem]">
        <Button v-if="eventBefore" variant="outline" @click="eventBefore = undefined">返回最新通知</Button>
        <Button v-if="history.data.value?.hasMore" variant="outline" @click="eventBefore = history.data.value.nextCursor ?? undefined">更早的通知</Button>
      </div>
    </template>
  </section>
</template>
