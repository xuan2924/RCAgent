<script setup lang="ts">
import { ref } from 'vue'
import { useQuery, useMutation } from '@tanstack/vue-query'
import { workspace, artifactSnapshot, type WorkspaceOperation } from '../api/workspace'
import Button from './ui/button/Button.vue'
import PendingButton from './PendingButton.vue'
const props = defineProps<{ taskId: string; status: string }>()
const path = ref('materials/notes.txt'), content = ref(''), consent = ref(false), cleanupConsent = ref(false)
const query = useQuery({ queryKey: ['workspace', () => props.taskId], queryFn: () => workspace.get(props.taskId), refetchInterval: 3000 })
const upload = useMutation({ mutationFn: () => workspace.import(props.taskId, path.value, content.value), onSuccess: () => { content.value = ''; consent.value = false; void query.refetch() } })
const cleanup = useMutation({ mutationFn: (run: string) => workspace.cleanup(props.taskId, run), onSettled: () => { cleanupConsent.value = false; void query.refetch() } })
function download(operation: WorkspaceOperation) {
  const file = artifactSnapshot(operation)
  if (!file) return
  const url = URL.createObjectURL(new Blob([file.bytes as BlobPart], { type: 'application/octet-stream' }))
  const link = document.createElement('a'); link.href = url; link.download = `${operation.path.split('/').at(-1)}${file.truncated ? '.partial' : ''}`
  link.click(); URL.revokeObjectURL(url)
}
</script>
<template>
  <section class="panel detail" aria-label="隔离诊断工作区">
    <h2>隔离诊断工作区</h2>
    <p class="help">仅本任务材料与临时产物，不访问宿主目录、Docker Socket、SSH或真实业务命令。所有 Agent 工作区调用须显式审批；默认离线。仅SHELL可携带精确networkTarget，在部署白名单与本次参数审批均允许时，经单目标代理访问公网443，不允许直连或内网。</p>
    <p v-if="query.isPending.value" role="status">正在读取工作区…</p>
    <p v-else-if="query.error.value" role="alert" class="error">{{ query.error.value.message }} <Button variant="outline" @click="query.refetch()">重试</Button></p>
    <template v-else-if="query.data.value">
      <p v-if="!query.data.value.enabled" class="notice">部署未启用工作区执行；导入材料不会自动运行。管理员须明确配置可信Docker控制面及本地镜像。</p>
      <p class="help">首次分配工作区前可导入文本，之后材料冻结。每份最多16000字符/64KiB，总计256KiB/64份；凭证在入库前脱敏。生成脚本不代表获准执行。</p>
      <form v-if="!query.data.value.materialsFrozen" class="detail" @submit.prevent="consent && upload.mutate()">
        <label>材料路径<input v-model="path" required pattern="materials/[A-Za-z0-9_./-]+" maxlength="240" /></label>
        <label>文本材料<textarea v-model="content" maxlength="16000" rows="5" /></label>
        <label><input v-model="consent" type="checkbox" />确认将此文本导入当前任务，不包含真实凭证</label>
        <PendingButton type="submit" :pending="upload.isPending.value || !consent" reason="导入前须显式确认，提交中请等待">导入材料</PendingButton>
      </form>
      <p v-else class="notice">材料已冻结；不会改变已分配工作区的输入。</p>
      <p v-if="upload.error.value" role="alert" class="error">{{ upload.error.value.message }}</p>
      <ul><li v-for="file in query.data.value.materials" :key="file.path">{{ file.path }} · {{ file.bytes }} 字节 · {{ file.actor }}</li></ul>
      <h3>运行与清理</h3><p class="help">每运行独立限额卷；任务结束后清理，失败保留待处理状态。清理不会重放命令或解除不确定副作用的人工处理护栏。</p>
      <p v-if="!query.data.value.sessions.length" class="notice">尚未分配隔离资源。</p>
      <label v-if="!['QUEUED', 'RUNNING', 'WAITING_APPROVAL'].includes(status)"><input v-model="cleanupConsent" type="checkbox" />确认仅重试此任务已登记的资源清理</label>
      <article v-for="session in query.data.value.sessions" :key="session.runId" class="log-record">
        <p>{{ session.runId }} · {{ session.state }} · 最迟清理时间 {{ session.expiresAt }}</p>
        <PendingButton v-if="session.state !== 'CLEANED' && !['QUEUED', 'RUNNING', 'WAITING_APPROVAL'].includes(status)" :pending="cleanup.isPending.value || !cleanupConsent" reason="须显式确认清理；不允许清理活动诊断" @click="cleanup.mutate(session.runId)">重试清理</PendingButton>
      </article>
      <p v-if="cleanup.error.value" role="alert" class="error">{{ cleanup.error.value.message }}</p>
      <h3>按目标联网</h3>
      <p class="help">部署允许目标：{{ query.data.value.networkTargets.join('、') || '无（全部离线）' }}。白名单不是执行授权；命令、路径、时限或目标变化均须重新审批。CONNECT隧道不限制目标内的应用操作，审批前须检查完整命令。</p>
      <p v-if="!query.data.value.networks.length" class="notice">暂无联网资源登记。</p>
      <details v-for="network in query.data.value.networks" :key="network.operationId" class="log-record">
        <summary>{{ network.target }} · {{ network.state }}</summary>
        <p>运行 {{ network.runId }} · 操作 {{ network.operationId }} · 固定公网IPv4 {{ network.pinnedIpv4 }}</p>
        <p>网络 {{ network.networkName }} · {{ network.networkId || '创建回执未绑定' }}</p>
        <p>代理 {{ network.proxyName }} · {{ network.proxyId || '创建回执未绑定' }}</p>
      </details>
      <h3>操作记录与保留产物</h3>
      <p class="help">显示最近50条授权后操作。产物卷是临时的；需要保留时让Agent在结束前READ具体产物，已读快照随审计持久化（最多4096字节，截断明确标注）。下载不会执行脚本。</p>
      <p v-if="!query.data.value.operations.length" class="notice">暂无已执行工作区操作。</p>
      <details v-for="operation in query.data.value.operations" :key="operation.id" class="log-record">
        <summary>{{ operation.kind }} {{ operation.path }} · {{ operation.state }} · 清理 {{ operation.cleanupState }}</summary>
        <p class="help">操作 {{ operation.id }} · 运行 {{ operation.runId }} · {{ operation.createdAt }}</p>
        <pre class="evidence-message">{{ operation.request }}</pre><pre v-if="operation.result" class="evidence-message">{{ operation.result }}</pre>
        <Button v-if="artifactSnapshot(operation)" variant="outline" @click="download(operation)">下载{{ artifactSnapshot(operation)?.truncated ? '截断的' : '' }}产物快照</Button>
      </details>
    </template>
  </section>
</template>
