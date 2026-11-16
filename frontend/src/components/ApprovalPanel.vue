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
  <section class="panel log-results" aria-label="任务内审批">
    <h2>任务内审批</h2><p class="help">批准只对当前运行、工具和参数指纹有效。请核对脱敏参数；批准不能突破隔离边界，也不代表操作已成功。</p>
    <p v-if="query.isPending.value" role="status">正在读取审批…</p>
    <p v-else-if="query.error.value" role="alert" class="error">{{ query.error.value.message }} <Button variant="outline" @click="query.refetch()">重试</Button></p>
    <div v-else-if="!query.data.value?.length" class="empty"><FileSearch aria-hidden="true" /><p>暂无审批申请。模型不能自行批准操作。</p></div>
    <p v-if="decision.error.value" role="alert" class="error">{{ decision.error.value.message }}</p>
    <p v-if="query.data.value?.length === 256" class="help">仅展示最近 256 条，较早的审计记录仍保存在服务端。</p>
    <article v-for="item in query.data.value ?? []" :key="item.id" class="log-record">
      <div class="section-heading"><h3>{{ item.tool }}</h3><span class="badge">{{ labels[item.state] }}</span></div>
      <pre class="evidence-message">{{ item.parameters }}</pre>
      <details><summary>查看绑定信息</summary><p>父运行：{{ item.runId }}</p><p>参数指纹：{{ item.fingerprint }}</p><p>申请：{{ item.id }}</p></details>
      <p class="help">申请时间：{{ item.requestedAt }} · 截止时间：{{ item.expiresAt }}</p>
      <p class="help">审批人：{{ item.decidedBy ?? '暂无' }} · 决策时间：{{ item.decidedAt ?? '暂无' }}</p>
      <div v-if="item.state === 'PENDING' && ['RUNNING', 'WAITING_APPROVAL'].includes(status)" class="pagination">
        <PendingButton :pending="decision.isPending.value" reason="正在等待服务端确认审批结果" @click="decision.mutate({ item, approve: true })">批准此操作</PendingButton>
        <Button v-if="!decision.isPending.value" variant="outline" @click="decision.mutate({ item, approve: false })">拒绝此操作</Button>
      </div>
    </article>
  </section>
</template>
