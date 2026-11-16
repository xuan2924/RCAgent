<script setup lang="ts">
import { computed, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { useQuery } from '@tanstack/vue-query'
import { Bell } from 'lucide-vue-next'
import { alerts, alertStatusLabel, type AlertSearch, type AlertStatus } from '../api/alerts'
import { statusLabel } from '../api/tasks'
import Button from '../components/ui/button/Button.vue'
import PendingButton from '../components/PendingButton.vue'
const service = ref(''), status = ref<AlertStatus | ''>(''), validation = ref('')
const submitted = ref<AlertSearch>({}), before = ref<string>(), selected = ref<string | null>(null), eventBefore = ref<string>()
const records = useQuery({
  queryKey: computed(() => ['alerts', { ...submitted.value, before: before.value }] as const),
  queryFn: ({ queryKey, signal }) => alerts.list(queryKey[1], signal), refetchInterval: 5000,
})
const detail = useQuery({
  queryKey: computed(() => ['alert-detail', selected.value] as const),
  queryFn: ({ queryKey, signal }) => alerts.get(queryKey[1]!, signal), enabled: computed(() => selected.value !== null), refetchInterval: 5000,
})
const history = useQuery({
  queryKey: computed(() => ['alert-events', selected.value, eventBefore.value] as const),
  queryFn: ({ queryKey, signal }) => alerts.events(queryKey[1]!, queryKey[2], signal), enabled: computed(() => selected.value !== null), refetchInterval: 5000,
})
function search() {
  validation.value = ''
  const name = service.value.trim()
  if (name && !/^[a-zA-Z0-9._:-]{1,128}$/.test(name)) { validation.value = '服务名称须为 1–128 位字母、数字或 . _ : -'; return }
  const next: AlertSearch = { service: name || undefined, status: status.value || undefined }
  const same = JSON.stringify(next) === JSON.stringify(submitted.value) && before.value === undefined
  submitted.value = next; before.value = undefined; selected.value = null; eventBefore.value = undefined
  if (same) void records.refetch()
}
function select(id: string) { eventBefore.value = undefined; selected.value = id }
function time(value: string | null) { return value ? new Date(value).toLocaleString() : '-' }
</script>
<template>
  <header><h1>告警归档</h1><p class="help">通知与调查分开记录。恢复通知不代表服务已获验证恢复，也不会直接结束诊断任务。</p></header>
  <section class="panel">
    <h2>筛选通知记录</h2><p class="help">留空查看全部服务；列表按首次归档时间倒序，接收时间以本地时区显示。</p>
    <form @submit.prevent="search">
      <div class="time-range"><label>关联服务（可选）<input v-model="service" maxlength="128" /></label>
        <label>告警状态<select v-model="status"><option value="">全部通知</option><option value="FIRING">触发通知</option><option value="RESOLVED">恢复通知</option></select></label></div>
      <p v-if="validation" class="error" role="alert">{{ validation }}</p>
      <PendingButton :pending="records.isFetching.value" reason="正在读取告警，请等待本次查询结束">查询告警</PendingButton>
    </form>
  </section>
  <section class="panel log-results" aria-live="polite">
    <div class="section-heading"><div><h2>告警与诊断</h2><p class="help">{{ submitted.service || '全部服务' }} / {{ submitted.status ? alertStatusLabel(submitted.status) : '全部通知' }}。重复事件合并归档，关联任务保持自身执行状态。</p></div><Button variant="outline" @click="records.refetch()">刷新列表</Button></div>
    <p v-if="records.isPending.value" role="status">正在读取告警…</p>
    <div v-else-if="records.error.value" class="error" role="alert">{{ records.error.value.message }} <Button variant="outline" @click="records.refetch()">重试</Button></div>
    <template v-else>
      <p v-if="records.isFetching.value" class="help" role="status">正在刷新，当前显示上次读取结果。</p>
      <div v-if="!records.data.value?.items.length" class="empty"><Bell :size="32" /><p>暂无匹配的告警归档，不表示服务没有异常。</p><Button variant="outline" @click="records.refetch()">刷新归档</Button></div>
      <div v-else class="metric-table alert-table"><table><caption>展开名称查看完整标识；告警状态与诊断状态分别展示。</caption>
        <colgroup><col /><col class="alert-status-column" /><col class="alert-task-column" /><col class="alert-time-column" /><col class="alert-action-column" /></colgroup>
        <thead><tr><th>告警 / 服务</th><th>告警状态</th><th>关联诊断</th><th>最后接收（本地）</th><th>通知记录</th></tr></thead>
        <tbody><tr v-for="row in records.data.value.items" :key="row.id">
          <td><details><summary class="trace-name">{{ row.name || '未命名告警' }}</summary><div class="series-labels"><p>{{ row.name || '未命名告警' }}</p><p>{{ row.service || '未指定服务' }}</p><p>来源：{{ row.source }}</p><code>{{ row.id }}</code></div></details><small class="alert-service">{{ row.service || '未指定服务' }}</small></td>
          <td><span class="badge" :class="{ 'badge-danger': row.status === 'FIRING' }">{{ alertStatusLabel(row.status) }}</span></td>
          <td><template v-if="row.taskId"><span class="badge">{{ row.taskStatus ? statusLabel(row.taskStatus) : '暂无任务状态' }}</span><RouterLink :to="`/tasks/${row.taskId}`" class="alert-task-link">查看诊断</RouterLink></template><span v-else>未关联任务</span></td>
          <td>{{ time(row.lastReceivedAt) }}</td><td><Button variant="outline" @click="select(row.id)">查看通知</Button></td>
        </tr></tbody>
      </table></div>
      <div class="pagination"><Button v-if="before" variant="outline" @click="before = undefined">返回最新归档</Button><Button v-if="records.data.value?.hasMore" variant="outline" @click="before = records.data.value.nextCursor ?? undefined">更早的归档</Button></div>
    </template>
  </section>
  <section v-if="selected" class="panel log-results" aria-live="polite">
    <div class="section-heading"><div><h2>通知历史</h2><p class="help">首次分组与接收方随事件保留；重复投递计数不是请求总量，也不是完整 HTTP 投递日志。</p></div><Button variant="outline" @click="selected = null">关闭详情</Button></div>
    <p v-if="detail.isPending.value" role="status">正在读取告警身份…</p>
    <div v-else-if="detail.error.value" class="error" role="alert">{{ detail.error.value.message }} <Button variant="outline" @click="detail.refetch()">重试身份查询</Button></div>
    <div v-else-if="detail.data.value" class="series-labels"><p>当前归档状态：{{ alertStatusLabel(detail.data.value.alert.status) }} / 当前发生时间：{{ time(detail.data.value.alert.startsAt) }}</p><p>来源：{{ detail.data.value.alert.source }} / 服务：{{ detail.data.value.alert.service || '未指定服务' }}</p><code>{{ selected }}</code><pre class="trace-variants">{{ JSON.stringify(detail.data.value.labels, null, 2) }}</pre></div>
    <p v-if="history.isPending.value" role="status">正在读取通知事件…</p>
    <div v-else-if="history.error.value" class="error" role="alert">{{ history.error.value.message }} <Button variant="outline" @click="history.refetch()">重试通知查询</Button></div>
    <template v-else>
      <p v-if="history.isFetching.value" class="help" role="status">正在刷新通知，当前显示上次读取结果。</p>
      <div v-if="!history.data.value?.items.length" class="empty"><Bell :size="32" /><p>暂无可读取的通知事件。</p><Button variant="outline" @click="history.refetch()">刷新通知</Button></div>
      <ul v-else class="task-list"><li v-for="event in history.data.value.items" :key="event.id" class="log-record">
        <span class="badge" :class="{ 'badge-danger': event.status === 'FIRING' }">{{ alertStatusLabel(event.status) }}</span>
        <p>发生时间：{{ time(event.startsAt) }} / 通知恢复时间：{{ time(event.endsAt) }}</p>
        <p>已归档投递次数：{{ event.deliveries }} / 最大省略数：{{ event.truncatedAlerts }}</p>
        <p v-if="event.truncatedAlerts > 0" class="notice">曾报告省略告警，不能将缺失项视为恢复。</p>
        <p class="help">省略数仅是发送端报告，不代表所有告警或观测均已完整到达。</p>
        <pre class="trace-variants">{{ JSON.stringify(event.annotations, null, 2) }}</pre>
        <details><summary>标识与分组信息</summary><div class="series-labels"><p>事件：{{ event.id }}</p><p>业务分组：{{ event.groupId }}</p><p>首次外部分组：{{ event.groupKey }}</p><p>首次接收方：{{ event.receiver }}</p><p>首次受理：{{ time(event.firstReceivedAt) }}</p><p>最近受理：{{ time(event.lastReceivedAt) }}</p></div></details>
      </li></ul>
      <div class="pagination"><Button v-if="eventBefore" variant="outline" @click="eventBefore = undefined">返回最新通知</Button><Button v-if="history.data.value?.hasMore" variant="outline" @click="eventBefore = history.data.value.nextCursor ?? undefined">更早的通知</Button></div>
    </template>
  </section>
</template>
