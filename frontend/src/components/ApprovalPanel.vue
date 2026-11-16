<script setup lang="ts">
import { watch } from 'vue'
import { FileSearch } from 'lucide-vue-next'
import { useQuery, useMutation, useQueryClient } from '@tanstack/vue-query'
import { approvals, type Approval } from '../api/approvals'
import Button from './ui/button/Button.vue'
import PendingButton from './PendingButton.vue'
const props = defineProps<{ taskId: string; status: string }>()
const client = useQueryClient()
const query = useQuery({ queryKey: ['approvals', () => props.taskId], queryFn: () => approvals.list(props.taskId),
  refetchInterval: () => ['RUNNING', 'WAITING_APPROVAL'].includes(props.status) ? 2000 : false })
watch(() => props.status, () => { void query.refetch() })
const decision = useMutation({ mutationFn: ({ item, approve }: { item: Approval; approve: boolean }) => approvals.decide(props.taskId, item.id, item.fingerprint, approve),
  onSettled: () => { void query.refetch(); void client.invalidateQueries({ queryKey: ['task', props.taskId] }) } })
const labels = { PENDING: '待人工确认', APPROVED: '已批准，尚未消费授权', REJECTED: '已拒绝', CONSUMED: '一次性授权已消费，不代表执行成功', EXPIRED: '已过期，不可执行', INTERRUPTED: '任务取消、中断或租约失效' }
</script>
<template>
  <section class="bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)] mt-[var(--spacing-section)] [.grid>&]:mt-0" aria-label="任务内审批">
    <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">任务内审批</h2><p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">批准只对当前运行、工具和参数指纹有效。请核对脱敏参数；批准不能突破隔离边界，也不代表操作已成功。</p>
    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="query.isPending.value" role="status">正在读取审批…</p>
    <p v-else-if="query.error.value" role="alert" class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere">{{ query.error.value.message }} <Button variant="outline" @click="query.refetch()">重试</Button></p>
    <div v-else-if="!query.data.value?.length" class="flex min-h-[170px] flex-col items-center justify-center gap-[0.65rem] text-tertiary [background:linear-gradient(180deg,rgba(248,250,252,0.6)_0%,rgba(241,245,249,0.4)_100%)] [border:1px_dashed_var(--color-border)] rounded-[0.675rem] p-[1.5rem_1.25rem] text-center m-[0.4rem_0] [&_svg]:text-[#94a3b8] [&_svg]:[stroke-width:1.6]"><FileSearch aria-hidden="true" /><p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">暂无审批申请。模型不能自行批准操作。</p></div>
    <p v-if="decision.error.value" role="alert" class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere">{{ decision.error.value.message }}</p>
    <p v-if="query.data.value?.length === 256" class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">仅展示最近 256 条，较早的审计记录仍保存在服务端。</p>
    <article v-for="item in query.data.value ?? []" :key="item.id" class="p-[0.85rem_1rem] m-[0.5rem_0] bg-muted border border-border-subtle rounded-[0.625rem] wrap-anywhere [transition:border-color_0.2s_var(--ease-out-expo),background-color_0.2s_var(--ease-out-expo)] [ol>&]:m-0 [&:hover]:border-border [&_time]:text-secondary [&_time]:text-[length:var(--text-help)] [&_time]:tabular-nums [&_details]:text-secondary [&_details]:text-[length:var(--text-help)] [&_details]:tabular-nums [&_pre]:font-mono [&_pre]:text-[0.78125rem] [&_pre]:leading-[1.55] [&_pre]:whitespace-pre-wrap [&_pre]:wrap-anywhere [&_pre]:bg-[#0f172a] [&_pre]:text-[#e2e8f0] [&_pre]:p-[0.65rem_0.85rem] [&_pre]:rounded-[0.45rem] [&_pre]:[border:1px_solid_#1e293b] [&_pre]:m-[0.45rem_0] [&_pre]:overflow-x-auto">
      <div class="flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0"><h3 class="text-[0.875rem] font-semibold tracking-[-0.01em] leading-[1.4] text-foreground m-[0.85rem_0_0.35rem]">{{ item.tool }}</h3><span class="inline-flex items-center gap-[0.325rem] rounded-full p-[0.15rem_0.55rem] bg-badge-subtle text-badge border border-badge-border text-[0.725rem] font-semibold tracking-[0.01em] whitespace-nowrap leading-[1.35]">{{ labels[item.state] }}</span></div>
      <pre class="font-mono text-[0.78125rem] leading-[1.55] whitespace-pre-wrap wrap-anywhere bg-[#0f172a] text-[#e2e8f0] p-[0.65rem_0.85rem] rounded-[0.45rem] [border:1px_solid_#1e293b] m-[0.45rem_0] overflow-x-auto [&:is(h3,p)]:font-sans [&:is(h3,p)]:bg-transparent [&:is(h3,p)]:text-inherit [&:is(h3,p)]:p-0 [&:is(h3,p)]:border-0 [&:is(h3,p)]:m-[0_0_0.25rem]">{{ item.parameters }}</pre>
      <details class="rounded-[0.45rem] [&_>_summary]:cursor-pointer [&_>_summary]:font-medium [&_>_summary]:text-foreground [&_>_summary]:p-[0.25rem_0] [&_>_summary]:select-none [&_>_summary]:[transition:color_0.18s_var(--ease-out-expo)] [&_>_summary:hover]:text-primary"><summary class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary">查看绑定信息</summary><p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">父运行：{{ item.runId }}</p><p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">参数指纹：{{ item.fingerprint }}</p><p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">申请：{{ item.id }}</p></details>
      <p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">申请时间：{{ item.requestedAt }} · 截止时间：{{ item.expiresAt }}</p>
      <p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">审批人：{{ item.decidedBy ?? '暂无' }} · 决策时间：{{ item.decidedAt ?? '暂无' }}</p>
      <div v-if="item.state === 'PENDING' && ['RUNNING', 'WAITING_APPROVAL'].includes(status)" class="flex flex-wrap items-center gap-[0.6rem] mt-[0.85rem]">
        <PendingButton :pending="decision.isPending.value" reason="正在等待服务端确认审批结果" @click="decision.mutate({ item, approve: true })">批准此操作</PendingButton>
        <Button v-if="!decision.isPending.value" variant="outline" @click="decision.mutate({ item, approve: false })">拒绝此操作</Button>
      </div>
    </article>
  </section>
</template>
