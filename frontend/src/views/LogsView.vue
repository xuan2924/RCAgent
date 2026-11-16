<script setup lang="ts">
import { ref, computed, watch } from 'vue'
import { useObservationQuery, queryText, localInputTime } from '../observation-navigation'
import { useQuery } from '@tanstack/vue-query'
import { FileSearch } from 'lucide-vue-next'
import { queryLogs, type LogQuery } from '../api/logs'
import Button from '../components/ui/button/Button.vue'
import PendingButton from '../components/PendingButton.vue'
const service = ref(''), instance = ref(''), start = ref(''), end = ref(''), keyword = ref(''), validation = ref('')
const submitted = ref<LogQuery | null>(null)
const query = useQuery({ queryKey: ['logs', submitted], queryFn: () => queryLogs(submitted.value!), enabled: computed(() => submitted.value !== null) })
function search() {
  const prior = submitted.value
  const from = Date.parse(prior && start.value === localInputTime(prior.start) ? prior.start : start.value)
  const to = Date.parse(prior && end.value === localInputTime(prior.end) ? prior.end : end.value)
  validation.value = ''
  if (!Number.isFinite(from) || !Number.isFinite(to) || to <= from || to - from > 86400000) { validation.value = '时间范围须递增且不超过 24 小时'; return }
  const next = { service: service.value, instance: instance.value, start: new Date(from).toISOString(), end: new Date(to).toISOString(), keyword: keyword.value, offset: 0 }
  if (JSON.stringify(next) === JSON.stringify(submitted.value)) void query.refetch()
  else submitted.value = next
}
function page(offset: number) { if (submitted.value) submitted.value = { ...submitted.value, offset } }
watch(useObservationQuery(), scope => {
  submitted.value = null
  service.value = queryText(scope.service); instance.value = queryText(scope.instance)
  start.value = localInputTime(scope.start); end.value = localInputTime(scope.end)
  keyword.value = queryText(scope.keyword); validation.value = ''
  if (!scope.service && !scope.start && !scope.end) return
  if (!/^[a-zA-Z0-9._:-]{1,128}$/.test(service.value)) { validation.value = '证据导航中的服务无效'; return }
  const from = queryText(scope.start), to = queryText(scope.end)
  const lower = Date.parse(from), upper = Date.parse(to)
  if (!Number.isFinite(lower) || !Number.isFinite(upper) || upper <= lower || upper - lower > 86400000) {
    validation.value = '时间范围须递增且不超过 24 小时'; return
  }
  // Display-only local values lose offsets during DST overlap; never round-trip saved instants through them.
  submitted.value = { service: service.value, instance: instance.value, start: from, end: to, keyword: keyword.value, offset: 0 }
}, { immediate: true })
</script>
<template>
  <header><h1>日志查询</h1><p class="help">读取已接入的数据。空结果不代表系统正常，也可能是入库尚未完成或关联标识缺失。</p></header>
  <section class="panel">
    <h2>筛选观测窗口</h2><p class="help">按本地时区输入，保存和查询使用 UTC；每页最多 100 条。</p>
    <form @submit.prevent="search">
      <div class="time-range"><label>服务<input v-model="service" required maxlength="128" placeholder="order-service" /></label><label>实例（可选）<input v-model="instance" maxlength="128" /></label></div>
      <div class="time-range"><label>开始时间<input v-model="start" required type="datetime-local" /></label><label>结束时间<input v-model="end" required type="datetime-local" /></label></div>
      <label>消息关键字（可选）<input v-model="keyword" maxlength="256" placeholder="例如 connection acquisition timeout" /></label>
      <p v-if="validation" role="alert" class="error">{{ validation }}</p>
      <PendingButton :pending="query.isFetching.value" reason="正在读取日志，请等待查询结束">查询日志</PendingButton>
    </form>
  </section>
  <section class="panel log-results" aria-live="polite">
    <h2>观测记录</h2><p class="help">按发生时间倒序。Trace ID 缺失的日志标为未关联，不推断调用关系。</p>
    <p v-if="query.isFetching.value" role="status">正在查询…</p>
    <div v-else-if="query.error.value" role="alert" class="error">{{ query.error.value.message }} <Button variant="outline" @click="query.refetch()">重试</Button></div>
    <div v-else-if="!submitted" class="empty"><FileSearch :size="32" /><p>选择服务和时间范围，查询已接入的日志。</p></div>
    <div v-else-if="!query.data.value?.rows.length" class="empty"><FileSearch :size="32" /><p>该窗口暂无日志，可稍后刷新或调整筛选条件。</p><Button variant="outline" @click="query.refetch()">刷新</Button></div>
    <ol v-else class="task-list">
      <li v-for="log in query.data.value.rows" :key="`${log.service}:${log.timestamp}:${log.eventId}`" class="log-record">
        <div class="section-heading"><strong>{{ log.instance }}</strong><span class="badge">{{ log.severity }}</span></div>
        <time>{{ new Date(log.timestamp).toLocaleString() }}</time><pre>{{ log.message }}</pre>
        <p class="help">Trace：{{ log.traceId ?? '未关联' }} · Span：{{ log.spanId ?? '暂无' }}</p>
        <details><summary>查看完整记录标识</summary><p>{{ log.eventId }}</p></details>
      </li>
    </ol>
    <div v-if="submitted && query.data.value" class="pagination">
      <Button v-if="submitted.offset > 0" variant="outline" @click="page(Math.max(0, submitted.offset - 100))">上一页</Button>
      <Button v-if="query.data.value.nextOffset !== null" variant="outline" @click="page(query.data.value.nextOffset)">下一页</Button>
      <p v-else-if="query.data.value.hasMore" class="help">已达到翻页上限，请缩小时间范围。</p>
    </div>
  </section>
</template>
