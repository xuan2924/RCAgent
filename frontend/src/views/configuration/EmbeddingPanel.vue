<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useQuery, useMutation, useQueryClient } from '@tanstack/vue-query'
import { BookOpen, RefreshCw } from 'lucide-vue-next'
import { embedding, type EmbeddingUpdate } from '../../api/embedding'
import { errorText } from '../../api/client'
import Button from '../../components/ui/button/Button.vue'
import PendingButton from '../../components/PendingButton.vue'
import HelpTip from '../../components/HelpTip.vue'
import StatusBadge from '../../components/StatusBadge.vue'
import { formatCompactDateTime } from '../../utils/format'
import {
  noticeBox, emptyState, fieldLabel, fieldInput, checkboxLabel, checkboxInput,
} from '../../components/ui/recipes'

const client = useQueryClient(), form = ref<EmbeddingUpdate>()
const query = useQuery({
  queryKey: ['embedding'],
  queryFn: ({ signal }) => embedding.status(signal),
  // Poll only while an enabled worker still has entries to index.
  refetchInterval: state => {
    const data = state.state.data
    return data?.settings.enabled && data.counts.pending > 0 ? 4000 : false
  },
})
watch(query.data, value => {
  if (value && (!form.value || value.settings.version !== form.value.version)) {
    const { version, enabled, model, dimensions, minimumScore } = value.settings
    form.value = { version, enabled, model, dimensions, minimumScore, confirmed: false }
  }
}, { immediate: true })
watch(() => form.value && [form.value.version, form.value.enabled, form.value.model, form.value.dimensions, form.value.minimumScore],
  () => { if (form.value) form.value.confirmed = false }, { flush: 'sync' })

const save = useMutation({ mutationFn: (input: EmbeddingUpdate) => embedding.configure(input),
  onSuccess: result => { client.setQueryData(['embedding'], result) } })

