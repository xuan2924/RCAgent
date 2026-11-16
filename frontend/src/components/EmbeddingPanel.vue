<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useQuery, useMutation, useQueryClient } from '@tanstack/vue-query'
import { BookOpen } from 'lucide-vue-next'
import { embedding, type EmbeddingUpdate, type EmbeddingConfirmation, type EmbeddingIndexRequest } from '../api/embedding'
import { ApiError } from '../api/client'
import Button from './ui/button/Button.vue'
import PendingButton from './PendingButton.vue'
import HelpTip from './HelpTip.vue'
import StatusBadge from './StatusBadge.vue'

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
// This is a client intent, not a second copy of server generation state. Keep the
// immutable payload across uncertain responses, including later configuration edits.
const pendingRequest = ref<EmbeddingIndexRequest>()
const index = useMutation({ mutationFn: (input: EmbeddingIndexRequest) => embedding.index(input), retry: false,
  onSuccess: result => { if (result.state !== 'PROCESSING') pendingRequest.value = undefined },
  onError: error => {
    if (error instanceof ApiError && error.status > 0 && error.status < 500 && error.code !== 'EMBEDDING_BUSY') pendingRequest.value = undefined
  }, onSettled: refreshed })
const retry = useMutation({ mutationFn: (input: EmbeddingConfirmation) => embedding.retry(input), retry: false,
  onSuccess: () => { pendingRequest.value = undefined; index.reset() }, onSettled: refreshed })
const requiresRecovery = computed(() => query.data.value?.executionState === 'RETRY_REQUIRED'
  || ['RETRY_REQUIRED', 'FAILED'].includes(index.data.value?.state ?? '')
  || (index.error.value instanceof ApiError && ['EMBEDDING_RETRY_REQUIRED', 'EMBEDDING_GENERATION_FAILED'].includes(index.error.value.code)))
const canStart = computed(() => !!consent.value && !!query.data.value?.settings.enabled
  && query.data.value.executionState === 'IDLE' && !pendingRequest.value && !requiresRecovery.value
  && !index.isPending.value && !retry.isPending.value)
function startIndex() {
  if (!canStart.value || !query.data.value) return
  const input = { version: query.data.value.settings.version, confirmed: true, requestId: crypto.randomUUID() }
  pendingRequest.value = input
  index.mutate(input)
}
function repeatIndex() {
  if (!pendingRequest.value || index.isPending.value || retry.isPending.value || requiresRecovery.value) return
  index.mutate({ ...pendingRequest.value })
}
function recoverIndex() {
  if (!consent.value || !query.data.value || query.data.value.executionState === 'PROCESSING' || index.isPending.value || retry.isPending.value) return
  retry.mutate({ version: query.data.value.settings.version, confirmed: true })
}
const states = { READY: '索引已发布', STALE: '条目、配置或租约已变化，未发布旧结果', NO_PENDING: '没有可领取的待索引条目', PROCESSING: '同一请求仍在处理中；重试只查询此请求，不推进下一条', RETRY_REQUIRED: '结果不确定，需要显式恢复；不会自动重新调用模型', FAILED: '此请求已失败；重新发送同一请求不会再次调用模型，请显式重排' }
const executionLabels = { IDLE: '当前没有在途生成请求', PROCESSING: '已有生成请求处理中，不能启动新请求', RETRY_REQUIRED: '请求过期或结果不确定，需要显式恢复' }
const indexReason = computed(() => pendingRequest.value ? '上一请求结果尚未确认，请重试同一索引请求，不会推进下一条'
  : requiresRecovery.value ? '请先显式恢复失败或过期请求'
  : query.data.value?.executionState !== 'IDLE' ? '生成协调状态尚未空闲，请刷新状态'
  : '须启用已保存配置并确认处理；一次操作完成后需重新确认')
