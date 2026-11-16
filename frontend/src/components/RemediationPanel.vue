<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useQuery, useMutation, useQueryClient } from '@tanstack/vue-query'
import { ShieldCheck } from 'lucide-vue-next'
import { remediation, type RemediationConfirmation } from '../api/remediation'
import Button from './ui/button/Button.vue'
import PendingButton from './PendingButton.vue'
const props = defineProps<{ taskId: string }>(), client = useQueryClient()
const consent = ref(false), requestId = ref(crypto.randomUUID())
const catalog = useQuery({ queryKey: ['remediation-catalog', computed(() => props.taskId)], queryFn: () => remediation.catalog(props.taskId), retry: false, refetchOnWindowFocus: false })
const actions = useQuery({ queryKey: ['remediation-actions', computed(() => props.taskId)], queryFn: () => remediation.list(props.taskId), refetchInterval: 3000 })
watch(() => [props.taskId, catalog.data.value?.runId, catalog.data.value?.source?.epoch, catalog.data.value?.source?.revision, catalog.data.value?.configured, catalog.data.value?.eligible],
  () => { consent.value = false; requestId.value = crypto.randomUUID() }, { flush: 'sync' })
const blocked = computed(() => actions.data.value?.some(action => action.sourceEpoch === catalog.data.value?.source?.epoch && action.expectedRevision === catalog.data.value?.source?.revision && ['EXECUTING', 'UNCERTAIN'].includes(action.state)))
const ready = computed(() => catalog.data.value?.eligible && catalog.data.value.configured && catalog.data.value.source?.phase === 'POOL_TIMEOUT' && !blocked.value && !actions.error.value && !actions.isPending.value)
const restore = useMutation({ mutationFn: (input: RemediationConfirmation) => remediation.restore(props.taskId, input),
  onSuccess: result => { if (result.state === 'REJECTED') requestId.value = crypto.randomUUID(); void catalog.refetch() },
  onSettled: () => { consent.value = false; void client.invalidateQueries({ queryKey: ['remediation-actions', props.taskId] }) } })
