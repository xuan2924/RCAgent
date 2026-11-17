<script setup lang="ts">
import { canCleanTaskWorkspace, isTaskActive } from '../api/tasks'
import { computed, ref, watch } from 'vue'
import { useQuery, useMutation } from '@tanstack/vue-query'
import { workspace, artifactSnapshot, type WorkspaceOperation } from '../api/workspace'
import Button from './ui/button/Button.vue'
import PendingButton from './PendingButton.vue'
import StatusBadge from './StatusBadge.vue'
import {
  itemCard, noticeBox, formStack, fieldLabel, fieldInput, fieldTextarea,
  checkboxLabel, checkboxInput, sectionHeader, sectionTitle, subTitle, bodyText,
  codeBlock, detailsBox, summaryTrigger,
} from './ui/recipes'
import { formatCompactTime, shortId } from '../utils/format'

const props = defineProps<{ taskId: string; status: string }>()
const path = ref('materials/notes.txt'), content = ref(''), consent = ref(false), cleanupConsent = ref(false)
const query = useQuery({
  queryKey: ['workspace', () => props.taskId],
  queryFn: () => workspace.get(props.taskId),
  refetchInterval: () => (isTaskActive(props.status) ? 3000 : false),
})
watch(() => props.status, () => { void query.refetch() })

const upload = useMutation({
  mutationFn: () => workspace.import(props.taskId, path.value, content.value),
  onSuccess: () => { content.value = ''; consent.value = false; void query.refetch() },
})
const cleanup = useMutation({
  mutationFn: (run: string) => workspace.cleanup(props.taskId, run),
  onSettled: () => { cleanupConsent.value = false; void query.refetch() },
})

const isCompactDisabled = computed(() => {
  const view = query.data.value
  return !!view && !view.enabled && !view.hasMaterials && !view.hasOperations
})

