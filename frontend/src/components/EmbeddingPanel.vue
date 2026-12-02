<script setup lang="ts">
import { storeToRefs } from 'pinia'
import { useEmbeddingIntent } from '../stores/embedding-intent'
import { computed, ref, watch } from 'vue'
import { useQuery, useMutation, useQueryClient } from '@tanstack/vue-query'
import { BookOpen, RefreshCw } from 'lucide-vue-next'
import { embedding, type EmbeddingUpdate, type EmbeddingConfirmation, type EmbeddingIndexRequest, type IndexResultState } from '../api/embedding'
import { ApiError, errorText } from '../api/client'
import { newRequestId } from '../utils/uuid'
import Button from './ui/button/Button.vue'
import PendingButton from './PendingButton.vue'
import HelpTip from './HelpTip.vue'
import StatusBadge from './StatusBadge.vue'
import {
  noticeBox, emptyState, fieldLabel, fieldInput, checkboxLabel, checkboxInput,
} from './ui/recipes'

const client = useQueryClient(), form = ref<EmbeddingUpdate>(), consent = ref(false)
const query = useQuery({ queryKey: ['embedding'], queryFn: ({ signal }) => embedding.status(signal) })
watch(query.data, value => {
  if (value && (!form.value || value.settings.version !== form.value.version)) {
    const { version, enabled, model, dimensions, minimumScore } = value.settings
    form.value = { version, enabled, model, dimensions, minimumScore, confirmed: false }
    consent.value = false
  }
}, { immediate: true })
watch(() => form.value && [form.value.version, form.value.enabled, form.value.model, form.value.dimensions, form.value.minimumScore],
  () => { if (form.value) form.value.confirmed = false; consent.value = false }, { flush: 'sync' })

const save = useMutation({ mutationFn: (input: EmbeddingUpdate) => embedding.configure(input),
  onSuccess: result => { client.setQueryData(['embedding'], result) } })
function refreshed() { consent.value = false; void client.invalidateQueries({ queryKey: ['embedding'] }) }
const intent = useEmbeddingIntent()
const { pendingRequest } = storeToRefs(intent)
const lookupNotice = ref<string | null>(null)
const index = useMutation({ mutationFn: (input: EmbeddingIndexRequest) => embedding.index(input), retry: false,
  onMutate: () => { lookupNotice.value = null; lookup.reset() },
  onSuccess: (result, input) => { if (result.state !== 'RUNNING' && result.state !== 'PROCESSING') intent.clear(input.requestId) },
  onSettled: refreshed })
const lookup = useMutation({ mutationFn: (requestId: string) => embedding.requestStatus(requestId), retry: false,
  onMutate: () => { lookupNotice.value = null; index.reset(); retry.reset() },
  onSuccess: (result, requestId) => {
    if (result.state !== 'RUNNING' && result.state !== 'PROCESSING') intent.clear(requestId)
  },
  onError: (err, requestId) => {
    if (err instanceof ApiError && err.status === 404) {
      intent.clear(requestId)
      lookupNotice.value = '该请求从未在服务端受理（可能上次因忙碌或校验被拒），未触发新索引'
    }
  },
  onSettled: refreshed })
const retry = useMutation({ mutationFn: (input: EmbeddingConfirmation) => embedding.retry(input), retry: false,
  onMutate: () => { lookupNotice.value = null; return { requestId: pendingRequest.value?.requestId } },
  onSuccess: (_result, _input, context) => { intent.clear(context?.requestId); index.reset(); lookup.reset() }, onSettled: refreshed })

const requiresRecovery = computed(() => query.data.value?.executionState === 'RETRY_REQUIRED'
  || ['RETRY_REQUIRED', 'UNCERTAIN', 'FAILED'].includes((index.data.value ?? lookup.data.value)?.state ?? '')
  || (index.error.value instanceof ApiError && ['EMBEDDING_RETRY_REQUIRED', 'EMBEDDING_GENERATION_FAILED', 'EMBEDDING_INTERRUPTED'].includes(index.error.value.code)))
const canStart = computed(() => !!consent.value && !!query.data.value?.settings.enabled
  && query.data.value.executionState === 'IDLE' && !pendingRequest.value && !requiresRecovery.value
  && !index.isPending.value && !lookup.isPending.value && !retry.isPending.value)

