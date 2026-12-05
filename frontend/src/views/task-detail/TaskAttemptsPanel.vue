<script setup lang="ts">
import { isKnownTaskStatus, isTaskActive, statusLabel } from '../../api/tasks'
import { computed, watch } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { ShieldCheck } from 'lucide-vue-next'
import { agent } from '../../api/agent'
import { errorText } from '../../api/client'
import Button from '../../components/ui/button/Button.vue'
import { noticeBox } from '../../components/ui/recipes'
import { streamConnected } from '../../composables/run-event-synchronization'

const props = defineProps<{ taskId: string; status?: string }>()
const attempts = useQuery(computed(() => {
  const connected = streamConnected(props.taskId)
  return {
    queryKey: ['attempts', props.taskId],
    queryFn: ({ signal }: { signal: AbortSignal }) => agent.attempts(props.taskId, signal),
    refetchInterval: (q: { state: { data?: { status?: string } } }): number | false => (isTaskActive(props.status ?? q.state.data?.status ?? '') && !connected ? 3000 : false),
  }
}))
watch(() => props.status, () => { void attempts.refetch() })
</script>
<template>
  <section class="border-t border-border-subtle px-4 py-2 bg-muted/60 text-xs text-secondary shrink-0" aria-label="运行保障">
    <p v-if="attempts.isPending.value" class="m-0 text-tertiary" role="status">读取运行状态…</p>
    <div v-else-if="errorText(attempts.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">
      <span>{{ errorText(attempts.error.value) }}</span>
      <Button variant="outline" @click="attempts.refetch()">重试</Button>
    </div>
    <template v-else-if="attempts.data.value">
      <p v-if="!isKnownTaskStatus(attempts.data.value.status)" role="alert" :class="noticeBox({ tone: 'warning' })" class="mb-2">
        {{ statusLabel(attempts.data.value.status) }}
      </p>
      <p v-if="!attempts.data.value.replaySafe || attempts.data.value.status === 'NEEDS_ATTENTION'" role="alert" :class="noticeBox({ tone: 'warning' })" class="mb-2">
        存在不确定副作用，已禁止自动重放，请管理员核对操作记录。
      </p>
      <div class="flex flex-wrap items-center justify-between gap-2">
        <div class="flex flex-wrap items-center gap-2 font-mono tabular-nums text-[11px] text-tertiary">
          <span class="inline-flex items-center gap-1 font-sans font-medium text-secondary">
            <ShieldCheck :size="13" class="text-primary" aria-hidden="true" />
            运行保障
          </span>
          <span class="text-border">|</span>
          <span>执行 {{ attempts.data.value.attempts }}/{{ attempts.data.value.maxAttempts }} 次</span>
          <span v-if="attempts.data.value.retries > 0">· 自动重试 {{ attempts.data.value.retries }} 次</span>
          <span>· 超时 {{ attempts.data.value.attemptTimeoutSeconds }}s</span>
          <span v-if="attempts.data.value.reason" class="text-danger">· {{ attempts.data.value.reason }}</span>
        </div>
      </div>
    </template>
  </section>
</template>
