<script setup lang="ts">
import { ref, watch, toRaw } from 'vue'
import { useMutation, useQuery, useQueryClient } from '@tanstack/vue-query'
import { TabsRoot, TabsList, TabsTrigger, TabsContent, DialogRoot, DialogOverlay, DialogContent, DialogTitle, DialogDescription, DialogClose } from 'reka-ui'
import { Bot, ShieldCheck, Cpu, SlidersHorizontal, X } from 'lucide-vue-next'
import { agent, type AgentSettings, type DiagnosticRole } from '../api/agent'
import Button from '../components/ui/button/Button.vue'
import PendingButton from '../components/PendingButton.vue'
import ToolPolicyForm from '../components/ToolPolicyForm.vue'
import EmbeddingPanel from '../components/EmbeddingPanel.vue'
import HelpTip from '../components/HelpTip.vue'
import StatusBadge from '../components/StatusBadge.vue'

const client = useQueryClient(), form = ref<AgentSettings>(), saved = ref(false)
const activeTab = ref('orchestration')
const editingRole = ref<DiagnosticRole | null>(null)
const drawerOpen = ref(false)

const roleLabels: Record<DiagnosticRole, string> = { LOGS: '日志角色', METRICS: '指标角色', TRACES: '链路角色' }
const queryTools = ['query_logs', 'query_metrics', 'search_traces', 'get_trace', 'query_topology', 'search_knowledge', 'grid! grid-cols-[minmax(340px,0.92fr)_minmax(380px,1.08fr)]! gap-[1.15rem]! items-stretch! max-[1100px]:grid-cols-[1fr]!']
const toolIcons: Record<string, string> = {
  query_logs: '🔍',
  query_metrics: '📊',
  search_traces: '🔎',
  get_trace: '🔗',
  query_topology: '🕸️',
  search_knowledge: '📚',
  workspace: '💻',
}

const query = useQuery({ queryKey: ['agent-configuration'], queryFn: agent.configuration })
watch(query.data, value => { if (value && !form.value) form.value = structuredClone(toRaw(value.settings)) }, { immediate: true })
const save = useMutation({
  mutationFn: () => agent.configure(form.value!),
  onMutate: () => { saved.value = false },
  onSuccess: result => { client.setQueryData(['agent-configuration'], result); saved.value = true },
})

function openRoleEditor(name: DiagnosticRole) {
  editingRole.value = name
  drawerOpen.value = true
}

function closeRoleEditor() {
  drawerOpen.value = false
  editingRole.value = null
}

