<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { agent } from '../api/agent'
import Button from './ui/button/Button.vue'
const props = defineProps<{ taskId: string }>()
const recovery = useQuery({ queryKey: ['recovery', () => props.taskId], queryFn: () => agent.recovery(props.taskId), refetchInterval: 3000 })
const emit = defineEmits<{ evidence: [run: string] }>()
</script>
<template>
  <section class="panel detail" aria-label="安全检查点恢复">
    <h2>安全检查点恢复</h2>
    <p class="help">中断后仅采用最近至多 64 条已完成的只读查询证据，重新开始分析阶段。不恢复旧审批、模型对话或待执行命令。</p>
    <p v-if="recovery.isPending.value" role="status">正在读取恢复记录…</p>
    <p v-else-if="recovery.error.value" role="alert" class="error">{{ recovery.error.value.message }} <Button variant="outline" @click="recovery.refetch()">重试</Button></p>
    <template v-else-if="recovery.data.value">
      <p>已执行 {{ recovery.data.value.attempts }} 次，上限 {{ recovery.data.value.maxAttempts }} 次；恢复 {{ recovery.data.value.recoveries }} 次。每次最长 {{ recovery.data.value.attemptTimeoutSeconds }} 秒。</p>
      <p v-if="!recovery.data.value.replaySafe || recovery.data.value.status === 'NEEDS_ATTENTION'" role="alert" class="notice">副作用结果不确定，需管理员核对；不会自动重放，也不能通过恢复绕过确认。</p>
      <p v-if="recovery.data.value.reason" class="help">中断或终止原因：{{ recovery.data.value.reason }}</p>
      <template v-if="recovery.data.value.adoptedCheckpoint">
        <p>已采用检查点：{{ recovery.data.value.adoptedCheckpoint }}。当前运行保存了重新编号的证据，来源与原查询窗口不变。</p>
        <Button variant="outline" @click="emit('evidence', recovery.data.value.adoptedCheckpoint)">查看检查点原始证据</Button>
      </template>
      <p v-else-if="recovery.data.value.sourceRun">待采用安全查询检查点：{{ recovery.data.value.sourceRun }}；尚未确认恢复完成。</p>
      <p v-else class="help">尚无已采用的安全查询检查点；首次执行或证据保存前中断会重新进入分析。取消、审批中断与次数耗尽不会自动恢复。</p>
    </template>
  </section>
</template>
