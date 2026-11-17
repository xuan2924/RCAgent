<script setup lang="ts">
import { storeToRefs } from 'pinia'
import { useEmbeddingIntent } from '../stores/embedding-intent'
import { computed, ref, watch } from 'vue'
import { useQuery, useMutation, useQueryClient } from '@tanstack/vue-query'
import { BookOpen } from 'lucide-vue-next'
import { embedding, type EmbeddingUpdate, type EmbeddingConfirmation, type EmbeddingIndexRequest, type IndexResultState } from '../api/embedding'
import { ApiError } from '../api/client'
import Button from './ui/button/Button.vue'
import PendingButton from './PendingButton.vue'
import HelpTip from './HelpTip.vue'
import StatusBadge from './StatusBadge.vue'
import {
  panelCard, sectionHeader, sectionTitle, subTitle, bodyText, helpText,
  noticeBox, emptyState, formStack, fieldLabel, fieldInput, checkboxLabel, checkboxInput,
} from './ui/recipes'

const client = useQueryClient(), form = ref<EmbeddingUpdate>(), consent = ref(false)
const query = useQuery({ queryKey: ['embedding'], queryFn: embedding.status })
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
const index = useMutation({ mutationFn: (input: EmbeddingIndexRequest) => embedding.index(input), retry: false,
  onSuccess: (result, input) => { if (result.state !== 'RUNNING' && result.state !== 'PROCESSING') intent.clear(input.requestId) },
  // Even a 401/403 on a retry says nothing about the prior accepted request.
  // Only a definitive response or explicit recovery can release its identity.
  onSettled: refreshed })
const retry = useMutation({ mutationFn: (input: EmbeddingConfirmation) => embedding.retry(input), retry: false,
  onMutate: () => ({ requestId: pendingRequest.value?.requestId }),
  onSuccess: (_result, _input, context) => { intent.clear(context?.requestId); index.reset() }, onSettled: refreshed })
const requiresRecovery = computed(() => query.data.value?.executionState === 'RETRY_REQUIRED'
  || ['RETRY_REQUIRED', 'UNCERTAIN', 'FAILED'].includes(index.data.value?.state ?? '')
  || (index.error.value instanceof ApiError && ['EMBEDDING_RETRY_REQUIRED', 'EMBEDDING_GENERATION_FAILED', 'EMBEDDING_INTERRUPTED'].includes(index.error.value.code)))
const canStart = computed(() => !!consent.value && !!query.data.value?.settings.enabled
  && query.data.value.executionState === 'IDLE' && !pendingRequest.value && !requiresRecovery.value
  && !index.isPending.value && !retry.isPending.value)
function startIndex() {
  if (!canStart.value || !query.data.value) return
  const input = { version: query.data.value.settings.version, confirmed: true, requestId: crypto.randomUUID() }
  pendingRequest.value = { version: input.version, requestId: input.requestId }
  index.mutate(input)
}
function repeatIndex() {
  if (!pendingRequest.value || index.isPending.value || retry.isPending.value || requiresRecovery.value) return
  index.mutate({ ...pendingRequest.value, confirmed: true })
}
function recoverIndex() {
  if (!consent.value || !query.data.value || query.data.value.executionState === 'PROCESSING' || index.isPending.value || retry.isPending.value) return
  retry.mutate({ version: query.data.value.settings.version, confirmed: true })
}
const totalEntries = computed(() => {
  const counts = query.data.value?.counts
  return counts ? counts.pending + counts.indexing + counts.ready + counts.failed : 0
})
const states: Record<IndexResultState, string> = {
  READY: '索引已发布',
  STALE: '条目、配置或租约已变化，未发布旧结果',
  NO_PENDING: '没有可领取的待索引条目',
  RUNNING: '同一请求仍在处理中；重试仅查询此请求，不推进下一条',
  PROCESSING: '同一请求仍在处理中；重试仅查询此请求，不推进下一条',
  RETRY_REQUIRED: '结果不确定，需要显式恢复；不会自动重新调用模型',
  UNCERTAIN: '结果不确定，需显式点击“重排失败或过期条目”恢复，不会自动重发模型请求',
  FAILED: '此请求已失败；重新发送同一请求不会再次调用模型，请显式重排',
}
const executionLabels = {
  IDLE: '当前没有在途生成请求',
  PROCESSING: '已有生成请求处理中，不能启动新请求',
  RETRY_REQUIRED: '请求过期或结果不确定，需要显式恢复',
}
const indexReason = computed(() => pendingRequest.value ? '上一请求结果尚未确认，请重试同一索引请求，不会推进下一条'
  : requiresRecovery.value ? '请先显式恢复失败、过期或不确定请求'
  : query.data.value?.executionState !== 'IDLE' ? '生成协调状态尚未空闲，请刷新状态'
  : '须启用已保存配置并确认处理；一次操作完成后需重新确认')
