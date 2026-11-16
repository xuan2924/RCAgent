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
  <header>
    <div>
      <div class="flex items-center gap-2">
        <h1>诊断工作台</h1>
        <HelpTip text="从现象出发，保留可追溯的调查记录。待执行不是已诊断；任务的执行状态以 PostgreSQL 持久化状态为准，不代表业务服务的健康状态。" />
      </div>
      <p class="help">管理与追踪 Agent 根因分析任务，实时检视子智能体调用链、关联证据与模拟修复。</p>
    </div>
    <Button type="button" @click="openModal()">
      <Plus :size="15" aria-hidden="true" />+ 发起诊断
    </Button>
  </header>

  <div class="filter-bar mb-3">
    <div class="filter-row justify-between items-center">
      <div class="flex items-center gap-2 flex-wrap">
        <span class="inline-flex items-center gap-1.5 text-xs font-semibold text-primary">
          <Sparkles :size="14" aria-hidden="true" />快捷发起场景诊断：
        </span>
        <button
          type="button"
          class="quick-chip"
          @click="openModal('order-service', '订单请求响应变慢，连接池获取连接超时并引起上游网关 504')"
        >
          order-service · 连接池超时与网关 504
        </button>
        <button
          type="button"
          class="quick-chip"
          @click="openModal('gateway-service', '上游网关 5xx 错误率升高，下游调用耗时异常')"
        >
          gateway-service · 上游 5xx 延迟异常
        </button>
        <button
          type="button"
          class="quick-chip"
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
    <DialogOverlay class="dialog-backdrop" />
    <DialogContent class="modal-panel">
      <div class="section-heading">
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

  <section class="panel records">
    <div class="section-heading">
      <div>
        <h2>诊断任务记录</h2>
        <p class="help m-0">点击任务进入工作台详情查看实时事件流、子智能体证据、调用链与模拟修复。</p>
      </div>
      <span v-if="query.data.value?.length" class="badge badge-neutral">共 {{ query.data.value.length }} 条记录</span>
    </div>

    <p v-if="query.isPending.value" role="status">正在读取任务…</p>
    <p v-else-if="query.error.value" class="error" role="alert">{{ query.error.value.message }}</p>
    <div v-else-if="!query.data.value?.length" class="empty">
      <ClipboardList :size="28" aria-hidden="true" />
      <p>暂无诊断任务，点击右上角「+ 发起诊断」或下方快捷模板开始调查。</p>
      <div class="quick-actions">
        <button
          type="button"
          class="quick-chip"
          @click="openModal('order-service', '订单请求变慢，上游出现超时')"
        >
          + 试试诊断：order-service 超时场景
        </button>
      </div>
    </div>
    <ul v-else class="task-list">
      <li v-for="task in query.data.value" :key="task.id">
        <RouterLink :to="`/tasks/${task.id}`" class="task-link">
          <div class="section-heading mb-1">
            <div class="flex items-center gap-2 flex-wrap">
              <strong>{{ task.service }}</strong>
              <code>{{ task.id.slice(0, 8) }}</code>
            </div>
            <StatusBadge :status="task.status" :label="statusLabel(task.status)" />
          </div>
          <p>{{ task.symptom }}</p>
          <div class="flex items-center justify-between flex-wrap gap-2 mt-1">
            <small>故障窗口 (UTC)：{{ task.start }} → {{ task.end }}</small>
            <small>创建于 {{ new Date(task.createdAt).toLocaleString() }} · {{ task.createdBy }}</small>
          </div>
        </RouterLink>
      </li>
    </ul>
    <div class="pagination">
      <Button v-if="before" variant="outline" @click="before = undefined">返回最新</Button>
      <Button v-if="query.data.value?.length === 20" variant="outline" @click="before = query.data.value.at(-1)?.id">更早的任务</Button>
    </div>
  </section>
</template>