function download(operation: WorkspaceOperation) {
  const file = artifactSnapshot(operation)
  if (!file) return
  const url = URL.createObjectURL(new Blob([file.bytes as BlobPart], { type: 'application/octet-stream' }))
  const link = document.createElement('a')
  link.href = url
  link.download = `${operation.path.split('/').at(-1)}${file.truncated ? '.partial' : ''}`
  link.click()
  URL.revokeObjectURL(url)
}
</script>
<template>
  <section
    v-if="isCompactDisabled && query.data.value"
    class="bg-surface px-4 py-3 border border-border rounded-lg min-w-0 max-w-full"
    aria-label="隔离诊断工作区"
  >
    <div class="flex items-center justify-between gap-2 flex-wrap text-xs">
      <div class="flex items-center gap-2">
        <span class="font-semibold text-foreground">隔离诊断工作区</span>
        <span class="text-tertiary font-mono">{{ query.data.value.disabledReason ?? 'WORKSPACE_DISABLED' }}</span>
      </div>
      <StatusBadge tone="neutral" :dot="false">工作区未启用</StatusBadge>
    </div>
  </section>

  <section v-else class="bg-surface border border-border rounded-lg p-4 flex flex-col gap-3 min-w-0 max-w-full" aria-label="隔离诊断工作区">
    <div :class="sectionHeader" class="mb-0">
      <div class="flex items-center gap-2">
        <h2 :class="sectionTitle">隔离诊断工作区</h2>
        <span class="text-xs text-tertiary">离线沙箱 (network=none)</span>
      </div>
      <StatusBadge v-if="query.data.value" :tone="query.data.value.enabled ? 'info' : 'warning'" :dot="false">
        {{ query.data.value.enabled ? '已启用沙箱' : '历史只读归档' }}
      </StatusBadge>
    </div>

    <p :class="bodyText" v-if="query.isPending.value" role="status">正在读取工作区…</p>
    <p v-else-if="query.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">
      {{ query.error.value.message }}
      <Button variant="outline" @click="query.refetch()">重试</Button>
    </p>
    <template v-else-if="query.data.value">
      <p v-if="!query.data.value.enabled" :class="noticeBox({ tone: 'warning' })">
        工作区已禁用（{{ query.data.value.disabledReason ?? 'READ_ONLY' }}），仅可浏览历史材料与记录。
      </p>
      <template v-else>
        <form v-if="!query.data.value.materialsFrozen" :class="formStack" @submit.prevent="consent && upload.mutate()">
          <div class="grid grid-cols-1 gap-2.5">
            <label :class="fieldLabel">
              材料路径
              <input :class="[fieldInput, 'font-mono']" v-model="path" required pattern="materials/[A-Za-z0-9_./-]+" maxlength="240" />
            </label>
            <label :class="fieldLabel">
              文本材料（每份上限 16000 字符 / 64KiB）
              <textarea :class="[fieldTextarea, 'font-mono']" v-model="content" maxlength="16000" rows="4" />
            </label>
          </div>
          <div class="flex flex-wrap items-center justify-between gap-2 w-full">
            <label :class="checkboxLabel">
              <input :class="checkboxInput" v-model="consent" type="checkbox" />确认导入此文本且不包含真实凭证
            </label>
            <PendingButton type="submit" :pending="upload.isPending.value || !consent" reason="需勾选确认后才可导入">导入材料</PendingButton>
          </div>
        </form>
        <p v-else :class="noticeBox({ tone: 'info' })">材料已冻结，不再接收新导入。</p>
        <p v-if="upload.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">{{ upload.error.value.message }}</p>
      </template>

      <div class="pt-2 border-t border-border-subtle">
        <h3 :class="subTitle" class="mt-0">已导入材料 ({{ query.data.value.materials.length }})</h3>
        <p v-if="!query.data.value.materials.length" class="text-xs text-tertiary m-0">暂无已导入材料</p>
        <ul v-else class="list-none p-0 m-0 flex flex-col gap-1.5">
          <li v-for="file in query.data.value.materials" :key="file.path" class="px-3 py-1.5 bg-muted border border-border-subtle rounded text-xs font-mono flex items-center justify-between">
            <span>{{ file.path }}</span>
            <span class="text-tertiary">{{ file.bytes }} B · {{ file.actor }}</span>
          </li>
        </ul>
      </div>

      <div class="pt-2 border-t border-border-subtle">
        <h3 :class="subTitle" class="mt-0">沙箱会话与清理 ({{ query.data.value.sessions.length }})</h3>
        <p v-if="!query.data.value.sessions.length" class="text-xs text-tertiary m-0">尚未分配沙箱容器</p>
        <template v-else>
          <label :class="checkboxLabel" v-if="canCleanTaskWorkspace(status)" class="mb-2">
            <input :class="checkboxInput" v-model="cleanupConsent" type="checkbox" />确认重试清理此任务关联容器卷
          </label>
          <div class="flex flex-col gap-1.5">
            <article v-for="session in query.data.value.sessions" :key="session.runId" class="px-3 py-2 bg-muted border border-border-subtle rounded flex items-center justify-between gap-2 text-xs">
              <div class="font-mono">
                <span class="font-medium text-foreground">#{{ shortId(session.runId) }}</span>
                <span class="text-tertiary"> · {{ session.state }} · 过期 {{ formatCompactTime(session.expiresAt, false) }}</span>
              </div>
              <PendingButton
                v-if="session.state !== 'CLEANED' && canCleanTaskWorkspace(status)"
                :pending="cleanup.isPending.value || !cleanupConsent"
                reason="需显式确认清理"
                @click="cleanup.mutate(session.runId)"
              >
                重试清理
              </PendingButton>
            </article>
          </div>
        </template>
        <p v-if="cleanup.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">{{ cleanup.error.value.message }}</p>
      </div>

      <div class="pt-2 border-t border-border-subtle">
        <h3 :class="subTitle" class="mt-0">操作记录与产物 ({{ query.data.value.operations.length }})</h3>
        <p v-if="!query.data.value.operations.length" class="text-xs text-tertiary m-0">暂无工作区操作</p>
        <div class="flex flex-col gap-2">
          <details v-for="operation in query.data.value.operations" :key="operation.id" :class="[itemCard(), detailsBox]">
            <summary :class="[summaryTrigger, 'flex items-center justify-between gap-2 flex-wrap text-xs']">
              <span class="font-mono">{{ operation.kind }} {{ operation.path }} · {{ operation.state }}</span>
              <StatusBadge :tone="operation.requiresApproval ? 'warning' : 'info'" :dot="false">
                {{ operation.requiresApproval ? '需审批' : '只读免批' }}
              </StatusBadge>
            </summary>
            <p class="mt-1.5 mb-1 text-[11px] font-mono text-tertiary">
              op #{{ shortId(operation.id) }} · run #{{ shortId(operation.runId) }} · {{ formatCompactTime(operation.createdAt) }} · 清理 {{ operation.cleanupState }}
            </p>
            <pre :class="codeBlock">{{ operation.request }}</pre>
            <pre v-if="operation.result" :class="codeBlock">{{ operation.result }}</pre>
            <Button v-if="artifactSnapshot(operation)" variant="outline" @click="download(operation)">
              下载{{ artifactSnapshot(operation)?.truncated ? '截断的' : '' }}产物快照
            </Button>
          </details>
        </div>
      </div>
    </template>
  </section>
</template>
