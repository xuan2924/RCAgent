<script setup lang="ts">
import { ref, watch, toRaw } from 'vue'
import { useQuery, useMutation, useQueryClient } from '@tanstack/vue-query'
import { approvals, type ToolPolicy } from '../api/approvals'
import Button from './ui/button/Button.vue'
import PendingButton from './PendingButton.vue'
import HelpTip from './HelpTip.vue'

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
  query_logs: '按服务、实例与时间窗口查询已接入的日志记录',
  query_metrics: '查询服务指标时间序列与窗口聚合样本',
  search_traces: '按服务、实例或操作关键字搜索候选调用链',
  get_trace: '按 Trace ID 重建调用链拓扑与 Span 详情',
  query_topology: '基于跨服务 Span 父关系聚合上下游依赖拓扑',
  search_knowledge: '检索运维手册与历史案例知识库',
  workspace: '在隔离容器内读写任务材料与执行分析脚本（最低要求人工审批）',
  remediation: '生成结构化模拟修复建议并申请执行预定义动作',
  report: '汇总可追溯证据并发布最终诊断报告',
}

const options: { value: ApprovalDecision; label: string; activeClass: string }[] = [
  { value: 'AUTO', label: '自动允许', activeClass: 'bg-success-subtle! text-success! font-semibold! shadow-[0_1px_2px_rgba(4,120,87,0.12)]!' },
  { value: 'CONFIRM', label: '人工审批', activeClass: 'bg-warning-subtle! text-warning! font-semibold! shadow-[0_1px_2px_rgba(180,83,9,0.12)]!' },
  { value: 'DENY', label: '拒绝', activeClass: 'bg-danger-subtle! text-danger! font-semibold! shadow-[0_1px_2px_rgba(190,18,60,0.12)]!' },
]

function setPolicy(tool: string, decision: ApprovalDecision) {
  if (!form.value) return
  if (tool === 'grid! grid-cols-[minmax(340px,0.92fr)_minmax(380px,1.08fr)]! gap-[1.15rem]! items-stretch! max-[1100px]:grid-cols-[1fr]!' && decision === 'AUTO') return
  form.value.tools[tool] = decision
}
</script>
<template>
  <section class="bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)] max-w-full" aria-label="工具审批策略">
    <div class="flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0">
      <div class="flex items-center gap-2">
        <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">工具审批策略</h2>
        <HelpTip text="仅影响下一次运行。自动允许仍受角色权限、任务范围和预算约束；未实现能力始终拒绝。审批不能授权宿主机命令或任意真实修复。" />
      </div>
      <span class="inline-flex items-center gap-[0.325rem] rounded-full p-[0.15rem_0.55rem] bg-neutral-subtle text-neutral border border-badge-border text-[0.725rem] font-semibold tracking-[0.01em] whitespace-nowrap leading-[1.35] border-neutral-border">下次运行生效</span>
    </div>
    <p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">为每个诊断工具配置执行门禁。workspace 最低要求人工确认；服务端会将任何 AUTO 配置提升为 CONFIRM，且需部署端显式启用隔离执行器。</p>
    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="query.isPending.value" role="status">正在读取策略…</p>
    <p v-else-if="query.error.value" role="alert" class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere">
      {{ query.error.value.message }}
      <Button variant="outline" @click="query.refetch()">重试</Button>
    </p>
    <form v-else-if="form" class="flex flex-col gap-3 flex-[1] [&_>_button]:[align-self:flex-start] [&_>_button]:mt-auto [&_>_span]:[align-self:flex-start] [&_>_span]:mt-auto max-w-full" @submit.prevent="save.mutate()">
      <div class="border border-border rounded-[0.675rem] bg-surface overflow-hidden" role="table" aria-label="工具审批策略列表">
        <div v-for="(_, tool) in form.tools" :key="tool" class="flex items-center justify-between gap-4 p-[0.65rem_1rem] [border-bottom:1px_solid_var(--color-border-subtle)] flex-wrap [&:last-child]:[border-bottom:none] [&:hover]:bg-muted" role="row">
          <div class="flex flex-col gap-[0.15rem] min-w-[180px]" role="cell">
            <div><code class="font-mono text-[0.78125em] bg-muted-surface text-[#1e293b] p-[0.125rem_0.4rem] rounded-[0.325rem] border border-border-subtle">{{ tool }}</code></div>
            <span class="text-[0.75rem] text-tertiary">{{ toolDescriptions[String(tool)] ?? '诊断运行时受控工具' }}</span>
          </div>
          <div class="inline-flex items-center bg-muted-surface border border-border rounded-[0.45rem] p-[2px] gap-[2px]" role="radiogroup" :aria-label="`${String(tool)} 审批策略`">
            <button
              v-for="opt in options"
              :key="opt.value"
              type="button"
              role="radio"
              :aria-checked="form.tools[tool] === opt.value"
              :disabled="String(tool) === 'grid! grid-cols-[minmax(340px,0.92fr)_minmax(380px,1.08fr)]! gap-[1.15rem]! items-stretch! max-[1100px]:grid-cols-[1fr]!' && opt.value === 'AUTO'"
              class="border-0 bg-transparent text-secondary text-[0.75rem] font-medium p-[0.275rem_0.65rem] rounded-[0.35rem] cursor-pointer [transition:all_0.15s_ease] whitespace-nowrap [&:hover:not(:disabled)]:text-foreground [&:disabled]:opacity-[0.4] [&:disabled]:cursor-not-allowed"
              :class="form.tools[tool] === opt.value ? opt.activeClass : ''"
              @click="setPolicy(String(tool), opt.value)"
            >
              {{ opt.label }}
            </button>
          </div>
        </div>
      </div>

      <div class="flex flex-row flex-wrap items-end gap-2 flex-[0_1_auto] mt-2">
        <label class="flex flex-col gap-1 text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface min-w-[115px] flex-[0_1_140px]">
          <span class="flex items-center gap-1">
            审批等待上限（秒）
            <HelpTip text="等待不暂停父任务总超时；取消或失效租约使旧申请不可执行。等待中重启后不会自动重放该次审批。" />
          </span>
          <input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]" v-model.number="form.approvalSeconds" type="number" min="5" max="600" required />
        </label>
        <div class="inline-flex items-center gap-2 ml-auto h-[34px]">
          <PendingButton :pending="save.isPending.value" reason="正在保存审批策略" type="submit">保存工具策略</PendingButton>
        </div>
      </div>
      <p v-if="save.error.value" role="alert" class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere">{{ save.error.value.message }}</p>
      <p v-if="saved" role="status" class="m-[0.5rem_0] leading-[1.5] [&:last-child]:mb-0 bg-evidence-subtle text-[#115e59] p-[0.6rem_0.9rem] [border:1px_solid_#99f6e4] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem]">策略已保存，下次运行生效。</p>
    </form>
  </section>
</template>
