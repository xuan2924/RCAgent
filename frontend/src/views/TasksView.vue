<script setup lang="ts">
import { ref } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { useRouter } from 'vue-router'
import { DialogRoot, DialogOverlay, DialogContent, DialogTitle, DialogDescription, DialogClose } from 'reka-ui'
import { ClipboardList, Plus, Sparkles, RefreshCw, X } from 'lucide-vue-next'
import { tasks, statusLabel } from '../api/tasks'
import TaskForm from '../components/TaskForm.vue'
import Button from '../components/ui/button/Button.vue'
import StatusBadge from '../components/StatusBadge.vue'
import HelpTip from '../components/HelpTip.vue'

const router = useRouter(), before = ref<string>()
const modalOpen = ref(false)
const draftService = ref(''), draftSymptom = ref('')

const query = useQuery({
  queryKey: ['tasks', before],
  queryFn: () => tasks.list(before.value),
  refetchInterval: 5000,
})

function openModal(service = '', symptom = '') {
  draftService.value = service
  draftSymptom.value = symptom
  modalOpen.value = true
}

function onCreated(id: string) {
  modalOpen.value = false
  void router.push(`/tasks/${id}`)
}
</script>
<template>
  <header class="m-[0_0_1rem] pb-[0.85rem] [border-bottom:1px_solid_var(--color-border-subtle)] flex items-start justify-between gap-4 flex-wrap">
    <div>
      <div class="flex items-center gap-2">
        <h1 class="text-[1.375rem] font-bold tracking-[-0.025em] leading-[1.25] text-foreground m-[0_0_0.25rem]">诊断工作台</h1>
        <HelpTip text="从现象出发，保留可追溯的调查记录。待执行不是已诊断；任务的执行状态以 PostgreSQL 持久化状态为准，不代表业务服务的健康状态。" />
      </div>
      <p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">管理与追踪 Agent 根因分析任务，实时检视子智能体调用链、关联证据与模拟修复。</p>
    </div>
    <Button type="button" @click="openModal()">
      <Plus :size="15" aria-hidden="true" />+ 发起诊断
    </Button>
  </header>

  <div class="bg-surface border border-border rounded-panel p-[0.75rem_1rem] shadow-subtle flex flex-col gap-2 mb-3">
    <div class="flex flex-row flex-wrap items-end gap-2 flex-[0_1_auto] justify-between items-center">
      <div class="flex items-center gap-2 flex-wrap">
        <span class="inline-flex items-center gap-1.5 text-xs font-semibold text-primary">
          <Sparkles :size="14" aria-hidden="true" />快捷发起场景诊断：
        </span>
        <button
          type="button"
          class="inline-flex items-center gap-1 p-[0.2rem_0.6rem] rounded-full border border-border bg-surface text-primary font-mono text-[0.725rem] font-medium cursor-pointer [transition:all_0.15s_ease] [&:hover]:bg-selected [&:hover]:border-badge-border [&:hover]:[transform:translateY(-1px)]"
          @click="openModal('order-service', '订单请求响应变慢，连接池获取连接超时并引起上游网关 504')"
        >
          order-service · 连接池超时与网关 504
        </button>
        <button
          type="button"
          class="inline-flex items-center gap-1 p-[0.2rem_0.6rem] rounded-full border border-border bg-surface text-primary font-mono text-[0.725rem] font-medium cursor-pointer [transition:all_0.15s_ease] [&:hover]:bg-selected [&:hover]:border-badge-border [&:hover]:[transform:translateY(-1px)]"
          @click="openModal('gateway-service', '上游网关 5xx 错误率升高，下游调用耗时异常')"
        >
          gateway-service · 上游 5xx 延迟异常
        </button>
        <button
          type="button"
          class="inline-flex items-center gap-1 p-[0.2rem_0.6rem] rounded-full border border-border bg-surface text-primary font-mono text-[0.725rem] font-medium cursor-pointer [transition:all_0.15s_ease] [&:hover]:bg-selected [&:hover]:border-badge-border [&:hover]:[transform:translateY(-1px)]"
          @click="openModal('payment-service', '支付回调处理延迟增加，疑似存在依赖抖动')"
        >
          payment-service · 回调延迟排查
        </button>
      </div>
      <Button variant="outline" type="button" @click="query.refetch()">
        <RefreshCw :size="13" aria-hidden="true" />刷新列表
      </Button>
    </div>
  </div>

  <DialogRoot v-model:open="modalOpen">
    <DialogOverlay class="fixed inset-0 z-[40] [background:rgba(15,23,42,0.35)] [backdrop-filter:blur(2px)]" />
    <DialogContent class="fixed top-[50%] left-[50%] [transform:translate(-50%,-50%)] z-[50] w-[min(580px,94vw)] max-h-[90vh] bg-surface border border-border rounded-[0.875rem] shadow-[0_20px_40px_-8px_rgba(15,23,42,0.18)] p-6 overflow-y-auto flex flex-col gap-4">
      <div class="flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0">
        <DialogTitle as="h3" class="m-0 text-base font-semibold">新建诊断任务</DialogTitle>
        <DialogClose as-child>
          <Button variant="outline" type="button" aria-label="关闭弹窗">
            <X :size="14" aria-hidden="true" />关闭
          </Button>
        </DialogClose>
      </div>
      <DialogDescription class="sr-only">填写目标服务、故障现象与观测时间范围以发起新的诊断调查任务。</DialogDescription>
      <TaskForm :initial-service="draftService" :initial-symptom="draftSymptom" @created="onCreated" />
    </DialogContent>
  </DialogRoot>

  <section class="bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)] records">
    <div class="flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0">
      <div>
        <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">诊断任务记录</h2>
        <p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden m-0">点击任务进入工作台详情查看实时事件流、子智能体证据、调用链与模拟修复。</p>
      </div>
      <span v-if="query.data.value?.length" class="inline-flex items-center gap-[0.325rem] rounded-full p-[0.15rem_0.55rem] bg-neutral-subtle text-neutral border border-badge-border text-[0.725rem] font-semibold tracking-[0.01em] whitespace-nowrap leading-[1.35] border-neutral-border">共 {{ query.data.value.length }} 条记录</span>
    </div>

    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="query.isPending.value" role="status">正在读取任务…</p>
    <p v-else-if="query.error.value" class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere" role="alert">{{ query.error.value.message }}</p>
    <div v-else-if="!query.data.value?.length" class="flex min-h-[170px] flex-col items-center justify-center gap-[0.65rem] text-tertiary [background:linear-gradient(180deg,rgba(248,250,252,0.6)_0%,rgba(241,245,249,0.4)_100%)] [border:1px_dashed_var(--color-border)] rounded-[0.675rem] p-[1.5rem_1.25rem] text-center m-[0.4rem_0] [&_svg]:text-[#94a3b8] [&_svg]:[stroke-width:1.6]">
      <ClipboardList :size="28" aria-hidden="true" />
      <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">暂无诊断任务，点击右上角「+ 发起诊断」或下方快捷模板开始调查。</p>
      <div class="flex flex-wrap items-center justify-center gap-[0.4rem] mt-1 text-[0.75rem] text-secondary">
        <button
          type="button"
          class="inline-flex items-center gap-1 p-[0.2rem_0.6rem] rounded-full border border-border bg-surface text-primary font-mono text-[0.725rem] font-medium cursor-pointer [transition:all_0.15s_ease] [&:hover]:bg-selected [&:hover]:border-badge-border [&:hover]:[transform:translateY(-1px)]"
          @click="openModal('order-service', '订单请求变慢，上游出现超时')"
        >
          + 试试诊断：order-service 超时场景
        </button>
      </div>
    </div>
    <ul v-else class="list-none p-0 m-0 flex flex-col gap-2 [&_>_li]:border [&_>_li]:border-border-subtle [&_>_li]:rounded-[0.625rem] [&_>_li]:bg-surface [&_>_li]:[transition:all_0.2s_var(--ease-out-expo)] [&_>_li:hover]:border-input-border [&_>_li:hover]:shadow-subtle [&_>_li:hover]:[transform:translateY(-1px)]">
      <li v-for="task in query.data.value" :key="task.id">
        <RouterLink :to="`/tasks/${task.id}`" class="text-inherit [text-decoration:none] font-medium [transition:color_0.18s_var(--ease-out-expo),opacity_0.18s_var(--ease-out-expo)] [&:hover]:text-inherit [&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary block p-[0.85rem_1rem] wrap-anywhere [&_strong]:text-[0.875rem] [&_strong]:font-semibold [&_strong]:text-foreground [&_strong]:mr-2 [&_p]:text-secondary [&_p]:text-[0.8125rem] [&_p]:m-[0.35rem_0] [&_p]:whitespace-pre-wrap [&_p]:[display:-webkit-box] [&_p]:[-webkit-line-clamp:2] [&_p]:[-webkit-box-orient:vertical] [&_p]:overflow-hidden [&_small]:text-tertiary [&_small]:text-[0.725rem] [&_small]:tabular-nums">
          <div class="flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0 mb-1">
            <div class="flex items-center gap-2 flex-wrap">
              <strong>{{ task.service }}</strong>
              <code class="font-mono text-[0.78125em] bg-muted-surface text-[#1e293b] p-[0.125rem_0.4rem] rounded-[0.325rem] border border-border-subtle">{{ task.id.slice(0, 8) }}</code>
            </div>
            <StatusBadge :status="task.status" :label="statusLabel(task.status)" />
          </div>
          <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">{{ task.symptom }}</p>
          <div class="flex items-center justify-between flex-wrap gap-2 mt-1">
            <small>故障窗口 (UTC)：{{ task.start }} → {{ task.end }}</small>
            <small>创建于 {{ new Date(task.createdAt).toLocaleString() }} · {{ task.createdBy }}</small>
          </div>
        </RouterLink>
      </li>
    </ul>
    <div class="flex flex-wrap items-center gap-[0.6rem] mt-[0.85rem]">
      <Button v-if="before" variant="outline" @click="before = undefined">返回最新</Button>
      <Button v-if="query.data.value?.length === 20" variant="outline" @click="before = query.data.value.at(-1)?.id">更早的任务</Button>
    </div>
  </section>
</template>
