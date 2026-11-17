<script setup lang="ts">
import { canCleanTaskWorkspace, isTaskActive } from '../api/tasks'
import { computed, ref, watch } from 'vue'
import { useQuery, useMutation } from '@tanstack/vue-query'
import { workspace, artifactSnapshot, type WorkspaceOperation } from '../api/workspace'
import Button from './ui/button/Button.vue'
import PendingButton from './PendingButton.vue'
import StatusBadge from './StatusBadge.vue'
import {
  panelCard, itemCard, noticeBox, formStack, fieldLabel, fieldInput, fieldTextarea,
  checkboxLabel, checkboxInput, sectionHeader, sectionTitle, subTitle, bodyText, helpText,
  codeBlock, detailsBox, summaryTrigger,
} from './ui/recipes'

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
    class="bg-muted/70 px-4 py-2.5 border border-border-subtle rounded-panel min-w-0 max-w-full"
    aria-label="隔离诊断工作区"
  >
    <details :class="detailsBox">
      <summary :class="[summaryTrigger, 'flex items-center justify-between gap-2 flex-wrap text-[0.8125rem]']">
        <span>隔离诊断工作区：未启用（严格离线沙箱 network=none，无历史材料或操作记录）</span>
        <StatusBadge tone="neutral" :dot="false">工作区未启用</StatusBadge>
      </summary>
      <p :class="noticeBox({ tone: 'neutral' })" class="mt-2">
        部署未启用工作区执行（{{ query.data.value.disabledReason ?? 'WORKSPACE_DISABLED' }}）；工作区恒为严格离线沙箱（network=none），无历史材料或操作记录，不占用主屏视图。
      </p>
    </details>
  </section>

  <section v-else :class="panelCard" aria-label="隔离诊断工作区">
    <div :class="sectionHeader">
      <h2 :class="sectionTitle">隔离诊断工作区</h2>
      <StatusBadge v-if="query.data.value" :tone="query.data.value.enabled ? 'info' : 'warning'" :dot="false">
        {{ query.data.value.enabled ? '严格离线沙箱 (network=none)' : '历史只读归档' }}
      </StatusBadge>
    </div>
    <p :class="helpText">
      严格离线沙箱（network=none），仅限本任务材料与临时产物，不访问宿主目录、Docker Socket、SSH 或外部网络。只读操作（READ / LIST）在策略非 DENY 下免审批自动执行，禁止伪造只读参数绕过；写入与命令执行（WRITE / SHELL）须人工确认审批。
    </p>
    <p :class="bodyText" v-if="query.isPending.value" role="status">正在读取工作区…</p>
    <p v-else-if="query.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">
      {{ query.error.value.message }}
      <Button variant="outline" @click="query.refetch()">重试</Button>
    </p>
    <template v-else-if="query.data.value">
      <p v-if="!query.data.value.enabled" :class="noticeBox({ tone: 'warning' })">
        工作区已禁用（历史只读归档）{{ query.data.value.disabledReason ? ` · ${query.data.value.disabledReason}` : '' }}。仅允许查看已有历史材料与操作记录，禁用新建导入。
      </p>
      <template v-else>
        <p :class="helpText">首次分配工作区前可导入文本，之后材料冻结。每份最多 16000 字符 / 64KiB，总计 256KiB / 64 份；凭证在入库前脱敏。生成脚本不代表获准执行。</p>
        <form v-if="!query.data.value.materialsFrozen" :class="formStack" @submit.prevent="consent && upload.mutate()">
          <label :class="fieldLabel">材料路径<input :class="fieldInput" v-model="path" required pattern="materials/[A-Za-z0-9_./-]+" maxlength="240" /></label>
          <label :class="fieldLabel">文本材料<textarea :class="fieldTextarea" v-model="content" maxlength="16000" rows="5" /></label>
          <label :class="checkboxLabel"><input :class="checkboxInput" v-model="consent" type="checkbox" />确认将此文本导入当前任务，不包含真实凭证</label>
          <PendingButton type="submit" :pending="upload.isPending.value || !consent" reason="导入前须显式确认，提交中请等待">导入材料</PendingButton>
        </form>
        <p v-else :class="noticeBox({ tone: 'evidence' })">材料已冻结；不会改变已分配工作区的输入。</p>
        <p v-if="upload.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">{{ upload.error.value.message }}</p>
      </template>

      <h3 :class="subTitle">已导入材料</h3>
      <p v-if="!query.data.value.materials.length" :class="noticeBox({ tone: 'neutral' })">暂无已导入材料。</p>
      <ul v-else class="list-none p-0 m-0 flex flex-col gap-1.5">
        <li v-for="file in query.data.value.materials" :key="file.path" :class="itemCard()">{{ file.path }} · {{ file.bytes }} 字节 · {{ file.actor }}</li>
      </ul>

      <h3 :class="subTitle">运行与清理</h3>
      <p :class="helpText">每运行独立限额卷；任务结束后清理，失败保留待处理状态。清理不会重放命令或解除不确定副作用的人工处理护栏。</p>
      <p v-if="!query.data.value.sessions.length" :class="noticeBox({ tone: 'evidence' })">尚未分配隔离资源。</p>
      <label :class="checkboxLabel" v-if="query.data.value.sessions.length && canCleanTaskWorkspace(status)">
        <input :class="checkboxInput" v-model="cleanupConsent" type="checkbox" />确认仅重试此任务已登记的资源清理
      </label>
      <article v-for="session in query.data.value.sessions" :key="session.runId" :class="itemCard()">
        <p :class="bodyText">{{ session.runId }} · {{ session.state }} · 最迟清理时间 {{ session.expiresAt }}</p>
        <PendingButton v-if="session.state !== 'CLEANED' && canCleanTaskWorkspace(status)" :pending="cleanup.isPending.value || !cleanupConsent" reason="须显式确认清理；不允许清理活动诊断" @click="cleanup.mutate(session.runId)">重试清理</PendingButton>
      </article>
      <p v-if="cleanup.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">{{ cleanup.error.value.message }}</p>

      <h3 :class="subTitle">操作记录与保留产物</h3>
      <p :class="helpText">显示最近 50 条工作区操作。产物卷是临时的；需要保留时让 Agent 在结束前 READ 具体产物，已读快照随审计持久化（最多 4096 字节，截断明确标注）。下载不会执行脚本。</p>
      <p v-if="!query.data.value.operations.length" :class="noticeBox({ tone: 'evidence' })">暂无已执行工作区操作。</p>
      <details v-for="operation in query.data.value.operations" :key="operation.id" :class="[itemCard(), detailsBox]">
        <summary :class="[summaryTrigger, 'flex items-center justify-between gap-2 flex-wrap']">
          <span>{{ operation.kind }} {{ operation.path }} · {{ operation.state }} · 清理 {{ operation.cleanupState }}</span>
          <StatusBadge :tone="operation.requiresApproval ? 'warning' : 'info'" :dot="false">
            {{ operation.requiresApproval ? '写/命令 · 需人工审批' : '只读 · 免审批' }}
          </StatusBadge>
        </summary>
        <p :class="helpText" class="mt-2">操作 {{ operation.id }} · 运行 {{ operation.runId }} · {{ operation.createdAt }}</p>
        <pre :class="codeBlock">{{ operation.request }}</pre>
        <pre v-if="operation.result" :class="codeBlock">{{ operation.result }}</pre>
        <Button v-if="artifactSnapshot(operation)" variant="outline" @click="download(operation)">下载{{ artifactSnapshot(operation)?.truncated ? '截断的' : '' }}产物快照</Button>
      </details>
    </template>
  </section>
</template>
