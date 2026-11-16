<script setup lang="ts">
import { ref, watch } from 'vue'
import { useMutation, useQueryClient } from '@tanstack/vue-query'
import { knowledge } from '../api/knowledge'
import PendingButton from './PendingButton.vue'
const props = defineProps<{ taskId: string; runId: string }>()
const title = ref(''), confirmed = ref(false), client = useQueryClient()
watch(() => [title.value, props.taskId, props.runId], () => { confirmed.value = false }, { flush: 'sync' })
const save = useMutation({ mutationFn: () => knowledge.report(props.taskId, props.runId, title.value, confirmed.value),
  onSuccess: () => { confirmed.value = false; void client.invalidateQueries({ queryKey: ['knowledge'] }); void client.invalidateQueries({ queryKey: ['embedding'] }) } })
</script>
<template>
  <details class="rounded-[0.625rem] [&_>_summary]:cursor-pointer [&_>_summary]:font-medium [&_>_summary]:text-foreground [&_>_summary]:p-[0.25rem_0] [&_>_summary]:select-none [&_>_summary]:[transition:color_0.18s_var(--ease-out-expo)] [&_>_summary:hover]:text-primary p-[0.85rem_1rem] m-[0.5rem_0] bg-muted border border-border-subtle wrap-anywhere [transition:border-color_0.2s_var(--ease-out-expo),background-color_0.2s_var(--ease-out-expo)] [:is(ol,ul)>&]:m-0 [&:hover]:border-border [&_time]:text-secondary [&_time]:text-[length:var(--text-help)] [&_time]:tabular-nums [&_details]:text-secondary [&_details]:text-[length:var(--text-help)] [&_details]:tabular-nums [&_pre]:font-mono [&_pre]:text-[0.78125rem] [&_pre]:leading-[1.55] [&_pre]:whitespace-pre-wrap [&_pre]:wrap-anywhere [&_pre]:bg-foreground [&_pre]:text-border [&_pre]:p-[0.65rem_0.85rem] [&_pre]:rounded-[0.45rem] [&_pre]:[border:1px_solid_var(--color-code)] [&_pre]:m-[0.45rem_0] [&_pre]:overflow-x-auto"><summary class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary">将此已发布报告显式入库</summary>
    <p class="m-[0_0_0.65rem] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">保存报告不等于写入知识库。请核对结论、来源和敏感信息；服务端绑定当前显示的报告运行，并记录真实管理员。</p>
    <form class="flex flex-col gap-3 flex-[1] [&_>_button]:[align-self:flex-start] [&_>_button]:mt-auto [&_>_span]:[align-self:flex-start] [&_>_span]:mt-auto max-w-full" @submit.prevent="save.mutate()">
      <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary">知识标题<input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary bg-surface text-foreground border border-input-border rounded-[0.4375rem] p-[0.35rem_0.625rem] text-[0.8125rem] leading-[1.4] min-h-[34px] w-full min-w-0 shadow-control [transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] placeholder:text-placeholder hover:border-placeholder focus:border-primary focus:shadow-focus focus:[outline:none]" v-model="title" required maxlength="200" /></label>
      <label class="flex text-[0.75rem] tracking-[-0.005em] flex-row items-center gap-[0.45rem] font-medium text-secondary cursor-pointer select-none p-[0.3rem_0.6rem] rounded-[0.4375rem] bg-muted border border-border-subtle w-fit [transition:all_0.18s_var(--ease-out-expo)] hover:border-input-border hover:text-foreground hover:bg-muted-surface"><input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary w-[0.9375rem] h-[0.9375rem] m-0 [accent-color:var(--color-primary)] rounded cursor-pointer shrink-[0]" v-model="confirmed" type="checkbox" />确认将此报告作为历史知识参考</label>
      <p v-if="save.error.value" role="alert" class="m-[0_0_0.5rem] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere">{{ save.error.value.message }}</p>
      <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="save.isSuccess.value" role="status">报告已入库，可在基础配置页或知识库中管理；不代表根因已被真实环境证实。</p>
      <PendingButton :pending="save.isPending.value || !confirmed" :reason="!confirmed ? '请先核对报告并勾选确认' : '正在确认报告入库'" type="submit">确认报告入库</PendingButton>
    </form>
  </details>
</template>
