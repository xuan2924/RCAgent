<script setup lang="ts">
import { computed } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { RefreshCw } from 'lucide-vue-next'
import { remediation, type RecoveryVerification, type RecoveryVerdict } from '../api/remediation'
import Button from './ui/button/Button.vue'
import StatusBadge from './StatusBadge.vue'
import {
  bodyText, codeBlock, detailsBox, emptyState, itemCard, noticeBox,
  sectionHeader, subTitle, summaryTrigger,
} from './ui/recipes'
import { formatCompactDateTime, formatCompactWindow } from '../utils/format'

const props = withDefaults(defineProps<{ taskId: string; requestId: string; enabled?: boolean }>(), {
  enabled: true,
})

const history = useQuery(computed(() => ({
  queryKey: ['recovery-verifications', props.taskId, props.requestId],
  queryFn: () => remediation.verifications(props.taskId, props.requestId),
  enabled: props.enabled,
  refetchInterval: (query: { state: { data?: RecoveryVerification[] } }): number | false => {
    const versions = query.state.data ?? []
    return versions[versions.length - 1]?.verdict === 'SIMULATED_RECOVERED' ? false : 5000
  },
})))

const versions = computed(() => history.data.value ?? [])
const labels: Record<RecoveryVerdict, string> = {
  SIMULATED_RECOVERED: '模拟恢复',
  NOT_RECOVERED: '未恢复',
  INSUFFICIENT_DATA: '数据不足',
}
const tones: Record<RecoveryVerdict, 'success' | 'danger' | 'warning'> = {
  SIMULATED_RECOVERED: 'success',
  NOT_RECOVERED: 'danger',
  INSUFFICIENT_DATA: 'warning',
}
function label(verdict?: string) {
  return labels[(verdict ?? '') as RecoveryVerdict] ?? '未知结论'
}
function tone(verdict?: string): 'success' | 'danger' | 'warning' | 'neutral' {
  return tones[(verdict ?? '') as RecoveryVerdict] ?? 'neutral'
}
</script>

<template>
  <section class="mt-2 pt-2 border-t border-border-subtle" aria-label="恢复校验时间线">
    <div :class="sectionHeader" class="mb-1">
      <h4 :class="subTitle" class="mt-0 mb-0">恢复校验时间线</h4>
      <Button variant="outline" @click="history.refetch()">
        <RefreshCw :size="13" aria-hidden="true" />刷新
      </Button>
    </div>
    <p :class="bodyText" class="text-tertiary">
      回执只代表动作被接收。以下版本来自下发后的独立观察窗口，按声明式规则重查真实 ClickHouse 指标；回执本身不构成恢复证据。
    </p>

    <p v-if="history.isPending.value" class="m-0 text-xs text-tertiary" role="status">读取校验历史…</p>
    <div v-else-if="history.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">
      <span>{{ history.error.value.message }}</span>
      <Button variant="outline" @click="history.refetch()">重试</Button>
    </div>
    <div v-else-if="!versions.length" :class="emptyState">
      <p class="m-0 text-xs">暂无恢复校验记录，等待下发后的首次重查</p>
    </div>

    <ol v-else class="list-none p-0 m-0 flex flex-col gap-2">
      <li v-for="version in versions" :key="version.version ?? 0" :class="itemCard()">
        <div class="flex items-center justify-between gap-2 flex-wrap">
          <div class="flex items-center gap-2">
            <span class="text-xs font-semibold text-foreground">第 {{ version.version ?? '-' }} 次校验</span>
            <StatusBadge :tone="tone(version.verdict)" :dot="false">
              {{ label(version.verdict) }} · {{ version.verdict || '-' }}
            </StatusBadge>
          </div>
          <span class="text-[11px] font-mono text-tertiary">{{ formatCompactDateTime(version.checkedAt) }}</span>
        </div>
        <p class="m-0 mt-1 text-[11px] font-mono text-tertiary">
          规则集 {{ version.ruleKey || '-' }} · 观察窗口 {{ formatCompactWindow(version.windowStart, version.windowEnd) }}
        </p>
        <p v-if="version.reason" class="m-0 mt-1 text-xs font-mono text-secondary">原因 {{ version.reason }}</p>
        <details :class="detailsBox" class="mt-1">
          <summary :class="summaryTrigger" class="text-xs">观测明细</summary>
          <pre :class="codeBlock">{{ JSON.stringify(version.observations ?? {}, null, 2) }}</pre>
        </details>
      </li>
    </ol>
  </section>
</template>
