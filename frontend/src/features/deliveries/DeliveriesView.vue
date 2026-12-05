<script setup lang="ts">
import { computed } from 'vue'
import { useMutation, useQuery, useQueryClient } from '@tanstack/vue-query'
import { RefreshCw, Send } from 'lucide-vue-next'
import { outboundEvents, type OutboundEvent } from './api'
import { errorText } from '../../shared/api/client'
import { useSession, hasRole } from '../session/store'
import Button from '../../shared/ui/button/Button.vue'
import PendingButton from '../../shared/ui/PendingButton.vue'
import {
  bodyText, codeBlock, detailsBox, emptyState, itemCard, kvGrid, kvLabel, kvValue, kvTile,
  noticeBox, summaryTrigger,
} from '../../shared/ui/recipes'
import { formatCompactDateTime, shortId } from '../../shared/utils/format'

const client = useQueryClient()
const session = useSession()
const canRetry = computed(() => hasRole(session.roles, 'OPERATOR'))
const query = useQuery({
  queryKey: ['outbound-dead'],
  queryFn: ({ signal }) => outboundEvents.dead(signal),
  retry: false,
  refetchOnWindowFocus: false,
})
const retry = useMutation({
  mutationFn: (eventId: string) => outboundEvents.retry(eventId),
  onSettled: () => client.invalidateQueries({ queryKey: ['outbound-dead'] }),
})
const events = computed(() => query.data.value ?? [])

function payloadText(event: OutboundEvent) {
  return JSON.stringify(event.payload ?? {}, null, 2)
}
</script>

<template>
  <div class="flex-1 flex flex-col min-h-0">
    <header class="sticky top-0 z-30 min-h-12 px-4 py-2 bg-surface/95 backdrop-blur-md border-b border-border flex items-center justify-between gap-3 flex-wrap shrink-0">
      <div class="min-w-0">
        <h1 class="m-0 text-sm font-semibold tracking-tight text-foreground">出站投递</h1>
        <p class="m-0 mt-0.5 text-[11px] text-tertiary">
          诊断结论发布、审批状态变化与恢复校验结论在业务事务内写入出站事件，由独立投递器按指数退避重试；DEAD 表示重试耗尽，手动重投复用同一 event_id。
        </p>
      </div>
      <Button variant="outline" @click="query.refetch()">
        <RefreshCw :size="13" aria-hidden="true" />刷新
      </Button>
    </header>

    <section class="flex-1 p-4 lg:p-5">
      <div class="max-w-5xl mx-auto flex flex-col gap-3">
        <p v-if="query.isPending.value" :class="bodyText" role="status">正在读取出站事件…</p>
        <div v-else-if="errorText(query.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">
          <span>{{ errorText(query.error.value) }}</span>
          <Button variant="outline" @click="query.refetch()">重试</Button>
        </div>

        <p v-if="retry.data.value" :class="noticeBox({ tone: 'info' })" role="status">
          事件已重新入队，event_id 保持不变：<code class="font-mono">{{ retry.data.value.eventId }}</code>
        </p>
        <p v-if="errorText(retry.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">
          {{ errorText(retry.error.value) }}
        </p>

        <div v-if="!query.isPending.value && !errorText(query.error.value) && !events.length" :class="emptyState">
          <Send :size="24" aria-hidden="true" />
          <p class="m-0 text-xs">暂无 DEAD 出站事件</p>
        </div>

        <ol v-else-if="events.length" class="list-none p-0 m-0 flex flex-col gap-3">
          <li v-for="event in events" :key="event.eventId" :class="itemCard()">
            <div class="flex items-center justify-between gap-2 flex-wrap">
              <div class="flex items-center gap-2 min-w-0">
                <h2 class="m-0 text-xs font-semibold text-foreground">{{ event.eventType ?? '-' }}</h2>
                <span class="text-[11px] font-mono text-tertiary">{{ event.state ?? '-' }}</span>
              </div>
              <code class="font-mono text-[11px] text-tertiary" :title="event.eventId">
                #{{ shortId(event.eventId) }}
              </code>
            </div>

            <div :class="kvGrid">
              <div :class="kvTile">
                <span :class="kvLabel">聚合对象</span>
                <p :class="kvValue">{{ event.aggregateType ?? '-' }} · {{ shortId(event.aggregateId) }}</p>
              </div>
              <div :class="kvTile">
                <span :class="kvLabel">尝试次数</span>
                <p :class="kvValue">{{ event.attempts ?? 0 }}</p>
              </div>
              <div :class="kvTile">
                <span :class="kvLabel">创建时间</span>
                <p :class="kvValue">{{ formatCompactDateTime(event.createdAt ?? '') }}</p>
              </div>
              <div :class="kvTile">
                <span :class="kvLabel">最后错误</span>
                <p :class="kvValue">{{ event.lastError || '-' }}</p>
              </div>
            </div>

            <details :class="detailsBox">
              <summary :class="summaryTrigger" class="text-xs">事件载荷</summary>
              <pre :class="codeBlock">{{ payloadText(event) }}</pre>
            </details>

            <div v-if="canRetry" class="flex items-center justify-end gap-2 mt-2">
              <PendingButton
                :pending="retry.isPending.value"
                reason="正在重新入队"
                @click="retry.mutate(event.eventId ?? '')"
              >
                手动重投
              </PendingButton>
            </div>
          </li>
        </ol>
      </div>
    </section>
  </div>
</template>