function startIndex() {
  if (!canStart.value || !query.data.value) return
  const input = { version: query.data.value.settings.version, confirmed: true, requestId: newRequestId() }
  pendingRequest.value = { version: input.version, requestId: input.requestId }
  lookup.reset()
  index.mutate(input)
}
function checkPendingRequest() {
  if (!pendingRequest.value || index.isPending.value || lookup.isPending.value || retry.isPending.value) return
  lookup.mutate(pendingRequest.value.requestId)
}
function repeatIndex() {
  if (!pendingRequest.value || index.isPending.value || lookup.isPending.value || retry.isPending.value || requiresRecovery.value) return
  lookup.reset()
  index.mutate({ ...pendingRequest.value, confirmed: true })
}
function recoverIndex() {
  if (!consent.value || !query.data.value || query.data.value.executionState === 'PROCESSING' || index.isPending.value || lookup.isPending.value || retry.isPending.value) return
  retry.mutate({ version: query.data.value.settings.version, confirmed: true })
}
const displayedIndexResult = computed(() => lookup.data.value ?? index.data.value)

const totalEntries = computed(() => {
  const counts = query.data.value?.counts
  return counts ? counts.pending + counts.indexing + counts.ready + counts.failed : 0
})

const states: Record<IndexResultState, string> = {
  READY: '索引已发布',
  STALE: '条目或配置已变化，未发布旧结果',
  NO_PENDING: '无待索引条目',
  RUNNING: '同一请求仍在处理中；重试仅查询进度',
  PROCESSING: '同一请求仍在处理中；重试仅查询进度',
  RETRY_REQUIRED: '结果不确定，需要显式恢复',
  UNCERTAIN: '结果不确定，不会自动重发模型请求，请显式重排',
  FAILED: '请求已失败，请显式重排条目',
}
const executionLabels: Record<string, string> = {
  IDLE: '空闲（可发起新索引请求）',
  PROCESSING: '已有生成请求处理中，不能启动新请求',
  RETRY_REQUIRED: '请求过期或结果不确定，需要显式恢复',
}
const indexReason = computed(() => pendingRequest.value ? '上一请求结果未确认，请先重试同一请求'
  : requiresRecovery.value ? '请先显式恢复失败或过期条目'
  : query.data.value?.executionState !== 'IDLE' ? '当前协调状态非空闲'
  : '需启用配置并勾选确认')