function confirm() {
  const value = catalog.data.value
  if (!value?.runId || !value.source) return
  restore.mutate({ requestId: requestId.value, runId: value.runId, sourceEpoch: value.source.epoch, expectedRevision: value.source.revision, confirmed: consent.value })
}
const labels = { EXECUTING: '模拟动作执行中', APPLIED: '模拟动作已执行（未校验恢复）', REJECTED: '模拟源明确拒绝', UNCERTAIN: '结果不确定，须人工核对，不自动重放' }
</script>
<template>
  <section class="bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)] max-w-full" aria-label="模拟修复">
    <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">人工确认的模拟修复</h2>
    <p class="m-[0_0_0.65rem] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">只允许预定义动作：将 mock-orders 场景恢复为后续正常数据输出。风险：历史异常数据仍会到达；动作回执不是恢复结论。没有真实服务命令执行权限。</p>
    <p class="m-[0_0_0.65rem] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">前置条件：已发布的 Mock 任务报告、当前源实例与阶段版本匹配、阶段为 POOL_TIMEOUT。回滚：此动作不操作真实资源；若要再次改变模拟场景，须由管理员通过独立源控制流程操作，不自动重放故障。</p>
    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="catalog.isPending.value" role="status">正在读取模拟动作条件…</p>
    <p v-else-if="catalog.error.value" role="alert" class="m-[0_0_0.5rem] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere">{{ catalog.error.value.message }}</p>
    <template v-else-if="catalog.data.value">
      <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">{{ catalog.data.value.note }}</p>
      <p v-if="!catalog.data.value.configured" class="m-[0.5rem_0] [&:last-child]:mb-0 bg-evidence-subtle text-evidence-text p-[0.6rem_0.9rem] [border:1px_solid_var(--color-evidence-border)] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem]">模拟控制未配置；部署端设置专用地址与控制凭证后才可使用，页面不回显凭证。</p>
      <p v-else-if="!catalog.data.value.eligible" class="m-[0.5rem_0] [&:last-child]:mb-0 bg-evidence-subtle text-evidence-text p-[0.6rem_0.9rem] [border:1px_solid_var(--color-evidence-border)] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem]">此任务不符合模拟动作条件；不向真实服务开放此操作。</p>
      <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="catalog.data.value.source">源 {{ catalog.data.value.source.epoch }} / 版本 {{ catalog.data.value.source.revision }} · 阶段 {{ catalog.data.value.source.phase }} · 目标 {{ catalog.data.value.target }}</p>
      <p v-if="catalog.data.value.source?.phase === 'NORMAL'" class="m-[0.5rem_0] [&:last-child]:mb-0 bg-evidence-subtle text-evidence-text p-[0.6rem_0.9rem] [border:1px_solid_var(--color-evidence-border)] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem]">源已输出正常模拟阶段，无需重复执行。这不代表观测恢复已验证。</p>
      <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="blocked" role="alert">同一源版本有执行中或不确定动作，请核对下方记录；不会创建重复动作。</p>
      <form class="flex flex-col gap-3 flex-[1] [&_>_button]:[align-self:flex-start] [&_>_button]:mt-auto [&_>_span]:[align-self:flex-start] [&_>_span]:mt-auto" @submit.prevent="confirm">
        <label class="flex text-[0.75rem] tracking-[-0.005em] flex-row items-center gap-[0.45rem] font-medium text-secondary cursor-pointer select-none p-[0.3rem_0.6rem] rounded-[0.4375rem] bg-muted border border-border-subtle w-fit [transition:all_0.18s_var(--ease-out-expo)] hover:border-input-border hover:text-foreground hover:bg-muted-surface"><input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary w-[0.9375rem] h-[0.9375rem] m-0 [accent-color:var(--color-primary)] rounded cursor-pointer shrink-[0]" v-model="consent" type="checkbox" />我已核对目标、阶段版本和风险，确认仅恢复模拟数据输出</label>
        <PendingButton type="submit" :pending="restore.isPending.value || !consent || !ready" reason="须满足模拟阶段条件并显式确认；执行中或不确定动作不可重放">确认恢复模拟输出</PendingButton>
      </form>
    </template>
    <p v-if="restore.error.value" role="alert" class="m-[0_0_0.5rem] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere">{{ restore.error.value.message }}。请求可能已持久化，请先刷新记录；相同请求标识不会再次执行。</p>
    <Button variant="outline" @click="catalog.refetch(); actions.refetch()">刷新条件与动作记录</Button>
    <h3 class="text-[0.875rem] font-semibold tracking-[-0.01em] leading-[1.4] text-foreground m-[0.85rem_0_0.35rem]">执行记录</h3><p class="m-[0_0_0.65rem] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">仅显示最近 50 条。执行状态与后续观测校验分别记录。</p>
    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="actions.isPending.value" role="status">正在读取执行记录…</p>
    <p v-else-if="actions.error.value" role="alert" class="m-[0_0_0.5rem] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere">{{ actions.error.value.message }}</p>
    <div v-else-if="!actions.data.value?.length" class="flex min-h-[170px] flex-col items-center justify-center gap-[0.65rem] text-tertiary bg-linear-to-b from-muted/60 to-muted-surface/40 [border:1px_dashed_var(--color-border)] rounded-[0.675rem] p-[1.5rem_1.25rem] text-center m-[0.4rem_0] [&_svg]:text-placeholder [&_svg]:[stroke-width:1.6]"><ShieldCheck aria-hidden="true" /><p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">尚无模拟修复动作；不会自动执行报告建议。</p></div>
    <article v-for="action in actions.data.value ?? []" :key="action.id" class="p-[0.85rem_1rem] m-[0.5rem_0] bg-muted border border-border-subtle rounded-[0.625rem] wrap-anywhere [transition:border-color_0.2s_var(--ease-out-expo),background-color_0.2s_var(--ease-out-expo)] [:is(ol,ul)>&]:m-0 [&:hover]:border-border [&_time]:text-secondary [&_time]:text-[length:var(--text-help)] [&_time]:tabular-nums [&_details]:text-secondary [&_details]:text-[length:var(--text-help)] [&_details]:tabular-nums [&_pre]:font-mono [&_pre]:text-[0.78125rem] [&_pre]:leading-[1.55] [&_pre]:whitespace-pre-wrap [&_pre]:wrap-anywhere [&_pre]:bg-foreground [&_pre]:text-border [&_pre]:p-[0.65rem_0.85rem] [&_pre]:rounded-[0.45rem] [&_pre]:[border:1px_solid_var(--color-code)] [&_pre]:m-[0.45rem_0] [&_pre]:overflow-x-auto">
      <h4 class="text-[0.8125rem] font-semibold text-foreground m-[0.5rem_0_0.25rem]">{{ labels[action.state] }}</h4><p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">目标 {{ action.target }} · 确认人 {{ action.actor }} · {{ action.confirmedAt }}</p>
      <p class="m-[0_0_0.65rem] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">请求 {{ action.id }} · 报告运行 {{ action.runId }} · 源 {{ action.sourceEpoch }} / {{ action.expectedRevision }}</p>
      <p v-if="action.failure" class="m-[0_0_0.65rem] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">原因：{{ action.failure }}</p>
      <details class="rounded-[0.45rem] [&_>_summary]:cursor-pointer [&_>_summary]:font-medium [&_>_summary]:text-foreground [&_>_summary]:p-[0.25rem_0] [&_>_summary]:select-none [&_>_summary]:[transition:color_0.18s_var(--ease-out-expo)] [&_>_summary:hover]:text-primary" v-if="action.receipt"><summary class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary">原动作回执（不是恢复校验）</summary><pre class="font-mono text-[0.78125rem] leading-[1.55] whitespace-pre-wrap wrap-anywhere bg-foreground text-border p-[0.65rem_0.85rem] rounded-[0.45rem] [border:1px_solid_var(--color-code)] m-[0.45rem_0] overflow-x-auto [&:is(h3,p)]:font-sans [&:is(h3,p)]:bg-transparent [&:is(h3,p)]:text-inherit [&:is(h3,p)]:p-0 [&:is(h3,p)]:border-0 [&:is(h3,p)]:m-[0_0_0.25rem]">{{ action.receipt }}</pre></details>
    </article>
  </section>
</template>
