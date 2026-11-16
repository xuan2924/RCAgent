<script setup lang="ts">
import { ref, watch } from 'vue'
import { useQuery, useMutation, useQueryClient } from '@tanstack/vue-query'
import { BookOpen } from 'lucide-vue-next'
import { embedding, type EmbeddingUpdate, type EmbeddingConfirmation } from '../api/embedding'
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
  () => { if (form.value) form.value.confirmed = false }, { flush: 'sync' })
const save = useMutation({ mutationFn: (input: EmbeddingUpdate) => embedding.configure(input),
  onSuccess: result => { client.setQueryData(['embedding'], result) } })
function refreshed() { consent.value = false; void client.invalidateQueries({ queryKey: ['embedding'] }) }
const index = useMutation({ mutationFn: (input: EmbeddingConfirmation) => embedding.index(input), onSettled: refreshed })
const retry = useMutation({ mutationFn: (input: EmbeddingConfirmation) => embedding.retry(input), onSettled: refreshed })
const states = { READY: '索引已发布', STALE: '条目、配置或租约已变化，未发布旧结果', NO_PENDING: '没有可领取的待索引条目' }
</script>
<template>
  <section class="panel detail" aria-label="Embedding配置">
    <div class="section-heading">
      <div class="flex items-center gap-2">
        <h2>语义检索引擎 (Embedding)</h2>
        <HelpTip text="独立于对话模型。关闭时使用关键词检索；启用后使用 pgvector 余弦相似度，不代表诊断置信度或当前观测。" />
      </div>
      <StatusBadge v-if="query.data.value" :status="query.data.value.keyConfigured ? 'READY' : 'QUEUED'">
        独立密钥与地址：{{ query.data.value.keyConfigured ? '已配置' : '未配置' }}
      </StatusBadge>
    </div>

    <p v-if="query.isPending.value" role="status">正在读取 Embedding 配置…</p>
    <p v-else-if="query.error.value" role="alert" class="error">
      {{ query.error.value.message }}
      <Button variant="outline" @click="query.refetch()">重试配置读取</Button>
    </p>
    <template v-else-if="form && query.data.value">
      <p class="notice">独立密钥及 HTTPS 地址：{{ query.data.value.keyConfigured ? '已配置' : '未配置' }}。部署端设置 RCAGENT_EMBEDDING_API_KEY 与 RCAGENT_EMBEDDING_BASE_URL；页面不保存或回显密钥。</p>
      <p v-if="form.enabled && !query.data.value.providerMatches" role="alert" class="error">部署的向量空间已变化，请重新确认保存配置并重建索引。</p>

      <form class="detail" @submit.prevent="save.mutate({ ...form })">
        <div class="filter-row">
          <label><input v-model="form.enabled" type="checkbox" />启用向量检索</label>
        </div>
        <div class="time-range">
          <label>
            <span class="flex items-center gap-1">
              Embedding 模型
              <HelpTip text="模型必须支持独立 embeddings 接口及指定维度；不要把对话模型名称直接填入。模型修订改变时重新保存并重建。" />
            </span>
            <input v-model="form.model" required maxlength="128" pattern="[a-zA-Z0-9._:/-]+" />
          </label>
          <label>向量维度<input v-model.number="form.dimensions" type="number" min="1" max="2000" required /></label>
          <label>最低余弦相似度<input v-model.number="form.minimumScore" type="number" min="-1" max="1" step="0.01" required /></label>
        </div>
        <p class="help">每次保存（包括关闭或只改阈值）都会使旧向量失效，知识原文保留。启用期间存在待处理或失败条目时检索明确报错，不静默返回不完整结果。</p>
        <div class="filter-row">
          <label><input v-model="form.confirmed" type="checkbox" />我确认此配置，并接受已有知识重新索引</label>
          <div class="filter-actions">
            <PendingButton type="submit" :pending="save.isPending.value || !form.confirmed" :reason="!form.confirmed ? '请确认配置与重建策略' : '正在保存配置'">保存 Embedding 配置</PendingButton>
          </div>
        </div>
        <p v-if="save.error.value" role="alert" class="error">{{ save.error.value.message }}</p>
      </form>

      <div class="mt-4 pt-3 border-t border-border-subtle">
        <div class="section-heading">
          <div class="flex items-center gap-2">
            <h3>向量生成状态监控</h3>
            <HelpTip text="每次处理一条，单次模型调用最多 30 秒，全局每实例并发 2。处理中断的条目在 60 秒租约过期后可重新领取；失败条目需显式重排。没有后台自动批量调用或无限重试。" />
          </div>
          <Button variant="outline" @click="query.refetch()">刷新索引状态</Button>
        </div>

        <div class="stat-grid">
          <div class="stat-card">
            <span class="stat-label"><span>待索引</span><StatusBadge status="WARN" label="PENDING" /></span>
            <span class="stat-value">待索引 {{ query.data.value.counts.pending }}</span>
          </div>
          <div class="stat-card">
            <span class="stat-label"><span>处理中</span><StatusBadge status="RUNNING" label="INDEXING" /></span>
            <span class="stat-value">处理中 {{ query.data.value.counts.indexing }}</span>
          </div>
          <div class="stat-card">
            <span class="stat-label"><span>就绪</span><StatusBadge status="READY" label="READY" /></span>
            <span class="stat-value">就绪 {{ query.data.value.counts.ready }}</span>
          </div>
          <div class="stat-card">
            <span class="stat-label"><span>失败</span><StatusBadge status="FAILED" label="FAILED" /></span>
            <span class="stat-value">失败 {{ query.data.value.counts.failed }}</span>
          </div>
        </div>

        <div v-if="Object.values(query.data.value.counts).every(n => n === 0)" class="empty">
          <BookOpen :size="28" aria-hidden="true" />
          <p>暂无知识，无需生成向量。先在「知识库」菜单中显式导入。</p>
        </div>

        <div class="filter-row mt-2">
          <label><input v-model="consent" type="checkbox" />允许将下一条待索引知识发送给独立 Embedding 服务，或将失败条目重排</label>
          <div class="pagination m-0">
            <PendingButton variant="outline" :pending="!consent || !query.data.value.settings.enabled || index.isPending.value || retry.isPending.value" reason="须启用已保存配置并确认处理；一次操作完成后需重新确认" @click="index.mutate({ version: query.data.value!.settings.version, confirmed: consent })">建立下一条索引</PendingButton>
            <PendingButton variant="outline" :pending="!consent || index.isPending.value || retry.isPending.value" reason="请确认重排；等待当前操作完成" @click="retry.mutate({ version: query.data.value!.settings.version, confirmed: consent })">重排失败条目</PendingButton>
          </div>
        </div>
        <p v-if="index.error.value || retry.error.value" role="alert" class="error mt-2">{{ index.error.value?.message ?? retry.error.value?.message }}</p>
        <p v-else-if="index.data.value" role="status" class="notice mt-2">{{ states[index.data.value.state] }}{{ index.data.value.entryId ? ` · ${index.data.value.entryId}` : '' }}</p>
      </div>
    </template>
  </section>
</template>
