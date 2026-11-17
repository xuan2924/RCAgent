<script setup lang="ts">
import { ref, watch } from 'vue'
import { useMutation, useQueryClient } from '@tanstack/vue-query'
import { knowledge } from '../api/knowledge'
import PendingButton from './PendingButton.vue'
import {
  itemCard, noticeBox, formStack, fieldLabel, fieldInput,
  checkboxLabel, checkboxInput, bodyText, helpText, detailsBox, summaryTrigger,
} from './ui/recipes'

const props = defineProps<{ taskId: string; runId: string }>()
const title = ref(''), confirmed = ref(false), client = useQueryClient()
watch(() => [title.value, props.taskId, props.runId], () => { confirmed.value = false }, { flush: 'sync' })
const save = useMutation({
  mutationFn: () => knowledge.report(props.taskId, props.runId, title.value, confirmed.value),
  onSuccess: () => {
    confirmed.value = false
    void client.invalidateQueries({ queryKey: ['knowledge'] })
    void client.invalidateQueries({ queryKey: ['embedding'] })
  },
})
</script>
<template>
  <details :class="[itemCard(), detailsBox]">
    <summary :class="summaryTrigger">将此已发布报告显式入库</summary>
    <p :class="helpText">保存报告不等于写入知识库。请核对结论、来源和敏感信息；服务端绑定当前显示的报告运行，并记录真实管理员。</p>
    <form :class="formStack" @submit.prevent="save.mutate()">
      <label :class="fieldLabel">知识标题<input :class="fieldInput" v-model="title" required maxlength="200" /></label>
      <label :class="checkboxLabel"><input :class="checkboxInput" v-model="confirmed" type="checkbox" />确认将此报告作为历史知识参考</label>
      <p v-if="save.error.value" role="alert" :class="noticeBox({ tone: 'danger' })">{{ save.error.value.message }}</p>
      <p :class="bodyText" v-if="save.isSuccess.value" role="status">报告已入库，可在基础配置页或知识库中管理；不代表根因已被真实环境证实。</p>
      <PendingButton :pending="save.isPending.value || !confirmed" :reason="!confirmed ? '请先核对报告并勾选确认' : '正在确认报告入库'" type="submit">确认报告入库</PendingButton>
    </form>
  </details>
</template>
