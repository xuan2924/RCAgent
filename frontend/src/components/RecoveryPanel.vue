<script setup lang="ts">
import { isKnownTaskStatus, isTaskActive, statusLabel } from '../api/tasks'
import { watch } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { agent } from '../api/agent'
import Button from './ui/button/Button.vue'
import { panelCard, noticeBox, sectionTitle, bodyText, helpText } from './ui/recipes'

const props = defineProps<{ taskId: string; status?: string }>()
const recovery = useQuery({
  queryKey: ['recovery', () => props.taskId],
  queryFn: () => agent.recovery(props.taskId),
  refetchInterval: (q): number | false => (isTaskActive(props.status ?? q.state.data?.status ?? '') ? 3000 : false),
})
watch(() => props.status, () => { void recovery.refetch() })
const emit = defineEmits<{ evidence: [run: string] }>()
</script>
<template>
  <section :class="panelCard" aria-label="安全检查点恢复">
    <h2 :class="sectionTitle">安全检查点恢复</h2>
    <p :class="helpText">中断后仅采用最近至多 64 条已完成的只读查询证据，重新开始分析阶段。不恢复旧审批、模型对话或待执行命令。</p>
    <p :class="bodyText" v-if="recovery.isPending.value" role="status">正在读取恢复记录…</p>
    <p v-else-if="recovery.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">{{ recovery.error.value.message }} <Button variant="outline" @click="recovery.refetch()">重试</Button></p>
    <template v-else-if="recovery.data.value">
      <p v-if="!isKnownTaskStatus(recovery.data.value.status)" role="alert" :class="noticeBox({ tone: 'warning' })">{{ statusLabel(recovery.data.value.status) }}；仅展示历史记录，不授权执行或恢复。</p>
      <p :class="bodyText">已执行 {{ recovery.data.value.attempts }} 次，上限 {{ recovery.data.value.maxAttempts }} 次；恢复 {{ recovery.data.value.recoveries }} 次。每次最长 {{ recovery.data.value.attemptTimeoutSeconds }} 秒。</p>
      <p v-if="!recovery.data.value.replaySafe || recovery.data.value.status === 'NEEDS_ATTENTION'" role="alert" :class="noticeBox({ tone: 'evidence' })">副作用结果不确定，需管理员核对；不会自动重放，也不能通过恢复绕过确认。</p>
      <p v-if="recovery.data.value.reason" :class="helpText">中断或终止原因：{{ recovery.data.value.reason }}</p>
      <template v-if="recovery.data.value.adoptedCheckpoint">
        <p :class="bodyText">已采用检查点：{{ recovery.data.value.adoptedCheckpoint }}。当前运行保存了重新编号的证据，来源与原查询窗口不变。</p>
        <Button variant="outline" @click="emit('evidence', recovery.data.value.adoptedCheckpoint)">查看检查点原始证据</Button>
      </template>
      <p :class="bodyText" v-else-if="recovery.data.value.sourceRun">待采用安全查询检查点：{{ recovery.data.value.sourceRun }}；尚未确认恢复完成。</p>
      <p v-else :class="helpText">尚无已采用的安全查询检查点；首次执行或证据保存前中断会重新进入分析。取消、审批中断与次数耗尽不会自动恢复。</p>
    </template>
  </section>
</template>
