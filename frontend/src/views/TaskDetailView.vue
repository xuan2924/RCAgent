<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { useQuery, useMutation, useQueryClient } from '@tanstack/vue-query'
import { tasks, statusLabel } from '../api/tasks'
import Button from '../components/ui/button/Button.vue'
import PendingButton from '../components/PendingButton.vue'
import DataReadinessPanel from '../components/DataReadinessPanel.vue'
import AgentRunPanel from '../components/AgentRunPanel.vue'
import ApprovalPanel from '../components/ApprovalPanel.vue'
import RemediationPanel from '../components/RemediationPanel.vue'
import VerificationPanel from '../components/VerificationPanel.vue'
import WorkspacePanel from '../components/WorkspacePanel.vue'
import StatusBadge from '../components/StatusBadge.vue'
const route = useRoute(), id = computed(() => String(route.params.id))
const client = useQueryClient()
const query = useQuery({ queryKey: ['task', id], queryFn: () => tasks.get(id.value), refetchInterval: 3000 })
const cancel = useMutation({ mutationFn: () => tasks.cancel(id.value), onSuccess: async () => {
  await client.invalidateQueries({ queryKey: ['task', id.value] })
  await client.invalidateQueries({ queryKey: ['tasks'] })
}})
</script>
<template>
  <RouterLink to="/tasks" class="back-link">← 返回诊断工作台</RouterLink>
  <header>
    <h1>诊断详情</h1>
    <p class="help">任务状态与报告分别展示，不将未执行任务解释为无异常。</p>
  </header>
  <p v-if="query.isPending.value" role="status">正在读取任务…</p>
  <p v-else-if="query.error.value" role="alert" class="error">{{ query.error.value.message }} <Button variant="outline" @click="query.refetch()">重试</Button></p>
  <div v-else-if="query.data.value" class="bento-grid">
    <section class="panel detail bento-span-12">
      <div class="section-heading">
        <h2>{{ query.data.value.service }}</h2>
        <StatusBadge :status="query.data.value.status" :label="statusLabel(query.data.value.status)" />
      </div>
      <dl>
        <div class="kv-tile"><dt>任务 ID</dt><dd>{{ query.data.value.id }}</dd></div>
        <div class="kv-tile"><dt>现象</dt><dd>{{ query.data.value.symptom }}</dd></div>
        <div class="kv-tile"><dt>故障窗口 (UTC)</dt><dd>{{ query.data.value.start }} 至 {{ query.data.value.end }}</dd></div>
        <div class="kv-tile"><dt>创建人</dt><dd>{{ query.data.value.createdBy }}</dd></div>
      </dl>
      <p v-if="query.data.value.failure" role="alert" class="error">{{ query.data.value.failure }}</p>
      <p v-if="cancel.error.value" role="alert" class="error">{{ cancel.error.value.message }}</p>
      <PendingButton v-if="['QUEUED','RUNNING','WAITING_APPROVAL'].includes(query.data.value.status)" :pending="cancel.isPending.value" reason="正在确认取消结果，请等待" @click="cancel.mutate()">取消任务</PendingButton>
      <div v-if="query.data.value.status === 'QUEUED'" class="notice">此任务尚未执行，目前没有诊断结论或证据报告。</div>
    </section>
    <WorkspacePanel v-if="query.data.value && !query.error.value" :key="`workspace-${query.data.value.id}`" class="bento-span-6" :task-id="query.data.value.id" :status="query.data.value.status" />
    <ApprovalPanel v-if="query.data.value && !query.error.value" :key="`approval-${query.data.value.id}`" class="bento-span-6" :task-id="query.data.value.id" :status="query.data.value.status" />
    <AgentRunPanel v-if="query.data.value && !query.error.value" :key="query.data.value.id" :task-id="query.data.value.id" :status="query.data.value.status" />
    <RemediationPanel v-if="query.data.value?.status === 'COMPLETED' && !query.error.value" :key="`remediation-${query.data.value.id}`" class="bento-span-6" :task-id="query.data.value.id" />
    <VerificationPanel v-if="query.data.value?.status === 'COMPLETED' && !query.error.value" :key="`verification-${query.data.value.id}`" class="bento-span-6" :task-id="query.data.value.id" />
    <DataReadinessPanel v-if="query.data.value && !query.error.value && !query.isPending.value" :key="query.data.value.id" class="bento-span-12" :task-id="query.data.value.id" />
  </div>
</template>