</script>
<template>
  <section class="bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)] max-w-full" aria-label="Embedding配置">
    <div class="flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0">
      <div class="flex items-center gap-2">
        <h2 class="text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]">语义检索引擎 (Embedding)</h2>
        <HelpTip text="独立于对话模型。关闭时使用关键词检索；启用后使用 pgvector 余弦相似度，不代表诊断置信度或当前观测。" />
      </div>
      <StatusBadge v-if="query.data.value" :status="query.data.value.keyConfigured ? 'READY' : 'QUEUED'">
        独立密钥与地址：{{ query.data.value.keyConfigured ? '已配置' : '未配置' }}
      </StatusBadge>
    </div>

    <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0" v-if="query.isPending.value" role="status">正在读取 Embedding 配置…</p>
    <p v-else-if="query.error.value" role="alert" class="m-[0_0_0.5rem] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere">
      {{ query.error.value.message }}
      <Button variant="outline" @click="query.refetch()">重试配置读取</Button>
    </p>
    <template v-else-if="form && query.data.value">
      <p class="m-[0.5rem_0] [&:last-child]:mb-0 bg-evidence-subtle text-evidence-text p-[0.6rem_0.9rem] [border:1px_solid_var(--color-evidence-border)] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem]">独立密钥及 HTTPS 地址：{{ query.data.value.keyConfigured ? '已配置' : '未配置' }}。部署端设置 RCAGENT_EMBEDDING_API_KEY 与 RCAGENT_EMBEDDING_BASE_URL；页面不保存或回显密钥。</p>
      <p v-if="form.enabled && !query.data.value.providerMatches" role="alert" class="m-[0_0_0.5rem] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere">部署的向量空间已变化，请重新确认保存配置并重建索引。</p>

      <form class="flex flex-col gap-3 flex-[1] [&_>_button]:[align-self:flex-start] [&_>_button]:mt-auto [&_>_span]:[align-self:flex-start] [&_>_span]:mt-auto max-w-full" @submit.prevent="save.mutate({ ...form })">
        <div class="flex flex-row flex-wrap items-end gap-2 flex-[0_1_auto]">
          <label class="flex text-[0.75rem] tracking-[-0.005em] flex-row items-center gap-[0.45rem] font-medium text-secondary cursor-pointer select-none p-[0.3rem_0.6rem] rounded-[0.4375rem] bg-muted border border-border-subtle w-fit [transition:all_0.18s_var(--ease-out-expo)] hover:border-input-border hover:text-foreground hover:bg-muted-surface"><input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary w-[0.9375rem] h-[0.9375rem] m-0 [accent-color:var(--color-primary)] rounded cursor-pointer shrink-[0]" v-model="form.enabled" type="checkbox" />启用向量检索</label>
        </div>
        <div class="grid grid-cols-[repeat(auto-fit,minmax(170px,1fr))] gap-3 [align-items:start] max-[650px]:grid-cols-[1fr]">
          <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary">
            <span class="flex items-center gap-1">
              Embedding 模型
              <HelpTip text="模型必须支持独立 embeddings 接口及指定维度；不要把对话模型名称直接填入。模型修订改变时重新保存并重建。" />
            </span>
            <input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary bg-surface text-foreground border border-input-border rounded-[0.4375rem] p-[0.35rem_0.625rem] text-[0.8125rem] leading-[1.4] min-h-[34px] w-full min-w-0 shadow-control [transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] placeholder:text-placeholder hover:border-placeholder focus:border-primary focus:shadow-focus focus:[outline:none]" v-model="form.model" required maxlength="128" pattern="[a-zA-Z0-9._:/-]+" />
          </label>
          <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary">向量维度<input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary bg-surface text-foreground border border-input-border rounded-[0.4375rem] p-[0.35rem_0.625rem] text-[0.8125rem] leading-[1.4] min-h-[34px] w-full min-w-0 shadow-control [transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] placeholder:text-placeholder hover:border-placeholder focus:border-primary focus:shadow-focus focus:[outline:none]" v-model.number="form.dimensions" type="number" min="1" max="2000" required /></label>
          <label class="flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary">最低余弦相似度<input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary bg-surface text-foreground border border-input-border rounded-[0.4375rem] p-[0.35rem_0.625rem] text-[0.8125rem] leading-[1.4] min-h-[34px] w-full min-w-0 shadow-control [transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] placeholder:text-placeholder hover:border-placeholder focus:border-primary focus:shadow-focus focus:[outline:none]" v-model.number="form.minimumScore" type="number" min="-1" max="1" step="0.01" required /></label>
        </div>
        <p class="m-[0_0_0.65rem] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">每次保存（包括关闭或只改阈值）都会使旧向量失效，知识原文保留。启用期间存在待处理或失败条目时检索明确报错，不静默返回不完整结果。</p>
        <div class="flex flex-row flex-wrap items-end gap-2 flex-[0_1_auto]">
          <label class="flex text-[0.75rem] tracking-[-0.005em] flex-row items-center gap-[0.45rem] font-medium text-secondary cursor-pointer select-none p-[0.3rem_0.6rem] rounded-[0.4375rem] bg-muted border border-border-subtle w-fit [transition:all_0.18s_var(--ease-out-expo)] hover:border-input-border hover:text-foreground hover:bg-muted-surface"><input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary w-[0.9375rem] h-[0.9375rem] m-0 [accent-color:var(--color-primary)] rounded cursor-pointer shrink-[0]" v-model="form.confirmed" type="checkbox" />我确认此配置，并接受已有知识重新索引</label>
          <div class="inline-flex items-center gap-2 ml-auto h-[34px]">
            <PendingButton type="submit" :pending="save.isPending.value || !form.confirmed" :reason="!form.confirmed ? '请确认配置与重建策略' : '正在保存配置'">保存 Embedding 配置</PendingButton>
          </div>
        </div>
        <p v-if="save.error.value" role="alert" class="m-[0_0_0.5rem] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere">{{ save.error.value.message }}</p>
      </form>

      <div class="mt-4 pt-3 border-t border-border-subtle">
        <div class="flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0">
          <div class="flex items-center gap-2">
            <h3 class="text-[0.875rem] font-semibold tracking-[-0.01em] leading-[1.4] text-foreground m-[0.85rem_0_0.35rem]">向量生成状态监控</h3>
            <HelpTip text="每次明确生成只处理一条，部署级生成门禁只允许一个在途请求。模型请求最多 30 秒；60 秒租约过期不自动重放，必须显式恢复。恢复可能仍有旧远端请求执行，不能保证撤销费用；旧结果不能覆盖新结果。没有后台自动付费批处理。" />
          </div>
          <Button variant="outline" @click="query.refetch()">刷新索引状态</Button>
        </div>

        <p role="status" class="text-secondary text-sm mb-3">{{ executionLabels[query.data.value.executionState] ?? '生成协调状态未知，请刷新；暂不允许启动新请求' }}</p>
        <div v-if="pendingRequest" class="rounded-lg border border-warning-border bg-warning-subtle text-warning p-3 mb-3">
          <p>请求 {{ pendingRequest.requestId }} 尚未确认结束。网络或协调服务错误不会生成新请求 ID。</p>
          <PendingButton variant="outline" :pending="index.isPending.value || retry.isPending.value || requiresRecovery" reason="等待当前请求或显式恢复完成" @click="repeatIndex()">重试同一索引请求</PendingButton>
        </div>
        <div class="grid grid-cols-[repeat(auto-fit,minmax(185px,1fr))] gap-[0.85rem] mb-4">
          <div class="bg-surface border border-border rounded-[0.675rem] p-[0.85rem_1rem] shadow-subtle flex flex-col gap-1 text-left [transition:all_0.18s_var(--ease-out-expo)] cursor-pointer [&:hover]:border-input-border [&:hover]:shadow-card [&:hover]:[transform:translateY(-1px)]">
            <span class="flex items-center justify-between gap-[0.4rem] text-[0.75rem] font-semibold text-secondary"><span>待索引</span><StatusBadge status="WARN" label="PENDING" /></span>
            <span class="text-[1.5rem] font-bold tracking-[-0.03em] leading-[1.2] text-foreground tabular-nums">待索引 {{ query.data.value.counts.pending }}</span>
          </div>
          <div class="bg-surface border border-border rounded-[0.675rem] p-[0.85rem_1rem] shadow-subtle flex flex-col gap-1 text-left [transition:all_0.18s_var(--ease-out-expo)] cursor-pointer [&:hover]:border-input-border [&:hover]:shadow-card [&:hover]:[transform:translateY(-1px)]">
            <span class="flex items-center justify-between gap-[0.4rem] text-[0.75rem] font-semibold text-secondary"><span>处理中</span><StatusBadge status="RUNNING" label="INDEXING" /></span>
            <span class="text-[1.5rem] font-bold tracking-[-0.03em] leading-[1.2] text-foreground tabular-nums">处理中 {{ query.data.value.counts.indexing }}</span>
          </div>
          <div class="bg-surface border border-border rounded-[0.675rem] p-[0.85rem_1rem] shadow-subtle flex flex-col gap-1 text-left [transition:all_0.18s_var(--ease-out-expo)] cursor-pointer [&:hover]:border-input-border [&:hover]:shadow-card [&:hover]:[transform:translateY(-1px)]">
            <span class="flex items-center justify-between gap-[0.4rem] text-[0.75rem] font-semibold text-secondary"><span>就绪</span><StatusBadge status="READY" label="READY" /></span>
            <span class="text-[1.5rem] font-bold tracking-[-0.03em] leading-[1.2] text-foreground tabular-nums">就绪 {{ query.data.value.counts.ready }}</span>
          </div>
          <div class="bg-surface border border-border rounded-[0.675rem] p-[0.85rem_1rem] shadow-subtle flex flex-col gap-1 text-left [transition:all_0.18s_var(--ease-out-expo)] cursor-pointer [&:hover]:border-input-border [&:hover]:shadow-card [&:hover]:[transform:translateY(-1px)]">
            <span class="flex items-center justify-between gap-[0.4rem] text-[0.75rem] font-semibold text-secondary"><span>失败</span><StatusBadge status="FAILED" label="FAILED" /></span>
            <span class="text-[1.5rem] font-bold tracking-[-0.03em] leading-[1.2] text-foreground tabular-nums">失败 {{ query.data.value.counts.failed }}</span>
          </div>
        </div>

        <div v-if="Object.values(query.data.value.counts).every(n => n === 0)" class="flex min-h-[170px] flex-col items-center justify-center gap-[0.65rem] text-tertiary bg-linear-to-b from-muted/60 to-muted-surface/40 [border:1px_dashed_var(--color-border)] rounded-[0.675rem] p-[1.5rem_1.25rem] text-center m-[0.4rem_0] [&_svg]:text-placeholder [&_svg]:[stroke-width:1.6]">
          <BookOpen :size="28" aria-hidden="true" />
          <p class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0">暂无知识，无需生成向量。先在「知识库」菜单中显式导入。</p>
        </div>

        <div class="flex flex-row flex-wrap items-end gap-2 flex-[0_1_auto] mt-2">
          <label class="flex text-[0.75rem] tracking-[-0.005em] flex-row items-center gap-[0.45rem] font-medium text-secondary cursor-pointer select-none p-[0.3rem_0.6rem] rounded-[0.4375rem] bg-muted border border-border-subtle w-fit [transition:all_0.18s_var(--ease-out-expo)] hover:border-input-border hover:text-foreground hover:bg-muted-surface"><input class="[&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary w-[0.9375rem] h-[0.9375rem] m-0 [accent-color:var(--color-primary)] rounded cursor-pointer shrink-[0]" v-model="consent" type="checkbox" />允许将下一条待索引知识发送给独立 Embedding 服务，或显式恢复失败和过期条目</label>
          <div class="flex flex-wrap items-center gap-[0.6rem] m-0">
            <PendingButton variant="outline" :pending="!canStart" :reason="indexReason" @click="startIndex()">建立下一条索引</PendingButton>
            <PendingButton variant="outline" :pending="!consent || query.data.value.executionState === 'PROCESSING' || index.isPending.value || retry.isPending.value" reason="请明确确认恢复；仍在执行的请求不能重排" @click="recoverIndex()">重排失败或过期条目</PendingButton>
          </div>
        </div>
        <p v-if="index.error.value || retry.error.value" role="alert" class="m-[0_0_0.5rem] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere mt-2">{{ index.error.value?.message ?? retry.error.value?.message }}</p>
        <p v-else-if="index.data.value" role="status" class="m-[0.5rem_0] [&:last-child]:mb-0 bg-evidence-subtle text-evidence-text p-[0.6rem_0.9rem] [border:1px_solid_var(--color-evidence-border)] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem] mt-2">{{ states[index.data.value.state] }}{{ index.data.value.entryId ? ` · ${index.data.value.entryId}` : '' }}</p>
      </div>
    </template>
  </section>
</template>
