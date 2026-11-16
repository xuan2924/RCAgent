<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { verification } from '../api/remediation'
import Button from './ui/button/Button.vue'
const props = defineProps<{ taskId: string }>()
const checks = useQuery({ queryKey: ['verifications', () => props.taskId], queryFn: () => verification.list(props.taskId), refetchInterval: 5000 })
const verdicts = { SIMULATED_RECOVERED: '模拟恢复成功', NOT_RECOVERED: '未恢复', INSUFFICIENT_DATA: '数据不足' }
const states = { WAITING: '等待观察窗口与入库宽限期', CHECKING: '正在查询观测', COMPLETE: '校验已完成' }
</script>
<template>
  <section class="panel detail" aria-label="模拟恢复校验">
    <h2>模拟恢复校验</h2>
    <p class="help">查询正常采集通道的指标，核对源版本、请求增量、错误比例与连接池压力。动作执行成功不等于恢复成功；模拟结果不证明真实环境修复。</p>
    <p v-if="checks.isPending.value" role="status">正在读取校验记录…</p>
    <p v-else-if="checks.error.value" role="alert" class="error">{{ checks.error.value.message }} <Button variant="outline" @click="checks.refetch()">重试</Button></p>
    <p v-else-if="!checks.data.value?.length" class="notice">暂无恢复校验。确定执行成功的模拟动作会自动登记观察窗口；不确定动作不会被当作已恢复。</p>
    <article v-for="check in checks.data.value ?? []" :key="check.actionId" class="log-record">
      <h3>{{ check.verdict ? verdicts[check.verdict] : states[check.state] }}</h3>
      <p class="help">动作 {{ check.actionId }} · 源 {{ check.sourceEpoch }} / {{ check.revision }}</p>
      <p>观测范围 [{{ check.start }}, {{ check.end }})</p>
      <p class="help">最早查询时间：{{ check.evaluateAfter }}；完成：{{ check.checkedAt ?? '暂无' }}</p>
      <p v-if="check.reason">依据：{{ check.reason }}</p>
      <details><summary>本次判定条件</summary><pre class="evidence-message">{{ check.criteria }}</pre></details>
      <details v-if="check.observations"><summary>查询观测值（不是预设结论）</summary><pre class="evidence-message">{{ check.observations }}</pre></details>
    </article>
  </section>
</template>