const counts = computed(() => query.data.value?.counts ?? { total: 0, ready: 0, pending: 0 })
const indexer = computed(() => query.data.value?.indexer ?? {
  running: false, lastErrorCode: null, lastBatchSize: 0, lastPublished: 0, lastFailed: 0, lastRunAt: null,
})
const degradedReason = computed(() => {
  if (!query.data.value?.keyConfigured) return 'Embedding 密钥或地址未配置，检索自动降级为关键词检索。'
  if (!query.data.value.settings.enabled) return '向量检索已关闭，检索仅使用关键词。'
  if (counts.value.pending > 0) return `后台批量索引进行中：已就绪 ${counts.value.ready} / ${counts.value.total} 条，待索引条目在完成前仅按关键词召回。`
  return null
})
</script>
<template>
  <section class="bg-surface border border-border rounded-lg divide-y divide-border-subtle" aria-label="Embedding配置">
    <div class="px-4 py-3 flex items-center justify-between gap-2 flex-wrap">
      <div class="flex items-center gap-2">
        <h2 class="m-0 text-sm font-semibold text-foreground">语义检索引擎 (Embedding)</h2>
        <HelpTip text="密钥与地址通过 RCAGENT_EMBEDDING_API_KEY 与 RCAGENT_EMBEDDING_BASE_URL 注入；保存的知识条目由后台 worker 自动批量重建向量，检索在向量不可用时降级为关键词。" />
      </div>
      <StatusBadge v-if="query.data.value" :status="query.data.value.keyConfigured ? 'READY' : 'QUEUED'">
        独立密钥与地址：{{ query.data.value.keyConfigured ? '已配置' : '未配置' }}
      </StatusBadge>
    </div>

    <p class="p-4 text-xs text-secondary m-0" v-if="query.isPending.value" role="status">正在读取 Embedding 配置…</p>
    <div v-else-if="errorText(query.error.value)" class="p-4" role="alert">
      <div :class="noticeBox({ tone: 'danger' })">
        <span>{{ errorText(query.error.value) }}</span>
        <Button variant="outline" @click="query.refetch()">重试配置读取</Button>
      </div>
    </div>
    <template v-else-if="form && query.data.value">
      <form class="p-4 space-y-3" @submit.prevent="save.mutate({ ...form })">
        <p v-if="form.enabled && !query.data.value.providerMatches" role="alert" :class="noticeBox({ tone: 'danger' })">
          向量空间已变更，请重新保存配置并等待后台自动重建索引。
        </p>
        <div class="flex items-center gap-3">
          <label :class="checkboxLabel"><input :class="checkboxInput" v-model="form.enabled" type="checkbox" />启用向量检索</label>
        </div>
        <div class="grid grid-cols-1 sm:grid-cols-3 gap-3">
          <label :class="fieldLabel">
            Embedding 模型
            <input :class="[fieldInput, 'font-mono']" v-model="form.model" required maxlength="128" pattern="[a-zA-Z0-9._:/-]+" />
          </label>
          <label :class="fieldLabel">
            向量维度
            <input :class="[fieldInput, 'font-mono opacity-70']" v-model.number="form.dimensions" type="number" readonly aria-readonly="true" />
          </label>
          <label :class="fieldLabel">最低余弦相似度<input :class="[fieldInput, 'font-mono']" v-model.number="form.minimumScore" type="number" min="-1" max="1" step="0.001" required /></label>
        </div>
        <div class="flex flex-wrap items-center justify-between gap-2 pt-1">
          <label :class="checkboxLabel"><input :class="checkboxInput" v-model="form.confirmed" type="checkbox" />确认配置变更（变更向量空间会清空旧向量并自动重建）</label>
          <PendingButton type="submit" :pending="save.isPending.value || !form.confirmed" :reason="!form.confirmed ? '请确认配置变更' : '正在保存'">保存 Embedding 配置</PendingButton>
        </div>
        <p v-if="errorText(save.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">{{ errorText(save.error.value) }}</p>
      </form>

      <div class="p-4 space-y-3">
        <div class="flex items-center justify-between gap-2 flex-wrap">
          <div class="flex items-center gap-2">
            <h3 class="m-0 text-xs font-semibold text-foreground">后台批量索引</h3>
            <span class="text-xs text-tertiary">每批最多 64 条，保存知识后自动排队，无需手动逐条触发</span>
          </div>
          <Button variant="outline" class="h-7 text-xs" @click="query.refetch()">
            <RefreshCw :size="12" aria-hidden="true" />刷新索引状态
          </Button>
        </div>

        <p v-if="degradedReason" :class="noticeBox({ tone: query.data.value.settings.enabled && counts.pending > 0 ? 'info' : 'warning' })" class="m-0">
          {{ degradedReason }}
        </p>

        <div class="grid grid-cols-2 sm:grid-cols-4 gap-2 text-xs">
          <div class="px-3 py-2 bg-muted border border-border-subtle rounded flex items-center justify-between">
            <span class="text-secondary">总条目</span>
            <strong class="font-mono text-foreground">{{ counts.total }}</strong>
          </div>
          <div class="px-3 py-2 bg-muted border border-border-subtle rounded flex items-center justify-between">
            <span class="text-secondary">待索引</span>
            <strong class="font-mono text-warning">{{ counts.pending }}</strong>
          </div>
          <div class="px-3 py-2 bg-muted border border-border-subtle rounded flex items-center justify-between">
            <span class="text-secondary">就绪</span>
            <strong class="font-mono text-success">{{ counts.ready }}</strong>
          </div>
          <div class="px-3 py-2 bg-muted border border-border-subtle rounded flex items-center justify-between">
            <span class="text-secondary">最近失败</span>
            <strong class="font-mono text-danger">{{ indexer.lastFailed }}</strong>
          </div>
        </div>

        <p class="m-0 text-xs text-secondary">
          最近批次：{{ indexer.lastBatchSize }} 条 · 成功 {{ indexer.lastPublished }} · 失败 {{ indexer.lastFailed }} · {{ formatCompactDateTime(indexer.lastRunAt) }}
          <template v-if="indexer.running"> · 正在处理</template>
        </p>
        <p v-if="indexer.lastErrorCode" role="status" :class="noticeBox({ tone: 'warning' })" class="m-0">
          最近批次错误 {{ indexer.lastErrorCode }}，后台会按指数退避自动重试；无需手动恢复。
        </p>

        <div v-if="counts.total === 0" :class="emptyState">
          <BookOpen :size="22" aria-hidden="true" />
          <p class="m-0 text-xs">暂无知识条目，请先在「知识库」导入</p>
        </div>
      </div>
    </template>
  </section>
</template>
