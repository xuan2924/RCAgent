<script setup lang="ts">
import type { Recommendation } from '../../api/agent'
import { itemCard, subTitle, itemTitle, bodyText, codeBlock, detailsBox, summaryTrigger } from '../../components/ui/recipes'

defineProps<{ items: Recommendation[] }>()
</script>
<template>
  <div>
    <h3 :class="subTitle">处置建议与风险</h3>
    <p v-if="!items.length" class="text-xs text-tertiary m-0">暂无建议</p>
    <div v-else class="flex flex-col gap-2">
      <article v-for="(item, i) in items" :key="i" :class="itemCard()">
        <h4 :class="itemTitle" class="mt-0">{{ item.action }}</h4>
        <p :class="bodyText" class="text-secondary">风险：{{ item.risk }}</p>
        <p :class="bodyText" class="text-secondary">目标：{{ item.target ?? '-' }}</p>
        <template v-if="item.steps?.length">
          <h4 :class="itemTitle">排查步骤</h4>
          <ol class="text-xs text-foreground pl-4 my-1 space-y-0.5">
            <li v-for="(step, j) in item.steps" :key="j">{{ step }}</li>
          </ol>
        </template>
        <template v-if="item.preconditions?.length">
          <h4 :class="itemTitle">前置条件</h4>
          <ul class="text-xs text-secondary pl-4 my-1 space-y-0.5">
            <li v-for="(condition, j) in item.preconditions" :key="j">{{ condition }}</li>
          </ul>
        </template>
        <details :class="detailsBox" v-if="item.commandExamples?.length">
          <summary :class="summaryTrigger" class="text-xs">参考命令示例</summary>
          <pre v-for="(command, j) in item.commandExamples" :key="j" :class="codeBlock">{{ command }}</pre>
        </details>
        <p v-if="item.rollback" :class="bodyText" class="text-secondary mt-1">回滚：{{ item.rollback }}</p>
      </article>
    </div>
  </div>
</template>
