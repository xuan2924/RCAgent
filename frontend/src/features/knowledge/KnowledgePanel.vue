<script setup lang="ts">
import { ref, watch } from 'vue'
import { useQuery, useMutation, useQueryClient } from '@tanstack/vue-query'
import { BookOpen, Plus, Search } from 'lucide-vue-next'
import { knowledge, type KnowledgeEntry, type KnowledgeWrite } from './api'
import { errorText } from '../../shared/api/client'
import Button from '../../shared/ui/button/Button.vue'
import PendingButton from '../../shared/ui/PendingButton.vue'
import ObservabilityToolbar from '../../shared/observability/ObservabilityToolbar.vue'
import SlideDrawer from '../../shared/ui/SlideDrawer.vue'
import { formatCompactDateTime, shortId } from '../../shared/utils/format'
import {
  itemCard, noticeBox, emptyState, formStack, fieldLabel, fieldInput, fieldTextarea,
  checkboxLabel, checkboxInput, codeBlock, detailsBox, summaryTrigger,
} from '../../shared/ui/recipes'

const client = useQueryClient()
const keyword = ref(''), submitted = ref(''), offset = ref(0), editing = ref(''), drawerOpen = ref(false)
const blank = (): KnowledgeWrite => ({ title: '', content: '', source: '', version: null, confirmed: false })
const form = ref(blank()), consent = ref<Record<string, boolean>>({})

watch(() => [editing.value, form.value.title, form.value.content, form.value.source, form.value.version],
  () => { form.value.confirmed = false }, { flush: 'sync' })

const query = useQuery({ queryKey: ['knowledge', submitted, offset], queryFn: ({ signal }) => knowledge.list(submitted.value, offset.value, signal) })

const save = useMutation({
  mutationFn: () => {
    const input = { ...form.value }
    return editing.value ? knowledge.update(editing.value, input) : knowledge.create(input)
  },
  onSuccess: () => {
    reset()
    drawerOpen.value = false
    void client.invalidateQueries({ queryKey: ['knowledge'] })
    void client.invalidateQueries({ queryKey: ['embedding'] })
  },
})

const remove = useMutation({
  mutationFn: (entry: KnowledgeEntry) => knowledge.remove(entry.id, entry.version, consent.value[`${entry.id}:${entry.version}`] === true),
  onSuccess: () => {
    consent.value = {}
    void client.invalidateQueries({ queryKey: ['knowledge'] })
    void client.invalidateQueries({ queryKey: ['embedding'] })
  },
})

function reset() {
  editing.value = ''
  form.value = blank()
}

function openCreate() {
  reset()
  drawerOpen.value = true
}

function edit(entry: KnowledgeEntry) {
  editing.value = entry.id
  form.value = { title: entry.title, content: entry.content, source: entry.source, version: entry.version, confirmed: false }
  drawerOpen.value = true
}

function onDrawerToggle(open: boolean) {
  drawerOpen.value = open
  if (!open) reset()
}

