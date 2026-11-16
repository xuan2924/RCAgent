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
  <section class="panel detail" aria-label="模拟修复">
    <h2>人工确认的模拟修复</h2>
    <p class="help">只允许预定义动作：将 mock-orders 场景恢复为后续正常数据输出。风险：历史异常数据仍会到达；动作回执不是恢复结论。没有真实服务命令执行权限。</p>
    <p class="help">前置条件：已发布的 Mock 任务报告、当前源实例与阶段版本匹配、阶段为 POOL_TIMEOUT。回滚：此动作不操作真实资源；若要再次改变模拟场景，须由管理员通过独立源控制流程操作，不自动重放故障。</p>
    <p v-if="catalog.isPending.value" role="status">正在读取模拟动作条件…</p>
    <p v-else-if="catalog.error.value" role="alert" class="error">{{ catalog.error.value.message }}</p>
    <template v-else-if="catalog.data.value">
      <p>{{ catalog.data.value.note }}</p>
      <p v-if="!catalog.data.value.configured" class="notice">模拟控制未配置；部署端设置专用地址与控制凭证后才可使用，页面不回显凭证。</p>
      <p v-else-if="!catalog.data.value.eligible" class="notice">此任务不符合模拟动作条件；不向真实服务开放此操作。</p>
      <p v-if="catalog.data.value.source">源 {{ catalog.data.value.source.epoch }} / 版本 {{ catalog.data.value.source.revision }} · 阶段 {{ catalog.data.value.source.phase }} · 目标 {{ catalog.data.value.target }}</p>
      <p v-if="catalog.data.value.source?.phase === 'NORMAL'" class="notice">源已输出正常模拟阶段，无需重复执行。这不代表观测恢复已验证。</p>
      <p v-if="blocked" role="alert">同一源版本有执行中或不确定动作，请核对下方记录；不会创建重复动作。</p>
      <form @submit.prevent="confirm">
        <label><input v-model="consent" type="checkbox" />我已核对目标、阶段版本和风险，确认仅恢复模拟数据输出</label>
        <PendingButton type="submit" :pending="restore.isPending.value || !consent || !ready" reason="须满足模拟阶段条件并显式确认；执行中或不确定动作不可重放">确认恢复模拟输出</PendingButton>
      </form>
    </template>
    <p v-if="restore.error.value" role="alert" class="error">{{ restore.error.value.message }}。请求可能已持久化，请先刷新记录；相同请求标识不会再次执行。</p>
    <Button variant="outline" @click="catalog.refetch(); actions.refetch()">刷新条件与动作记录</Button>
    <h3>执行记录</h3><p class="help">仅显示最近 50 条。执行状态与后续观测校验分别记录。</p>
    <p v-if="actions.isPending.value" role="status">正在读取执行记录…</p>
    <p v-else-if="actions.error.value" role="alert" class="error">{{ actions.error.value.message }}</p>
    <div v-else-if="!actions.data.value?.length" class="empty"><ShieldCheck aria-hidden="true" /><p>尚无模拟修复动作；不会自动执行报告建议。</p></div>
    <article v-for="action in actions.data.value ?? []" :key="action.id" class="log-record">
      <h4>{{ labels[action.state] }}</h4><p>目标 {{ action.target }} · 确认人 {{ action.actor }} · {{ action.confirmedAt }}</p>
      <p class="help">请求 {{ action.id }} · 报告运行 {{ action.runId }} · 源 {{ action.sourceEpoch }} / {{ action.expectedRevision }}</p>
      <p v-if="action.failure" class="help">原因：{{ action.failure }}</p>
      <details v-if="action.receipt"><summary>原动作回执（不是恢复校验）</summary><pre class="evidence-message">{{ action.receipt }}</pre></details>
    </article>
  </section>
</template>