const statCard = 'bg-surface border border-border rounded-[0.675rem] p-[0.85rem_1rem] shadow-subtle flex flex-col gap-1 text-left [transition:all_0.18s_var(--ease-out-expo)]'
const statLabel = 'flex items-center justify-between gap-[0.4rem] text-[0.75rem] font-semibold text-secondary'
const statValue = 'text-[1.5rem] font-bold tracking-[-0.03em] leading-[1.2] text-foreground tabular-nums'
</script>
<template>
  <section :class="panelCard" aria-label="Embedding配置">
    <div :class="sectionHeader">
      <div class="flex items-center gap-2">
        <h2 :class="sectionTitle">语义检索引擎 (Embedding)</h2>
        <HelpTip text="独立于对话模型。关闭时使用关键词检索；启用后使用混合检索（已就绪向量余弦 + 关键词 RRF），不代表诊断置信度或当前观测。" />
      </div>
      <StatusBadge v-if="query.data.value" :status="query.data.value.keyConfigured ? 'READY' : 'QUEUED'">
        独立密钥与地址：{{ query.data.value.keyConfigured ? '已配置' : '未配置' }}
      </StatusBadge>
    </div>

    <p :class="bodyText" v-if="query.isPending.value" role="status">正在读取 Embedding 配置…</p>
    <p v-else-if="query.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">
      {{ query.error.value.message }}
      <Button variant="outline" @click="query.refetch()">重试配置读取</Button>
    </p>
    <template v-else-if="form && query.data.value">
      <p :class="noticeBox({ tone: 'evidence' })">独立密钥及 HTTPS 地址：{{ query.data.value.keyConfigured ? '已配置' : '未配置' }}。部署端设置 RCAGENT_EMBEDDING_API_KEY 与 RCAGENT_EMBEDDING_BASE_URL；页面不保存或回显密钥。</p>
      <p v-if="form.enabled && !query.data.value.providerMatches" role="alert" :class="noticeBox({ tone: 'danger' })">部署的向量空间已变化，请重新确认保存配置并重建索引。</p>

      <form :class="formStack" @submit.prevent="save.mutate({ ...form })">
        <div class="flex flex-row flex-wrap items-end gap-2.5">
          <label :class="checkboxLabel"><input :class="checkboxInput" v-model="form.enabled" type="checkbox" />启用向量检索</label>
        </div>
        <div class="grid grid-cols-[repeat(auto-fit,minmax(170px,1fr))] gap-3 [align-items:start] max-[650px]:grid-cols-[1fr]">
          <label :class="fieldLabel">
            <span class="flex items-center gap-1">
              Embedding 模型
              <HelpTip text="模型必须支持独立 embeddings 接口及指定维度；不要把对话模型名称直接填入。模型修订改变时重新保存并重建。" />
            </span>
            <input :class="fieldInput" v-model="form.model" required maxlength="128" pattern="[a-zA-Z0-9._:/-]+" />
          </label>
          <label :class="fieldLabel">向量维度<input :class="fieldInput" v-model.number="form.dimensions" type="number" min="1" max="2000" required /></label>
          <label :class="fieldLabel">最低余弦相似度<input :class="fieldInput" v-model.number="form.minimumScore" type="number" min="-1" max="1" step="0.01" required /></label>
        </div>
        <p :class="helpText">每次保存（包括关闭或只改阈值）都会使旧向量失效，知识原文保留。存在待索引条目时支持部分向量覆盖：已就绪条目使用混合检索，未就绪条目自动降级为关键词检索。</p>
        <div class="flex flex-row flex-wrap items-end gap-2.5">
          <label :class="checkboxLabel"><input :class="checkboxInput" v-model="form.confirmed" type="checkbox" />我确认此配置，并接受已有知识重新索引</label>
          <div class="inline-flex items-center gap-2 ml-auto h-[34px]">
            <PendingButton type="submit" :pending="save.isPending.value || !form.confirmed" :reason="!form.confirmed ? '请确认配置与重建策略' : '正在保存配置'">保存 Embedding 配置</PendingButton>
          </div>
        </div>
        <p v-if="save.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">{{ save.error.value.message }}</p>
      </form>

      <div class="mt-4 pt-3 border-t border-border-subtle">
        <div :class="sectionHeader">
          <div class="flex items-center gap-2">
            <h3 :class="subTitle">向量生成状态监控</h3>
            <HelpTip text="每次明确生成只处理一条，单请求账本只允许一个在途请求。模型请求受短超时保护；租约过期或结果不确定不会自动重发模型请求，必须显式点击恢复。没有后台自动付费批处理。" />
          </div>
          <Button variant="outline" @click="query.refetch()">刷新索引状态</Button>
        </div>

        <p role="status" class="text-secondary text-sm mb-3">{{ executionLabels[query.data.value.executionState] ?? '生成协调状态未知，请刷新；暂不允许启动新请求' }}</p>
        <p v-if="totalEntries > 0" :class="noticeBox({ tone: query.data.value.counts.pending > 0 ? 'info' : 'evidence' })" class="mb-3">
          索引覆盖：已就绪 {{ query.data.value.counts.ready }} / {{ totalEntries }} 条<template v-if="query.data.value.counts.pending > 0">（部分索引覆盖：待索引 {{ query.data.value.counts.pending }} 条自动降级为关键词检索，不阻断检索）</template>
        </p>
        <div v-if="pendingRequest" :class="noticeBox({ tone: 'warning' })" class="mb-3 flex-col items-start">
          <p :class="bodyText">请求 {{ pendingRequest.requestId }} 仍在处理中或结果尚未确认，重试仅查询此请求，不会推进下一条。</p>
          <PendingButton variant="outline" :pending="index.isPending.value || retry.isPending.value || requiresRecovery" reason="等待当前请求或显式恢复完成" @click="repeatIndex()">重试同一索引请求</PendingButton>
        </div>
        <div class="grid grid-cols-[repeat(auto-fit,minmax(185px,1fr))] gap-[0.85rem] mb-4">
          <div :class="statCard">
            <span :class="statLabel"><span>待索引</span><StatusBadge status="WARN" label="PENDING" /></span>
            <span :class="statValue">待索引 {{ query.data.value.counts.pending }}</span>
          </div>
          <div :class="statCard">
            <span :class="statLabel"><span>处理中</span><StatusBadge status="RUNNING" label="INDEXING" /></span>
            <span :class="statValue">处理中 {{ query.data.value.counts.indexing }}</span>
          </div>
          <div :class="statCard">
            <span :class="statLabel"><span>就绪</span><StatusBadge status="READY" label="READY" /></span>
            <span :class="statValue">就绪 {{ query.data.value.counts.ready }}</span>
          </div>
          <div :class="statCard">
            <span :class="statLabel"><span>失败</span><StatusBadge status="FAILED" label="FAILED" /></span>
            <span :class="statValue">失败 {{ query.data.value.counts.failed }}</span>
          </div>
        </div>

        <div v-if="totalEntries === 0" :class="emptyState">
          <BookOpen :size="28" aria-hidden="true" />
          <p :class="bodyText">暂无知识，无需生成向量。先在「知识库」菜单中显式导入。</p>
        </div>

        <div class="flex flex-row flex-wrap items-end gap-2.5 mt-2">
          <label :class="checkboxLabel"><input :class="checkboxInput" v-model="consent" type="checkbox" />允许将下一条待索引知识发送给独立 Embedding 服务，或显式恢复失败和过期条目</label>
          <div class="flex flex-wrap items-center gap-[0.6rem] m-0">
            <PendingButton variant="outline" :pending="!canStart" :reason="indexReason" @click="startIndex()">建立下一条索引</PendingButton>
            <PendingButton variant="outline" :pending="!consent || query.data.value.executionState === 'PROCESSING' || index.isPending.value || retry.isPending.value" reason="请明确确认恢复；仍在执行的请求不能重排" @click="recoverIndex()">重排失败或过期条目</PendingButton>
          </div>
        </div>
        <p v-if="index.error.value || retry.error.value" role="alert" :class="noticeBox({ tone: 'danger' })" class="mt-2">{{ index.error.value?.message ?? retry.error.value?.message }}</p>
        <p v-else-if="index.data.value" role="status" :class="noticeBox({ tone: index.data.value.state === 'UNCERTAIN' || index.data.value.state === 'RETRY_REQUIRED' || index.data.value.state === 'FAILED' ? 'warning' : 'evidence' })" class="mt-2">{{ states[index.data.value.state] }}{{ index.data.value.entryId ? ` · ${index.data.value.entryId}` : '' }}</p>
      </div>
    </template>
  </section>
</template>
