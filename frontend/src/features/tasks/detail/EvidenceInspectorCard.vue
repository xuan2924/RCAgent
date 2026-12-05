<script setup lang="ts">
import { computed } from 'vue'
import { RouterLink } from 'vue-router'
import { ExternalLink, BookOpen, AlertTriangle, FileSearch, Activity, Workflow, Network } from 'lucide-vue-next'
import type { Evidence } from './api/agent-run'
import { parseEvidenceItem } from '../../evidence/evidence-parser'
import { formatCompactTime, shortId } from '../../../shared/utils/format'
import StatusBadge from '../../../shared/ui/StatusBadge.vue'
import JsonTreeViewer from '../../../shared/ui/JsonTreeViewer.vue'
import { detailsBox, inlineLink, itemCard, noticeBox, summaryTrigger } from '../../../shared/ui/recipes'

const props = defineProps<{
  item: Evidence
  focused?: boolean
  open?: boolean
}>()

const parsed = computed(() => parseEvidenceItem(props.item))

const navLabels: Record<string, string> = {
  '/traces': '调用链',
  '/logs': '日志',
  '/metrics': '指标',
  '/evidence': '证据关联',
}

function navTargetLabel(path: string): string {
  return navLabels[path] ?? '观测台'
}

const statusPill = computed(() => {
  if (parsed.value.kind === 'KNOWLEDGE') {
    return parsed.value.matches.length > 0
      ? { tone: 'success' as const, label: `命中 ${parsed.value.matches.length} 条` }
      : { tone: 'neutral' as const, label: '未命中' }
  }
  return parsed.value.hasObservations
    ? { tone: 'success' as const, label: '有观测' }
    : { tone: 'neutral' as const, label: '无匹配' }
})
</script>
<template>
  <details
    :id="`evidence-${item.id}`"
    :open="open || undefined"
    :class="[itemCard({ highlight: focused }), detailsBox]"
  >
    <summary :class="[summaryTrigger, 'flex items-center justify-between gap-2 flex-wrap text-xs']">
      <div class="flex items-center gap-2 min-w-0">
        <BookOpen v-if="parsed.kind === 'KNOWLEDGE'" :size="13" class="text-primary shrink-0" aria-hidden="true" />
        <FileSearch v-else-if="parsed.kind === 'LOGS'" :size="13" class="text-primary shrink-0" aria-hidden="true" />
        <Activity v-else-if="parsed.kind === 'LIST_METRICS' || parsed.kind === 'QUERY_METRICS'" :size="13" class="text-primary shrink-0" aria-hidden="true" />
        <Workflow v-else-if="parsed.kind === 'SEARCH_TRACES' || parsed.kind === 'GET_TRACE'" :size="13" class="text-primary shrink-0" aria-hidden="true" />
        <Network v-else-if="parsed.kind === 'TOPOLOGY'" :size="13" class="text-primary shrink-0" aria-hidden="true" />
        <span class="font-semibold text-foreground">{{ parsed.sourceLabel }}</span>
        <code class="font-mono text-[10px] text-tertiary bg-muted px-1.5 py-0.5 rounded border border-border-subtle">
          {{ item.source }}
        </code>
        <span class="font-mono text-[11px] text-tertiary">#{{ shortId(item.id) }}</span>
      </div>
      <StatusBadge :tone="statusPill.tone" :dot="false">{{ statusPill.label }}</StatusBadge>
    </summary>

    <div class="mt-2.5 space-y-2.5">
      <RouterLink
        v-if="parsed.navigation"
        :class="inlineLink"
        class="text-xs"
        :to="parsed.navigation"
      >
        <ExternalLink :size="12" aria-hidden="true" />
        <span>前往{{ navTargetLabel(parsed.navigation.path) }}核对</span>
      </RouterLink>

      <div v-if="parsed.scope" class="text-xs text-secondary space-y-1">
        <p v-if="parsed.scope.queryStart">查询范围：{{ parsed.scope.service }} / {{ parsed.scope.instance || '所有实例' }} · {{ parsed.scope.queryStart }} → {{ parsed.scope.queryEnd }}</p>
        <p v-if="parsed.scope.labelKey">标签：{{ parsed.scope.labelKey }}={{ parsed.scope.labelValue }}</p>
        <p v-if="parsed.scope.baselineStart">前置基线窗：{{ parsed.scope.baselineStart }} → {{ parsed.scope.baselineEnd }}</p>
        <p v-if="parsed.scope.sourceTruncated">来源结果已截断</p><p v-if="parsed.scope.viewTruncated">展示内容已截断</p>
        <p v-if="parsed.scope.adoptedFromRunId">采用自运行 {{ parsed.scope.adoptedFromRunId }}，采集运行 {{ parsed.scope.collectedRunId }}</p>
      </div>
      <!-- 1. Knowledge Card -->
      <template v-if="parsed.kind === 'KNOWLEDGE'">
        <div class="p-2.5 rounded-md bg-muted border border-border-subtle space-y-2 text-xs">
          <div class="grid grid-cols-2 gap-2">
            <div>
              <span class="text-[11px] text-tertiary block">检索状态</span>
              <span class="font-medium text-foreground">
                {{ parsed.matches.length ? `命中 ${parsed.matches.length} 条参考` : '未命中历史条目' }}
              </span>
            </div>
            <div>
              <span class="text-[11px] text-tertiary block">检索模式</span>
              <span class="font-medium text-foreground">{{ parsed.modeLabel }}</span>
            </div>
            <div class="col-span-2">
              <span class="text-[11px] text-tertiary block">查询关键词</span>
              <code class="font-mono text-xs text-primary">{{ parsed.query || '-' }}</code>
            </div>
          </div>

          <div v-if="parsed.degradedText" :class="noticeBox({ tone: 'warning' })" class="m-0 flex items-start gap-1.5">
            <AlertTriangle :size="13" class="shrink-0 mt-0.5" aria-hidden="true" />
            <span>降级说明：{{ parsed.degradedText }}</span>
          </div>

          <ul v-if="parsed.matches.length" class="list-none p-0 m-0 space-y-1.5">
            <li v-for="m in parsed.matches" :key="m.id" class="p-2 bg-surface border border-border-subtle rounded space-y-1">
              <div class="flex items-center justify-between gap-2">
                <strong class="text-xs text-foreground">{{ m.title }}</strong>
                <span class="font-mono text-[10px] text-tertiary">v{{ m.version }} · 分值 {{ m.score.toFixed(3) }}</span>
              </div>
              <p class="m-0 text-xs text-secondary line-clamp-3">{{ m.content }}</p>
            </li>
          </ul>
        </div>
      </template>

      <!-- 2. Parsed Logs Card -->
      <template v-else-if="parsed.kind === 'LOGS'">
        <div class="p-2.5 rounded-md bg-muted border border-border-subtle space-y-2 text-xs">
          <div class="flex flex-wrap items-center gap-2 text-[11px] text-secondary font-mono">
            <span>服务 {{ parsed.service }}</span>
            <span v-if="parsed.keyword">· 关键字 "{{ parsed.keyword }}"</span>
            <span>· 返回 {{ parsed.rows.length }} 条</span>
            <span v-if="parsed.truncated" class="text-warning">· 已截断</span>
          </div>
          <div v-if="parsed.rows.length" class="border border-border-subtle rounded bg-surface divide-y divide-border-subtle">
            <div v-for="(row, idx) in parsed.rows.slice(0, 6)" :key="idx" class="px-2.5 py-1.5 space-y-1">
              <div class="flex items-center justify-between gap-2 text-[11px]">
                <div class="flex items-center gap-1.5">
                  <StatusBadge :status="row.entry.severity" :dot="false" />
                  <span class="font-mono text-tertiary tabular-nums">{{ formatCompactTime(row.entry.timestamp) }}</span>
                </div>
                <span v-if="row.entry.traceId" class="font-mono text-[10px] text-primary">Trace {{ shortId(row.entry.traceId) }}</span>
              </div>
              <div class="text-xs text-foreground break-words">{{ row.parsed.displayBody }}</div>
              <div v-if="row.parsed.highlights.length" class="flex flex-wrap gap-1">
                <span
                  v-for="tag in row.parsed.highlights"
                  :key="tag.key"
                  class="px-1.5 py-0 rounded bg-muted text-secondary border border-border-subtle font-mono text-[10px]"
                >
                  {{ tag.key }}={{ tag.value }}
                </span>
              </div>
            </div>
          </div>
          <p v-else class="m-0 text-tertiary">该窗口未命中匹配日志</p>
        </div>
      </template>

      <!-- 3. Discovered Metrics Card -->
      <template v-else-if="parsed.kind === 'LIST_METRICS'">
        <div class="p-2.5 rounded-md bg-muted border border-border-subtle space-y-2 text-xs">
          <div class="text-[11px] text-secondary">
            服务 <code class="font-mono text-foreground">{{ parsed.service }}</code> 已发现 <strong class="font-mono">{{ parsed.metrics.length }}</strong> 个指标
          </div>
          <div v-if="parsed.metrics.length" class="flex flex-wrap gap-1.5">
            <span
              v-for="m in parsed.metrics"
              :key="m.name"
              class="inline-flex items-center gap-1 px-2 py-0.5 rounded bg-surface border border-border-subtle font-mono text-[11px] text-foreground"
            >
              <span>{{ m.name }}</span>
              <span class="text-[10px] text-tertiary">{{ m.kind }}{{ m.unit ? ` · ${m.unit}` : '' }}</span>
            </span>
          </div>
          <p v-else class="m-0 text-tertiary">暂无已入库指标</p>
        </div>
      </template>

      <!-- 4. Metric Series Card -->
      <template v-else-if="parsed.kind === 'QUERY_METRICS'">
        <div class="p-2.5 rounded-md bg-muted border border-border-subtle space-y-1.5 text-xs">
          <div v-if="parsed.series.length" class="space-y-1.5">
            <div v-for="(s, idx) in parsed.series.slice(0, 4)" :key="idx" class="p-2 rounded bg-surface border border-border-subtle flex items-center justify-between gap-2 flex-wrap">
              <div class="font-mono">
                <div class="font-semibold text-foreground">{{ s.identity.name }}</div>
                <div class="text-[11px] text-tertiary">{{ s.identity.instance || 'default' }} · {{ s.identity.kind }} ({{ s.identity.unit || '-' }})</div>
              </div>
              <div class="flex items-center gap-3 font-mono text-[11px] tabular-nums">
                <span>最新 <strong>{{ s.latest ?? '-' }}</strong></span>
                <span>峰值 <strong>{{ s.max ?? '-' }}</strong></span>
                <span class="text-tertiary">{{ s.pointsTruncated ? `${s.pointCount}/${s.totalPoints} 点（已截断）` : `${s.pointCount} 点` }}</span>
              </div>
            </div>
            <p v-if="parsed.sourceTruncated" class="m-0 text-[11px] text-warning">
              底层查询已达点位上限（结果已截断）；最新与峰值仅覆盖已返回的前序样本，不代表完整窗口。
            </p>
            <p v-else-if="parsed.agentViewTruncated" class="m-0 text-[11px] text-tertiary">
              视图已裁剪部分明细；最新与峰值基于本次查询返回的全部样本。
            </p>
          </div>
          <p v-else class="m-0 text-tertiary">该指标暂无采样点</p>
        </div>
      </template>

      <!-- 5. Trace Search Card -->
      <template v-else-if="parsed.kind === 'SEARCH_TRACES'">
        <div class="p-2.5 rounded-md bg-muted border border-border-subtle space-y-1.5 text-xs">
          <div v-if="parsed.traces.length" class="border border-border-subtle rounded bg-surface divide-y divide-border-subtle">
            <div v-for="t in parsed.traces.slice(0, 6)" :key="t.traceId" class="px-2.5 py-1.5 flex items-center justify-between gap-2 font-mono text-[11px]">
              <div class="flex items-center gap-2">
                <span class="size-2 rounded-full" :class="t.status === 'ERROR' ? 'bg-danger' : 'bg-tertiary'" :title="t.statusLabel" aria-hidden="true" />
                <span>{{ shortId(t.traceId, 12) }}</span>
                <span class="text-tertiary">{{ t.matchedSpanCount }} spans · {{ t.statusLabel }}</span>
              </div>
              <span class="font-semibold tabular-nums">{{ t.durationLabel }}</span>
            </div>
          </div>
          <p v-else class="m-0 text-tertiary">未检索到匹配调用链</p>
        </div>
      </template>

      <!-- 6. Trace Detail Card -->
      <template v-else-if="parsed.kind === 'GET_TRACE'">
        <div class="p-2.5 rounded-md bg-muted border border-border-subtle space-y-1.5 text-xs">
          <div class="flex flex-wrap items-center gap-2 font-mono text-[11px]">
            <span class="font-semibold text-foreground">Trace {{ shortId(parsed.traceId, 12) }}</span>
            <span>· {{ parsed.spanCount }} Spans</span>
            <span v-if="parsed.errorCount > 0" class="text-danger font-semibold">· {{ parsed.errorCount }} ERROR</span>
          </div>
          <div v-if="parsed.services.length" class="flex flex-wrap gap-1">
            <span v-for="svc in parsed.services" :key="svc" class="px-1.5 py-0.5 rounded bg-surface border border-border-subtle font-mono text-[10px]">
              {{ svc }}
            </span>
          </div>
        </div>
      </template>

      <!-- 7. Topology Card -->
      <template v-else-if="parsed.kind === 'TOPOLOGY'">
        <div class="p-2.5 rounded-md bg-muted border border-border-subtle space-y-1.5 text-xs">
          <div class="text-[11px] text-secondary">
            发现 <strong class="font-mono">{{ parsed.nodes.length }}</strong> 个服务节点、<strong class="font-mono">{{ parsed.edges.length }}</strong> 条调用边
          </div>
          <div v-if="parsed.edges.length" class="space-y-1 font-mono text-[11px]">
            <div v-for="edge in parsed.edges.slice(0, 6)" :key="`${edge.source}->${edge.target}`" class="px-2 py-1 bg-surface border border-border-subtle rounded flex items-center justify-between">
              <span>{{ edge.source }} → {{ edge.target }}</span>
              <span :class="edge.errorRelations > 0 ? 'text-danger font-semibold' : 'text-secondary'">
                {{ edge.observedRelations }} 次{{ edge.errorRelations ? ` · ERR ${edge.errorRelations}` : '' }}
              </span>
            </div>
          </div>
        </div>
      </template>

      <!-- 8. Generic / Plain Text Fallback -->
      <template v-else>
        <div v-if="parsed.summaryPairs.length" class="border border-border-subtle rounded-md divide-y divide-border-subtle text-xs font-mono bg-muted/40">
          <div v-for="pair in parsed.summaryPairs" :key="pair.key" class="px-2.5 py-1.5 flex items-baseline justify-between gap-2">
            <span class="text-tertiary shrink-0">{{ pair.key }}</span>
            <span class="text-foreground break-all text-right">{{ pair.value }}</span>
          </div>
        </div>
        <p v-else class="m-0 px-3 py-2 rounded-md bg-muted border border-border-subtle font-mono text-xs text-foreground whitespace-pre-wrap break-all">{{ parsed.rawText }}</p>
      </template>

      <!-- Raw Payload Collapsible Area -->
      <details v-if="parsed.rawParsed !== null" :class="detailsBox" class="pt-1">
        <summary :class="summaryTrigger" class="text-[11px] text-tertiary">查看原始工具载荷</summary>
        <div class="mt-1.5">
          <JsonTreeViewer :data="parsed.rawParsed" :raw-fallback="parsed.rawText" :default-expand-depth="2" />
        </div>
      </details>
    </div>
  </details>
</template>
