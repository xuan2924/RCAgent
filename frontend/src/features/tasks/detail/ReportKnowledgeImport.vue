<script setup lang="ts">
import { ref, watch } from 'vue'
import { useMutation, useQueryClient } from '@tanstack/vue-query'
import { knowledge } from '../../knowledge/api'
import { errorText } from '../../../shared/api/client'
import PendingButton from '../../../shared/ui/PendingButton.vue'
import {
  itemCard, noticeBox, formStack, fieldLabel, fieldInput,
  checkboxLabel, checkboxInput, detailsBox, summaryTrigger,
} from '../../../shared/ui/recipes'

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
  <details :class="[itemCard(), detailsBox]" class="w-full mt-1">
    <summary :class="summaryTrigger" class="text-xs font-medium">沉淀为知识库案例</summary>
    <form :class="formStack" class="mt-2" @submit.prevent="save.mutate()">
      <label :class="fieldLabel">知识标题<input :class="fieldInput" v-model="title" required maxlength="200" placeholder="输入案例标题" /></label>
      <label :class="checkboxLabel"><input :class="checkboxInput" v-model="confirmed" type="checkbox" />确认将此报告作为历史案例入库</label>
      <p v-if="errorText(save.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">{{ errorText(save.error.value) }}</p>
      <p v-if="save.isSuccess.value" role="status" :class="noticeBox({ tone: 'info' })">已存入知识库</p>
      <PendingButton :pending="save.isPending.value || !confirmed" :reason="!confirmed ? '请勾选确认后入库' : '正在写入知识库'" type="submit">确认入库</PendingButton>
    </form>
  </details>
</template>
