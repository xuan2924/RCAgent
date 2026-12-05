<script setup lang="ts">
import StatusBadge from '../../components/StatusBadge.vue'
import { computed, ref, watch, toRaw } from 'vue'
import { useQuery, useMutation, useQueryClient } from '@tanstack/vue-query'
import { toolPolicy, type ToolPolicy } from '../../api/tool-policy'
import { errorText } from '../../api/client'
import Button from '../../components/ui/button/Button.vue'
import PendingButton from '../../components/PendingButton.vue'
import HelpTip from '../../components/HelpTip.vue'
import { noticeBox } from '../../components/ui/recipes'

type PolicyDecision = ToolPolicy['tools'][string]

const client = useQueryClient(), form = ref<ToolPolicy>(), saved = ref(false)
const query = useQuery({ queryKey: ['tool-policy'], queryFn: ({ signal }) => toolPolicy.get(signal) })
watch(query.data, value => { if (value && !form.value) form.value = structuredClone(toRaw(value)) }, { immediate: true })
const save = useMutation({
  mutationFn: () => toolPolicy.update(form.value!),
  onMutate: () => { saved.value = false },
  onSuccess: result => { client.setQueryData(['tool-policy'], result); saved.value = true },
})

const toolDescriptions: Record<string, string> = {
  query_logs: '按服务、实例、等级与时间窗口查询日志',
  aggregate_log_patterns: '按WARN/ERROR/FATAL聚合日志模板与样例',
  query_metrics: '查询服务指标时序与窗口聚合',
  compare_metric_baseline: '对比当前窗口与前置等长基线窗口均值/速率',
  query_histogram_quantiles: '基于 .bucket 累计桶计算近似分位数 P50/P95/P99',
  list_metrics: '发现服务时间窗口内已入库指标目录',
  search_traces: '搜索候选调用链',
  get_trace: '按 Trace ID 重建瀑布图',
  query_topology: '聚合跨服务上下游依赖拓扑',
  search_knowledge: '检索历史知识参考（不计作观测证据）',
  read_attachment: '只读读取任务附件文本（单次有界，记作本运行证据）',
}

// submit_report is a runtime protocol, not a user-configurable tool; hide even if an older API echoes it.
const configurableTools = computed(() =>
  Object.keys(form.value?.tools ?? {}).filter(tool => tool !== 'submit_report'),
)

const options: { value: PolicyDecision; label: string; activeClass: string }[] = [
  { value: 'AUTO', label: '自动允许', activeClass: 'bg-success-subtle! text-success! font-semibold! shadow-success-control!' },
  { value: 'DENY', label: '拒绝', activeClass: 'bg-danger-subtle! text-danger! font-semibold! shadow-danger-control!' },
]

function setPolicy(tool: string, decision: PolicyDecision) {
  if (!form.value) return
  form.value.tools[tool] = decision
}
</script>
<template>
  <section class="bg-surface border border-border rounded-lg divide-y divide-border-subtle" aria-label="工具只读策略">
    <div class="px-4 py-3 flex items-center justify-between gap-2 flex-wrap">
      <div class="flex items-center gap-2">
        <h2 class="m-0 text-sm font-semibold text-foreground">工具只读策略</h2>
        <HelpTip text="只读护栏固定拒绝超过一小时的查询窗、offset > 1000 的日志分页及缺少 WARN/ERROR/FATAL 的日志模式扫描；此处只控制自动允许或拒绝。read_attachment 仅读取本任务已上传的文本附件，不执行任何脚本。" />
      </div>
      <StatusBadge tone="neutral" :dot="false">下次运行生效</StatusBadge>
    </div>

    <p class="p-4 text-xs text-secondary m-0" v-if="query.isPending.value" role="status">正在读取策略…</p>
    <div v-else-if="errorText(query.error.value)" class="p-4" role="alert">
      <div :class="noticeBox({ tone: 'danger' })">
        <span>{{ errorText(query.error.value) }}</span>
        <Button variant="outline" @click="query.refetch()">重试</Button>
      </div>
    </div>
    <form v-else-if="form" @submit.prevent="save.mutate()">
      <div class="divide-y divide-border-subtle" role="table" aria-label="工具只读策略列表">
        <div v-for="tool in configurableTools" :key="tool" class="flex items-center justify-between gap-4 px-4 py-2.5 flex-wrap hover:bg-muted/50" role="row">
          <div class="flex flex-col gap-0.5 min-w-[180px]" role="cell">
            <div><code class="font-mono text-xs font-medium text-code">{{ tool }}</code></div>
            <span class="text-xs text-tertiary">{{ toolDescriptions[String(tool)] ?? '受控诊断工具' }}</span>
          </div>
          <div class="inline-flex items-center bg-muted-surface border border-border rounded-md p-0.5 gap-0.5" role="radiogroup" :aria-label="`${String(tool)} 只读策略`">
            <button
              v-for="opt in options"
              :key="opt.value"
              type="button"
              role="radio"
              :aria-checked="form.tools[tool] === opt.value"
              class="border-0 bg-transparent text-secondary text-xs font-medium px-2.5 py-1 rounded cursor-pointer transition-colors whitespace-nowrap hover:not-disabled:text-foreground disabled:opacity-40 disabled:cursor-not-allowed"
              :class="form.tools[tool] === opt.value ? opt.activeClass : ''"
              @click="setPolicy(String(tool), opt.value)"
            >
              {{ opt.label }}
            </button>
          </div>
        </div>
      </div>

      <div class="px-4 py-3 bg-muted/40 border-t border-border-subtle flex flex-wrap items-center justify-end gap-3">
        <div class="flex items-center gap-3 ml-auto">
          <p v-if="errorText(save.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })" class="m-0">{{ errorText(save.error.value) }}</p>
          <p v-else-if="saved" role="status" class="m-0 text-xs text-success font-medium">策略已保存</p>
          <PendingButton :pending="save.isPending.value" reason="正在保存" type="submit">保存工具策略</PendingButton>
        </div>
      </div>
    </form>
  </section>
</template>
