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
  { value: 'AUTO', label: '自动允许', activeClass: 'segmented-btn-active-auto' },
  { value: 'CONFIRM', label: '人工审批', activeClass: 'segmented-btn-active-confirm' },
  { value: 'DENY', label: '拒绝', activeClass: 'segmented-btn-active-deny' },
]

function setPolicy(tool: string, decision: ApprovalDecision) {
  if (!form.value) return
  if (tool === 'workspace' && decision === 'AUTO') return
  form.value.tools[tool] = decision
}
</script>
<template>
  <section class="panel detail" aria-label="工具审批策略">
    <div class="section-heading">
      <div class="flex items-center gap-2">
        <h2>工具审批策略</h2>
        <HelpTip text="仅影响下一次运行。自动允许仍受角色权限、任务范围和预算约束；未实现能力始终拒绝。审批不能授权宿主机命令或任意真实修复。" />
      </div>
      <span class="badge badge-neutral">下次运行生效</span>
    </div>
    <p class="help">为每个诊断工具配置执行门禁。workspace 最低要求人工确认；服务端会将任何 AUTO 配置提升为 CONFIRM，且需部署端显式启用隔离执行器。</p>
    <p v-if="query.isPending.value" role="status">正在读取策略…</p>
    <p v-else-if="query.error.value" role="alert" class="error">
      {{ query.error.value.message }}
      <Button variant="outline" @click="query.refetch()">重试</Button>
    </p>
    <form v-else-if="form" class="detail" @submit.prevent="save.mutate()">
      <div class="policy-list" role="table" aria-label="工具审批策略列表">
        <div v-for="(_, tool) in form.tools" :key="tool" class="policy-row" role="row">
          <div class="policy-tool-info" role="cell">
            <div><code>{{ tool }}</code></div>
            <span class="policy-tool-desc">{{ toolDescriptions[String(tool)] ?? '诊断运行时受控工具' }}</span>
          </div>
          <div class="segmented-control" role="radiogroup" :aria-label="`${String(tool)} 审批策略`">
            <button
              v-for="opt in options"
              :key="opt.value"
              type="button"
              role="radio"
              :aria-checked="form.tools[tool] === opt.value"
              :disabled="String(tool) === 'workspace' && opt.value === 'AUTO'"
              class="segmented-btn"
              :class="form.tools[tool] === opt.value ? opt.activeClass : ''"
              @click="setPolicy(String(tool), opt.value)"
            >
              {{ opt.label }}
            </button>
          </div>
        </div>
      </div>

      <div class="filter-row mt-2">
        <label class="filter-field filter-field-sm">
          <span class="flex items-center gap-1">
            审批等待上限（秒）
            <HelpTip text="等待不暂停父任务总超时；取消或失效租约使旧申请不可执行。等待中重启后不会自动重放该次审批。" />
          </span>
          <input v-model.number="form.approvalSeconds" type="number" min="5" max="600" required />
        </label>
        <div class="filter-actions">
          <PendingButton :pending="save.isPending.value" reason="正在保存审批策略" type="submit">保存工具策略</PendingButton>
        </div>
      </div>
      <p v-if="save.error.value" role="alert" class="error">{{ save.error.value.message }}</p>
      <p v-if="saved" role="status" class="notice">策略已保存，下次运行生效。</p>
    </form>
  </section>
</template>
