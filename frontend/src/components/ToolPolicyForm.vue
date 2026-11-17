<script setup lang="ts">
import StatusBadge from './StatusBadge.vue'
import { ref, watch, toRaw } from 'vue'
import { useQuery, useMutation, useQueryClient } from '@tanstack/vue-query'
import { approvals, type ToolPolicy } from '../api/approvals'
import Button from './ui/button/Button.vue'
import PendingButton from './PendingButton.vue'
import HelpTip from './HelpTip.vue'
import { fieldLabel, fieldInput, noticeBox } from './ui/recipes'

type ApprovalDecision = ToolPolicy['tools'][string]

const client = useQueryClient(), form = ref<ToolPolicy>(), saved = ref(false)
const query = useQuery({ queryKey: ['tool-policy'], queryFn: approvals.policy })
watch(query.data, value => { if (value && !form.value) form.value = structuredClone(toRaw(value)) }, { immediate: true })
const save = useMutation({
  mutationFn: () => approvals.configure(form.value!),
  onMutate: () => { saved.value = false },
  onSuccess: result => { client.setQueryData(['tool-policy'], result); saved.value = true },
})

const toolDescriptions: Record<string, string> = {
  query_logs: '按服务、实例、等级与时间窗口查询日志',
  aggregate_log_patterns: '按错误等级聚类日志模板与样例（非ERROR/WARN扫描需参数审批）',
  query_metrics: '查询服务指标时序与窗口聚合',
  compare_metric_baseline: '对比当前窗口与前置等长基线窗口均值/速率',
  query_histogram_quantiles: '基于 .bucket 累计桶计算近似分位数 P50/P95/P99',
  list_metrics: '发现服务时间窗口内已入库指标目录',
  search_traces: '搜索候选调用链',
  get_trace: '按 Trace ID 重建瀑布图',
  query_topology: '聚合跨服务上下游依赖拓扑',
  search_knowledge: '检索运维手册与历史案例',
  workspace: '离线沙箱文件与命令执行（最低要求人工审批）',
  remediation: '申请预定义模拟恢复动作',
  report: '发布结构化诊断报告',
}

const options: { value: ApprovalDecision; label: string; activeClass: string }[] = [
  { value: 'AUTO', label: '自动允许', activeClass: 'bg-success-subtle! text-success! font-semibold! shadow-success-control!' },
  { value: 'CONFIRM', label: '人工审批', activeClass: 'bg-warning-subtle! text-warning! font-semibold! shadow-warning-control!' },
  { value: 'DENY', label: '拒绝', activeClass: 'bg-danger-subtle! text-danger! font-semibold! shadow-danger-control!' },
]

function setPolicy(tool: string, decision: ApprovalDecision) {
  if (!form.value) return
  if (tool === 'workspace' && decision === 'AUTO') return
  form.value.tools[tool] = decision
}
</script>
<template>
  <section class="bg-surface border border-border rounded-lg divide-y divide-border-subtle" aria-label="工具审批策略">
    <div class="px-4 py-3 flex items-center justify-between gap-2 flex-wrap">
      <div class="flex items-center gap-2">
        <h2 class="m-0 text-sm font-semibold text-foreground">工具审批策略</h2>
        <HelpTip text="workspace 服务端强制最低人工审批（AUTO 自动提升为 CONFIRM）。" />
      </div>
      <StatusBadge tone="neutral" :dot="false">下次运行生效</StatusBadge>
    </div>

    <p class="p-4 text-xs text-secondary m-0" v-if="query.isPending.value" role="status">正在读取策略…</p>
    <div v-else-if="query.error.value" class="p-4" role="alert">
      <div :class="noticeBox({ tone: 'danger' })">
        <span>{{ query.error.value.message }}</span>
        <Button variant="outline" @click="query.refetch()">重试</Button>
      </div>
    </div>
    <form v-else-if="form" @submit.prevent="save.mutate()">
      <div class="divide-y divide-border-subtle" role="table" aria-label="工具审批策略列表">
        <div v-for="(_, tool) in form.tools" :key="tool" class="flex items-center justify-between gap-4 px-4 py-2.5 flex-wrap hover:bg-muted/50" role="row">
          <div class="flex flex-col gap-0.5 min-w-[180px]" role="cell">
            <div><code class="font-mono text-xs font-medium text-code">{{ tool }}</code></div>
            <span class="text-xs text-tertiary">{{ toolDescriptions[String(tool)] ?? '受控诊断工具' }}</span>
          </div>
          <div class="inline-flex items-center bg-muted-surface border border-border rounded-md p-0.5 gap-0.5" role="radiogroup" :aria-label="`${String(tool)} 审批策略`">
            <button
              v-for="opt in options"
              :key="opt.value"
              type="button"
              role="radio"
              :aria-checked="form.tools[tool] === opt.value"
              :disabled="String(tool) === 'workspace' && opt.value === 'AUTO'"
              class="border-0 bg-transparent text-secondary text-xs font-medium px-2.5 py-1 rounded cursor-pointer transition-colors whitespace-nowrap hover:not-disabled:text-foreground disabled:opacity-40 disabled:cursor-not-allowed"
              :class="form.tools[tool] === opt.value ? opt.activeClass : ''"
              @click="setPolicy(String(tool), opt.value)"
            >
              {{ opt.label }}
            </button>
          </div>
        </div>
      </div>

      <div class="px-4 py-3 bg-muted/40 border-t border-border-subtle flex flex-wrap items-end justify-between gap-3">
        <label :class="[fieldLabel, 'w-44']">
          <span class="flex items-center gap-1">
            审批等待上限（秒）
            <HelpTip text="等待审批期间父任务总超时继续计时。" />
          </span>
          <input :class="[fieldInput, 'font-mono']" v-model.number="form.approvalSeconds" type="number" min="5" max="600" required />
        </label>
        <div class="flex items-center gap-3 ml-auto">
          <p v-if="save.error.value" role="alert" :class="noticeBox({ tone: 'danger' })" class="m-0">{{ save.error.value.message }}</p>
          <p v-else-if="saved" role="status" class="m-0 text-xs text-success font-medium">策略已保存</p>
          <PendingButton :pending="save.isPending.value" reason="正在保存" type="submit">保存工具策略</PendingButton>
        </div>
      </div>
    </form>
  </section>
</template>