function search() {
  const next = keyword.value.trim()
  if (submitted.value === next && offset.value === 0) void query.refetch()
  else { submitted.value = next; offset.value = 0 }
}
</script>
<template>
  <div class="flex-1 flex flex-col min-h-0" aria-label="知识管理">
    <ObservabilityToolbar title="知识库">
      <form class="flex flex-wrap items-center gap-2 flex-1 min-w-0" @submit.prevent="search">
        <div class="relative flex-1 min-w-[200px] max-w-md">
          <Search :size="13" class="text-placeholder absolute left-2.5 top-2.5 pointer-events-none" aria-hidden="true" />
          <input
            v-model="keyword"
            maxlength="200"
            aria-label="关键词检索"
            placeholder="关键词检索（留空列出全部）"
            class="pl-7"
            :class="fieldInput"
          />
        </div>
        <Button variant="outline" type="submit">检索</Button>
      </form>
      <Button type="button" class="ml-auto" @click="openCreate">
        <Plus :size="14" aria-hidden="true" />导入知识
      </Button>
    </ObservabilityToolbar>

    <div class="flex-1 bg-surface p-4 space-y-3">
      <p class="text-xs text-secondary" v-if="query.isPending.value" role="status">正在读取知识…</p>
      <div v-else-if="errorText(query.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">
        <span>{{ errorText(query.error.value) }}</span>
        <Button variant="outline" @click="query.refetch()">重试</Button>
      </div>
      <div v-else-if="!query.data.value?.entries.length" :class="emptyState">
        <BookOpen :size="24" aria-hidden="true" />
        <p class="m-0 text-xs">暂无匹配知识条目</p>
        <Button variant="outline" type="button" @click="openCreate">
          <Plus :size="13" aria-hidden="true" />导入首条手册
        </Button>
      </div>

      <p v-if="errorText(remove.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">{{ errorText(remove.error.value) }}</p>

      <div class="space-y-2.5">
        <article v-for="entry in query.data.value?.entries ?? []" :key="entry.id" :class="itemCard()">
          <div class="flex items-start justify-between gap-3 flex-wrap mb-1.5">
            <div class="min-w-0">
              <h3 class="m-0 text-sm font-semibold text-foreground">{{ entry.title }}</h3>
              <p class="m-0 mt-0.5 text-[11px] font-mono text-tertiary">
                {{ entry.source }} · v{{ entry.version }} · {{ entry.updatedBy }} · {{ formatCompactDateTime(entry.updatedAt) }}
              </p>
              <p v-if="entry.reportRun" class="m-0 mt-0.5 text-[11px] font-mono text-secondary">
                来源报告：task #{{ shortId(entry.reportTask) }} / run #{{ shortId(entry.reportRun) }}
              </p>
            </div>
            <Button v-if="!save.isPending.value" variant="outline" type="button" class="h-7 text-xs" @click="edit(entry)">编辑</Button>
          </div>

          <details :class="detailsBox">
            <summary :class="summaryTrigger" class="text-xs text-secondary">查看正文与标识</summary>
            <p class="m-0 mt-1 text-[11px] font-mono text-tertiary">ID: {{ entry.id }}</p>
            <pre :class="codeBlock">{{ entry.content }}</pre>
          </details>

          <div class="flex flex-wrap items-center gap-2 mt-2 pt-2 border-t border-border-subtle">
            <label :class="checkboxLabel">
              <input :class="checkboxInput" v-model="consent[`${entry.id}:${entry.version}`]" type="checkbox" />确认删除此版本（不可撤销）
            </label>
            <PendingButton
              :pending="remove.isPending.value || !consent[`${entry.id}:${entry.version}`]"
              :reason="!consent[`${entry.id}:${entry.version}`] ? '请先勾选确认删除' : '正在删除'"
              @click="remove.mutate(entry)"
            >
              删除
            </PendingButton>
          </div>
        </article>
      </div>

      <div v-if="offset > 0 || query.data.value?.nextOffset != null" class="flex items-center gap-2 pt-1">
        <Button v-if="offset > 0" variant="outline" class="h-7 text-xs" @click="offset = Math.max(0, offset - 20)">上一页</Button>
        <Button v-if="query.data.value?.nextOffset != null" variant="outline" class="h-7 text-xs" @click="offset = query.data.value.nextOffset">下一页</Button>
        <span v-else-if="query.data.value?.hasMore" class="text-xs text-warning">达到分页上限，请缩小关键词范围</span>
      </div>
    </div>

    <SlideDrawer
      :open="drawerOpen"
      :title="editing ? '更新知识条目' : '导入知识条目'"
      description="最多 20000 字符，入库前请移除真实凭证"
      width-class="w-[min(520px,95vw)]"
      @update:open="onDrawerToggle"
    >
      <form :class="formStack" @submit.prevent="save.mutate()">
        <label :class="fieldLabel">标题<input :class="fieldInput" v-model="form.title" required maxlength="200" placeholder="例如：订单服务 HikariCP 连接池耗尽排查手册" /></label>
        <label :class="fieldLabel">来源<input :class="fieldInput" v-model="form.source" required maxlength="1000" placeholder="手册名称、版本或案例出处" /></label>
        <label :class="fieldLabel">内容<textarea :class="fieldTextarea" v-model="form.content" required maxlength="20000" rows="8" placeholder="填写排查步骤、关键指标与案例摘要…" /></label>
        <label :class="checkboxLabel"><input :class="checkboxInput" v-model="form.confirmed" type="checkbox" />确认导入此知识变更</label>
        <p v-if="errorText(save.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">{{ errorText(save.error.value) }}</p>
        <div class="flex items-center gap-2 pt-1">
          <PendingButton :pending="save.isPending.value || !form.confirmed" :reason="!form.confirmed ? '请先勾选确认' : '正在保存'" type="submit">
            {{ editing ? '保存更新' : '导入知识' }}
          </PendingButton>
          <Button v-if="!save.isPending.value" variant="outline" type="button" @click="onDrawerToggle(false)">取消</Button>
        </div>
      </form>
    </SlideDrawer>
  </div>
</template>
