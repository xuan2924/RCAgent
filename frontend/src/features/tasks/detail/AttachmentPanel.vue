<script setup lang="ts">
import { ref } from 'vue'
import { useQuery, useMutation } from '@tanstack/vue-query'
import { attachments, MAX_ATTACHMENT_BYTES } from './api/attachments'
import { errorText } from '../../../shared/api/client'
import Button from '../../../shared/ui/button/Button.vue'
import { noticeBox, sectionHeader, sectionTitle, bodyText } from '../../../shared/ui/recipes'
import { formatCompactTime } from '../../../shared/utils/format'

const props = defineProps<{ taskId: string }>()
const localError = ref<string | null>(null)
const query = useQuery({
  queryKey: ['attachments', () => props.taskId],
  queryFn: ({ signal }) => attachments.list(props.taskId, signal),
})
const upload = useMutation({
  mutationFn: (file: File) => attachments.upload(props.taskId, file),
  onSuccess: () => { void query.refetch() },
})

function onPick(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  localError.value = null
  upload.reset()
  if (!file) return
  if (file.size > MAX_ATTACHMENT_BYTES) {
    localError.value = '附件超过 1 MiB 上限，未上传'
    return
  }
  upload.mutate(file)
}
</script>
<template>
  <section class="bg-surface border border-border rounded-lg p-4 flex flex-col gap-3 min-w-0 max-w-full" aria-label="任务附件">
    <div :class="sectionHeader" class="mb-0">
      <h2 :class="sectionTitle">任务附件</h2>
      <span class="text-xs text-tertiary">只读文本 · 单个上限 1 MiB</span>
    </div>
    <label class="text-xs flex flex-col gap-1">
      上传文本附件（text/*、JSON、NDJSON）
      <input type="file" accept="text/*,application/json,application/x-ndjson,.log,.txt,.json,.ndjson" @change="onPick" />
    </label>
    <p v-if="localError" role="alert" :class="noticeBox({ tone: 'danger' })">{{ localError }}</p>
    <p v-if="errorText(upload.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">{{ errorText(upload.error.value) }}</p>
    <p v-if="query.isPending.value" :class="bodyText" role="status">正在读取附件…</p>
    <p v-else-if="errorText(query.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">
      {{ errorText(query.error.value) }}
      <Button variant="outline" @click="query.refetch()">重试</Button>
    </p>
    <p v-else-if="!query.data.value?.length" class="text-xs text-tertiary m-0">暂无附件</p>
    <ul v-else class="list-none p-0 m-0 flex flex-col gap-1.5">
      <li v-for="file in query.data.value" :key="file.id" class="px-3 py-1.5 bg-muted border border-border-subtle rounded text-xs font-mono flex items-center justify-between gap-2">
        <span class="truncate" :title="file.filename">{{ file.filename }}</span>
        <span class="text-tertiary">{{ file.byteLength }} B · {{ file.uploadedBy }} · {{ formatCompactTime(file.uploadedAt) }}</span>
      </li>
    </ul>
  </section>
</template>