</script>
<template>
  <section class="bg-surface border border-border rounded-lg divide-y divide-border-subtle" aria-label="Embedding配置">
    <div class="px-4 py-3 flex items-center justify-between gap-2 flex-wrap">
      <div class="flex items-center gap-2">
        <h2 class="m-0 text-sm font-semibold text-foreground">语义检索引擎 (Embedding)</h2>
        <HelpTip text="密钥与地址通过 RCAGENT_EMBEDDING_API_KEY 与 RCAGENT_EMBEDDING_BASE_URL 注入；关闭或未就绪条目降级为关键词检索。" />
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
          向量空间已变更，请重新保存配置并重建索引。
        </p>
        <div class="flex items-center gap-3">
          <label :class="checkboxLabel"><input :class="checkboxInput" v-model="form.enabled" type="checkbox" />启用向量检索</label>
        </div>
        <div class="grid grid-cols-1 sm:grid-cols-3 gap-3">
          <label :class="fieldLabel">
            Embedding 模型
            <input :class="[fieldInput, 'font-mono']" v-model="form.model" required maxlength="128" pattern="[a-zA-Z0-9._:/-]+" />
          </label>
          <label :class="fieldLabel">向量维度<input :class="[fieldInput, 'font-mono']" v-model.number="form.dimensions" type="number" min="1" max="2000" step="0.001" required /></label>
          <label :class="fieldLabel">最低余弦相似度<input :class="[fieldInput, 'font-mono']" v-model.number="form.minimumScore" type="number" min="-1" max="1" step="0.001" required /></label>
        </div>
        <div class="flex flex-wrap items-center justify-between gap-2 pt-1">
          <label :class="checkboxLabel"><input :class="checkboxInput" v-model="form.confirmed" type="checkbox" />确认配置并重建现有向量</label>
          <PendingButton type="submit" :pending="save.isPending.value || !form.confirmed" :reason="!form.confirmed ? '请确认配置变更' : '正在保存'">保存 Embedding 配置</PendingButton>
        </div>
        <p v-if="errorText(save.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">{{ errorText(save.error.value) }}</p>
      </form>

      <div class="p-4 space-y-3">
        <div class="flex items-center justify-between gap-2 flex-wrap">
          <div class="flex items-center gap-2">
            <h3 class="m-0 text-xs font-semibold text-foreground">向量生成协调</h3>
            <span class="text-xs text-tertiary">{{ executionLabels[query.data.value.executionState] ?? '未知状态' }}</span>
          </div>
          <Button variant="outline" class="h-7 text-xs" @click="query.refetch()">
            <RefreshCw :size="12" aria-hidden="true" />刷新索引状态
          </Button>
        </div>

        <p v-if="totalEntries > 0" :class="noticeBox({ tone: query.data.value.counts.pending > 0 ? 'info' : 'evidence' })" class="m-0">
          部分索引覆盖：已就绪 {{ query.data.value.counts.ready }} / {{ totalEntries }} 条
          <template v-if="query.data.value.counts.pending > 0">（待索引 {{ query.data.value.counts.pending }} 条自动降级为关键词检索）</template>
        </p>

        <div class="grid grid-cols-2 sm:grid-cols-4 gap-2 text-xs">
          <div class="px-3 py-2 bg-muted border border-border-subtle rounded flex items-center justify-between">
            <span class="text-secondary">待索引</span>
            <strong class="font-mono text-warning">{{ query.data.value.counts.pending }}</strong>
          </div>
          <div class="px-3 py-2 bg-muted border border-border-subtle rounded flex items-center justify-between">
            <span class="text-secondary">处理中</span>
            <strong class="font-mono text-info">{{ query.data.value.counts.indexing }}</strong>
          </div>
          <div class="px-3 py-2 bg-muted border border-border-subtle rounded flex items-center justify-between">
            <span class="text-secondary">就绪</span>
            <strong class="font-mono text-success">{{ query.data.value.counts.ready }}</strong>
          </div>
          <div class="px-3 py-2 bg-muted border border-border-subtle rounded flex items-center justify-between">
            <span class="text-secondary">失败</span>
            <strong class="font-mono text-danger">{{ query.data.value.counts.failed }}</strong>
          </div>
        </div>

        <div v-if="pendingRequest" :class="noticeBox({ tone: 'warning' })" class="flex-col items-start">
          <span>在途请求 {{ pendingRequest.requestId }} 结果未确认（仅查询不触发生成；若上次未受理，重试将按同 ID 发起请求）：</span>
          <div class="flex flex-wrap items-center gap-2">
            <PendingButton variant="outline" :pending="lookup.isPending.value || index.isPending.value || retry.isPending.value" reason="正在查询或执行" @click="checkPendingRequest()">仅查询请求状态</PendingButton>
            <PendingButton variant="outline" :pending="index.isPending.value || lookup.isPending.value || retry.isPending.value || requiresRecovery" reason="等待当前请求或显式恢复" @click="repeatIndex()">重试同一索引请求</PendingButton>
          </div>
        </div>

        <div v-if="totalEntries === 0" :class="emptyState">
          <BookOpen :size="22" aria-hidden="true" />
          <p class="m-0 text-xs">暂无知识条目，请先在「知识库」导入</p>
        </div>

        <div class="flex flex-wrap items-center justify-between gap-2 pt-1">
          <label :class="checkboxLabel"><input :class="checkboxInput" v-model="consent" type="checkbox" />确认向 Embedding 服务发送单条索引或恢复请求</label>
          <div class="flex flex-wrap items-center gap-2">
            <PendingButton variant="outline" :pending="!canStart" :reason="indexReason" @click="startIndex()">建立下一条索引</PendingButton>
            <PendingButton variant="outline" :pending="!consent || query.data.value.executionState === 'PROCESSING' || index.isPending.value || retry.isPending.value" reason="请先勾选确认" @click="recoverIndex()">重排失败或过期条目</PendingButton>
          </div>
        </div>

        <p v-if="errorText(index.error.value) || errorText(retry.error.value) || (errorText(lookup.error.value) && !lookupNotice)" role="alert" :class="noticeBox({ tone: 'danger' })">{{ errorText(index.error.value) || errorText(retry.error.value) || errorText(lookup.error.value) }}</p>
        <p v-else-if="lookupNotice" role="status" :class="noticeBox({ tone: 'info' })">{{ lookupNotice }}</p>
        <p v-else-if="displayedIndexResult" role="status" :class="noticeBox({ tone: ['UNCERTAIN', 'RETRY_REQUIRED', 'FAILED'].includes(displayedIndexResult.state) ? 'warning' : 'info' })">
          {{ states[displayedIndexResult.state as IndexResultState] }}{{ displayedIndexResult.entryId ? ` · ${displayedIndexResult.entryId}` : '' }}
        </p>
      </div>
    </template>
  </section>
</template>
