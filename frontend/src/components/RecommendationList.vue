<script setup lang="ts">
import type { Recommendation } from '../api/agent'
defineProps<{ items: Recommendation[] }>()
</script>
<template>
  <h3>建议与风险</h3>
  <p class="help">建议及命令示例仅供核对，不代表执行授权。模拟动作须在独立面板确认。</p>
  <p v-if="!items.length" class="help">暂无建议。</p>
  <article v-for="(item, i) in items" :key="i" class="log-record">
    <h4>{{ item.action }}</h4><p>风险：{{ item.risk }}</p>
    <p>目标：{{ item.target ?? '历史报告未提供结构化目标' }}</p>
    <h4>步骤</h4><ol v-if="item.steps?.length"><li v-for="(step, j) in item.steps" :key="j">{{ step }}</li></ol><p v-else class="help">历史报告未提供结构化步骤。</p>
    <h4>前置条件</h4><ul v-if="item.preconditions?.length"><li v-for="(condition, j) in item.preconditions" :key="j">{{ condition }}</li></ul><p v-else class="help">历史报告未提供前置条件。</p>
    <details v-if="item.commandExamples?.length"><summary>查看命令示例（不会执行）</summary><pre v-for="(command, j) in item.commandExamples" :key="j" class="evidence-message">{{ command }}</pre></details>
    <p v-else class="help">没有命令示例；不据此自动生成命令。</p>
    <p>回滚：{{ item.rollback ?? '历史报告未提供回滚建议' }}</p>
  </article>
</template>