function formatK(chars: number): string {
  return chars >= 1000 ? `${Math.round((chars / 1000) * 10) / 10}k` : String(chars)
}
</script>
<template>
  <header class="m-[0_0_1rem] pb-[0.85rem] [border-bottom:1px_solid_var(--color-border-subtle)] flex items-start justify-between gap-4 flex-wrap">
    <div>
      <h1 class="text-[1.375rem] font-bold tracking-[-0.025em] leading-[1.25] text-foreground m-[0_0_0.25rem]">诊断配置</h1>
      <p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">管理系统级模型参数、Agent 子角色编排、工具安全审批与语义检索引擎。修改仅影响下一次运行。</p>
    </div>
  </header>

  <TabsRoot v-model="activeTab">
    <TabsList class="inline-flex items-center gap-1 bg-muted-surface border border-border rounded-[0.6rem] p-1 mb-4 flex-wrap" aria-label="诊断配置分类">
      <TabsTrigger value="orchestration" class="inline-flex items-center gap-[0.45rem] p-[0.45rem_0.9rem] rounded-[0.45rem] border-0 bg-transparent text-secondary text-[0.8125rem] font-medium cursor-pointer [transition:all_0.18s_var(--ease-out-expo)] [&:hover]:text-foreground [&[data-state=active]]:bg-surface [&[data-state=active]]:text-primary [&[data-state=active]]:font-semibold [&[data-state=active]]:shadow-[0_1px_3px_rgba(15,23,42,0.08)]">
        <Bot :size="15" aria-hidden="true" />模型与 Agent 编排
      </TabsTrigger>
      <TabsTrigger value="security" class="inline-flex items-center gap-[0.45rem] p-[0.45rem_0.9rem] rounded-[0.45rem] border-0 bg-transparent text-secondary text-[0.8125rem] font-medium cursor-pointer [transition:all_0.18s_var(--ease-out-expo)] [&:hover]:text-foreground [&[data-state=active]]:bg-surface [&[data-state=active]]:text-primary [&[data-state=active]]:font-semibold [&[data-state=active]]:shadow-[0_1px_3px_rgba(15,23,42,0.08)]">
        <ShieldCheck :size="15" aria-hidden="true" />安全与工具审批
      </TabsTrigger>
      <TabsTrigger value="embedding" class="inline-flex items-center gap-[0.45rem] p-[0.45rem_0.9rem] rounded-[0.45rem] border-0 bg-transparent text-secondary text-[0.8125rem] font-medium cursor-pointer [transition:all_0.18s_var(--ease-out-expo)] [&:hover]:text-foreground [&[data-state=active]]:bg-surface [&[data-state=active]]:text-primary [&[data-state=active]]:font-semibold [&[data-state=active]]:shadow-[0_1px_3px_rgba(15,23,42,0.08)]">
        <Cpu :size="15" aria-hidden="true" />语义检索引擎
      </TabsTrigger>
    </TabsList>

    <TabsContent value="orchestration">
      <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="query.isPending.value" role="status">正在读取配置…</p>
      <p v-else-if="query.error.value" role="alert" class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere">
        {{ query.error.value.message }}
        <Button variant="outline" @click="query.refetch()">重试</Button>
      </p>
      <form v-else-if="form" class="flex flex-col gap-3 flex-[1] [&_>_button]:[align-self:flex-start] [&_>_button]:mt-auto [&_>_span]:[align-self:flex-start] [&_>_span]:mt-auto bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)] max-w-full" @submit.prevent="save.mutate()">
        <div class="flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0">
          <div class="flex items-center gap-2">
            <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">模型与提示词</h2>
            <HelpTip text="默认 deepseek-chat；模型地址由部署环境管理。追加诊断风格与检查建议，不能改变服务器权限、证据引用或报告格式规则。" />
          </div>
          <StatusBadge :status="query.data.value?.keyConfigured ? 'READY' : 'WARN'">
            模型密钥：{{ query.data.value?.keyConfigured ? '已配置' : '未配置' }}
          </StatusBadge>
        </div>
        <p class="m-[0.5rem_0] leading-[1.5] [&:last-child]:mb-0 bg-evidence-subtle text-[#115e59] p-[0.6rem_0.9rem] [border:1px_solid_#99f6e4] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem]">模型密钥：{{ query.data.value?.keyConfigured ? '已配置' : '未配置' }}。请在服务环境设置 RCAGENT_MODEL_API_KEY；页面不保存或回显密钥。对话模型不代表已具备 Embedding 能力。</p>

        <div class="grid grid-cols-[repeat(auto-fit,minmax(170px,1fr))] gap-3 [align-items:start] max-[650px]:grid-cols-[1fr]">
          <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface">
            模型名称
            <input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]" v-model="form.model" required maxlength="128" pattern="[a-zA-Z0-9._:-]+" />
          </label>
        </div>
        <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface">
          诊断提示词
          <textarea class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary bg-surface text-foreground border border-input-border rounded-[0.4375rem] p-[0.45rem_0.65rem] text-[0.8125rem] leading-[1.5] min-h-[4.5rem] w-full min-w-0 shadow-[0_1px_2px_rgba(15,23,42,0.02)] [transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&::placeholder]:text-[#94a3b8] [&:hover]:border-[#94a3b8] [&:focus]:border-primary [&:focus]:shadow-focus [&:focus]:[outline:none] resize-y" v-model="form.prompt" required maxlength="8000" rows="3" />
        </label>

        <div class="mt-2 pt-3 border-t border-border-subtle">
          <div class="flex items-center gap-2 mb-2">
            <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">运行预算</h2>
            <HelpTip text="达到预算会明确失败，不会静默丢弃证据。字符预算不是精确 token 或费用上限。模型单次请求最多 30 秒、4096 输出 token。" />
          </div>
          <div class="grid grid-cols-[repeat(auto-fit,minmax(170px,1fr))] gap-3 [align-items:start] max-[650px]:grid-cols-[1fr]">
            <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface">最多模型轮次<input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]" v-model.number="form.limits.rounds" type="number" min="1" max="32" required /></label>
            <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface">最多工具调用<input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]" v-model.number="form.limits.toolCalls" type="number" min="1" max="64" required /></label>
            <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface">上下文字符上限<input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]" v-model.number="form.limits.contextCharacters" type="number" min="1000" max="200000" required /></label>
            <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface">单轮响应字符上限<input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]" v-model.number="form.limits.responseCharacters" type="number" min="1000" max="32000" required /></label>
          </div>
        </div>

        <div class="mt-2 pt-3 border-t border-border-subtle">
          <div class="flex items-center gap-2 mb-1">
            <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">预定义子角色</h2>
            <HelpTip text="主 Agent 按需委派，不保证每次启用所有角色。委派深度 1、全局并发 2；同一运行每角色最多一次。子角色共享总预算，并为主 Agent 汇总保留一轮模型调用。" />
          </div>
          <p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">点击角色卡片右上角「编辑」抽屉调整提示词、工具权限与执行限制。</p>

          <div class="grid grid-cols-[repeat(auto-fit,minmax(280px,1fr))] gap-4 m-[0.5rem_0_0.85rem] items-stretch">
            <article v-for="(role, name) in form.roles" :key="name" class="bg-muted border border-border rounded-[0.675rem] p-[0.95rem_1.05rem] flex flex-col gap-[0.6rem] [transition:border-color_0.18s_ease,box-shadow_0.18s_ease] [&:hover]:border-input-border [&:hover]:shadow-subtle" :aria-label="roleLabels[name]">
              <div class="flex items-center justify-between gap-2">
                <div class="flex items-center gap-2">
                  <strong>{{ roleLabels[name] }}</strong>
                  <StatusBadge :status="role.tools.length ? 'READY' : 'QUEUED'">
                    {{ role.tools.length ? '已启用' : '已停用' }}
                  </StatusBadge>
                </div>
                <Button variant="outline" type="button" @click="openRoleEditor(name)">
                  <SlidersHorizontal :size="13" aria-hidden="true" />编辑
                </Button>
              </div>
              <p class="m-0 leading-[1.55] [&:last-child]:mb-0 text-[0.8125rem] text-secondary [display:-webkit-box] [-webkit-line-clamp:2] [-webkit-box-orient:vertical] overflow-hidden" :title="role.prompt">{{ role.prompt }}</p>
              <div class="flex flex-wrap gap-[0.35rem]">
                <template v-if="role.tools.length">
                  <span v-for="tool in role.tools" :key="tool" class="inline-flex items-center gap-1 font-mono text-[0.725rem] font-medium text-[#1e293b] bg-surface border border-border rounded-md p-[0.15rem_0.45rem]">
                    <span aria-hidden="true">{{ toolIcons[tool] ?? '🔧' }}</span>{{ tool }}
                  </span>
                </template>
                <span v-else class="inline-flex items-center gap-[0.325rem] rounded-full p-[0.15rem_0.55rem] bg-neutral-subtle text-neutral border border-badge-border text-[0.725rem] font-semibold tracking-[0.01em] whitespace-nowrap leading-[1.35] border-neutral-border">无查询工具（角色停用）</span>
              </div>
              <div class="mt-auto pt-2 [border-top:1px_dashed_var(--color-border)] text-[0.75rem] text-tertiary tabular-nums">
                最大 {{ role.limits.rounds }} 轮 · {{ role.limits.toolCalls }} 次调用 · {{ formatK(role.limits.contextCharacters) }} 字符上下文 · {{ formatK(role.limits.responseCharacters) }} 响应
              </div>
            </article>
          </div>
        </div>

        <DialogRoot v-model:open="drawerOpen">
          <DialogOverlay class="fixed inset-0 z-[40] [background:rgba(15,23,42,0.35)] [backdrop-filter:blur(2px)]" />
          <DialogContent v-if="editingRole && form.roles[editingRole]" class="fixed top-0 right-0 bottom-0 z-[50] w-[min(520px,94vw)] bg-surface [border-left:1px_solid_var(--color-border)] shadow-[-8px_0_32px_rgba(15,23,42,0.12)] p-6 overflow-y-auto flex flex-col gap-4">
            <div class="flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0">
              <DialogTitle as="h3" class="m-0 text-base font-semibold">
                编辑{{ roleLabels[editingRole] }}
              </DialogTitle>
              <DialogClose as-child>
                <Button variant="outline" type="button" aria-label="关闭角色编辑" @click="closeRoleEditor">
                  <X :size="14" aria-hidden="true" />完成
                </Button>
              </DialogClose>
            </div>
            <DialogDescription class="[header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] leading-[1.55] m-[0_0_0.65rem] max-w-[82ch] max-[650px]:[aside>&]:hidden m-0">
              权限只能在父任务允许范围内缩小；不允许递归委派。取消全部查询工具可停用此角色。实际限制取角色与父限制的较小值。
            </DialogDescription>
            <fieldset class="border border-border rounded-[0.675rem] p-[0.95rem_1.05rem] m-0 bg-muted flex flex-col gap-[0.65rem] max-w-full">
              <legend class="text-[0.78125rem] font-semibold text-foreground p-[0.15rem_0.6rem] bg-surface border border-border rounded-full shadow-subtle">{{ roleLabels[editingRole] }}</legend>
              <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface">
                角色提示词
                <textarea class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary bg-surface text-foreground border border-input-border rounded-[0.4375rem] p-[0.45rem_0.65rem] text-[0.8125rem] leading-[1.5] min-h-[4.5rem] w-full min-w-0 shadow-[0_1px_2px_rgba(15,23,42,0.02)] [transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&::placeholder]:text-[#94a3b8] [&:hover]:border-[#94a3b8] [&:focus]:border-primary [&:focus]:shadow-focus [&:focus]:[outline:none] resize-y" v-model="form.roles[editingRole].prompt" required maxlength="4000" rows="4" />
              </label>
              <div>
                <span class="text-xs font-semibold text-secondary block mb-1.5">授权查询工具</span>
                <div class="flex flex-wrap gap-2">
                  <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface" v-for="tool in queryTools" :key="tool">
                    <input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]" v-model="form.roles[editingRole].tools" type="checkbox" :value="tool" />
                    {{ toolIcons[tool] ?? '🔧' }} {{ tool }}
                  </label>
                </div>
              </div>
              <div class="grid grid-cols-[repeat(auto-fit,minmax(170px,1fr))] gap-3 [align-items:start] max-[650px]:grid-cols-[1fr]">
                <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface">角色最多轮次<input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]" v-model.number="form.roles[editingRole].limits.rounds" type="number" min="1" max="32" required /></label>
                <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface">角色最多工具调用<input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]" v-model.number="form.roles[editingRole].limits.toolCalls" type="number" min="1" max="64" required /></label>
                <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface">角色上下文字符<input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]" v-model.number="form.roles[editingRole].limits.contextCharacters" type="number" min="1000" max="200000" required /></label>
                <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary [&:has(>_input[type=checkbox])]:flex-row [&:has(>_input[type=checkbox])]:items-center [&:has(>_input[type=checkbox])]:gap-[0.45rem] [&:has(>_input[type=checkbox])]:font-medium [&:has(>_input[type=checkbox])]:text-secondary [&:has(>_input[type=checkbox])]:cursor-pointer [&:has(>_input[type=checkbox])]:select-none [&:has(>_input[type=checkbox])]:p-[0.3rem_0.6rem] [&:has(>_input[type=checkbox])]:rounded-[0.4375rem] [&:has(>_input[type=checkbox])]:bg-muted [&:has(>_input[type=checkbox])]:border [&:has(>_input[type=checkbox])]:border-border-subtle [&:has(>_input[type=checkbox])]:w-fit [&:has(>_input[type=checkbox])]:[transition:all_0.18s_var(--ease-out-expo)] [&:has(>_input[type=checkbox]):hover]:border-input-border [&:has(>_input[type=checkbox]):hover]:text-foreground [&:has(>_input[type=checkbox]):hover]:bg-muted-surface">角色响应字符<input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary [&:not([type=checkbox])]:bg-surface [&:not([type=checkbox])]:text-foreground [&:not([type=checkbox])]:border [&:not([type=checkbox])]:border-input-border [&:not([type=checkbox])]:rounded-[0.4375rem] [&:not([type=checkbox])]:p-[0.35rem_0.625rem] [&:not([type=checkbox])]:text-[0.8125rem] [&:not([type=checkbox])]:leading-[1.4] [&:not([type=checkbox])]:min-h-[34px] [&:not([type=checkbox])]:w-full [&:not([type=checkbox])]:min-w-0 [&:not([type=checkbox])]:shadow-[0_1px_2px_rgba(15,23,42,0.02)] [&:not([type=checkbox])]:[transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] [&:not([type=checkbox])::placeholder]:text-[#94a3b8] [&:not([type=checkbox]):hover]:border-[#94a3b8] [&:not([type=checkbox]):focus]:border-primary [&:not([type=checkbox]):focus]:shadow-focus [&:not([type=checkbox]):focus]:[outline:none] [&[type=checkbox]]:w-[0.9375rem] [&[type=checkbox]]:h-[0.9375rem] [&[type=checkbox]]:m-0 [&[type=checkbox]]:[accent-color:var(--color-primary)] [&[type=checkbox]]:rounded [&[type=checkbox]]:cursor-pointer [&[type=checkbox]]:shrink-[0]" v-model.number="form.roles[editingRole].limits.responseCharacters" type="number" min="1000" max="32000" required /></label>
              </div>
            </fieldset>
          </DialogContent>
        </DialogRoot>

        <p v-if="save.error.value" class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere" role="alert">{{ save.error.value.message }}</p>
        <p v-if="saved" role="status" class="m-[0.5rem_0] leading-[1.5] [&:last-child]:mb-0 bg-evidence-subtle text-[#115e59] p-[0.6rem_0.9rem] [border:1px_solid_#99f6e4] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem]">配置已保存，下次运行生效。</p>
        <PendingButton :pending="save.isPending.value" reason="正在保存配置" type="submit">保存配置</PendingButton>
      </form>
    </TabsContent>

    <TabsContent value="security">
      <ToolPolicyForm />
    </TabsContent>

    <TabsContent value="embedding">
      <EmbeddingPanel />
    </TabsContent>
  </TabsRoot>
</template>
