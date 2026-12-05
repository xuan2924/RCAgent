<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useMutation, useQuery, useQueryClient } from '@tanstack/vue-query'
import { reportFeedback } from './api/report-feedback'
import { errorText } from '../../../shared/api/client'
import { useSession } from '../../session/store'
import PendingButton from '../../../shared/ui/PendingButton.vue'
import StatusBadge from '../../../shared/ui/StatusBadge.vue'
import Button from '../../../shared/ui/button/Button.vue'
import {
  bodyText, checkboxInput, checkboxLabel, emptyState, fieldLabel, fieldTextarea,
  formStack, itemCard, noticeBox, sectionHeader, sectionTitle,
} from '../../../shared/ui/recipes'
import { formatCompactDateTime } from '../../../shared/utils/format'

const props = defineProps<{ taskId: string }>()
const session = useSession()
const client = useQueryClient()

const query = useQuery({
  queryKey: ['report-feedback', () => props.taskId],
  queryFn: ({ signal }) => reportFeedback.list(props.taskId, signal),
})

const own = computed(() => query.data.value?.find(item => item.submittedBy === session.username) ?? null)
const accurate = ref(true)
const actualRootCause = ref('')
const note = ref('')

watch(own, value => {
  accurate.value = value?.accurate ?? true
  actualRootCause.value = value?.actualRootCause ?? ''
  note.value = value?.note ?? ''
}, { immediate: true })

const save = useMutation({
  mutationFn: () => reportFeedback.submit(props.taskId, {
    accurate: accurate.value,
    actualRootCause: actualRootCause.value.trim() || undefined,
    note: note.value.trim() || undefined,
  }),
  onSuccess: () => { void client.invalidateQueries({ queryKey: ['report-feedback', props.taskId] }) },
})

watch([accurate, actualRootCause, note], () => {
  if (save.isSuccess.value) save.reset()
})
</script>
<template>
  <section
    class="bg-surface border border-border rounded-lg p-4 flex flex-col gap-3"
    aria-label="报告准度反馈"
  >
    <div :class="sectionHeader" class="mb-0">
      <h2 :class="sectionTitle">人工准度反馈</h2>
      <span class="text-xs text-tertiary">反馈独立保存，不修改报告内容</span>
    </div>

    <p v-if="query.isPending.value" class="text-xs text-secondary m-0" role="status">正在读取反馈…</p>
    <div v-else-if="errorText(query.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">
      <span>{{ errorText(query.error.value) }}</span>
      <Button variant="outline" @click="query.refetch()">重试</Button>
    </div>
    <template v-else>
      <div v-if="!query.data.value?.length" :class="emptyState">
        <p class="m-0 text-xs">暂无反馈</p>
      </div>
      <ul v-else class="list-none p-0 m-0 flex flex-col gap-2">
        <li v-for="item in query.data.value" :key="item.id" :class="itemCard()">
          <div class="flex flex-wrap items-center gap-2">
            <StatusBadge :tone="item.accurate ? 'success' : 'warning'" :dot="false">
              {{ item.accurate ? '准确' : '不准确' }}
            </StatusBadge>
            <span v-if="item.submittedBy === session.username" class="text-[11px] font-medium text-primary">我的反馈</span>
            <span class="text-xs text-secondary">{{ item.submittedBy }}</span>
            <time :datetime="item.submittedAt" :title="item.submittedAt">提交于 {{ formatCompactDateTime(item.submittedAt) }}</time>
            <span
              v-if="item.updatedAt !== item.submittedAt"
              class="text-[11px] text-tertiary"
              :title="item.updatedAt"
            >更新于 {{ formatCompactDateTime(item.updatedAt) }}</span>
          </div>
          <p v-if="item.actualRootCause" :class="bodyText" class="mt-1.5">
            <strong class="font-medium text-foreground">实际根因：</strong>{{ item.actualRootCause }}
          </p>
          <p v-if="item.note" :class="bodyText">
            <strong class="font-medium text-foreground">备注：</strong>{{ item.note }}
          </p>
        </li>
      </ul>

      <form :class="formStack" class="pt-1 border-t border-border-subtle mt-1" @submit.prevent="save.mutate()">
        <fieldset class="border-0 p-0 m-0 flex flex-wrap items-center gap-2">
          <legend :class="fieldLabel" class="w-full mb-1">报告是否准确</legend>
          <label :class="checkboxLabel">
            <input v-model="accurate" type="radio" name="report-feedback-accurate" :value="true" :class="checkboxInput" />
            准确
          </label>
          <label :class="checkboxLabel">
            <input v-model="accurate" type="radio" name="report-feedback-accurate" :value="false" :class="checkboxInput" />
            不准确
          </label>
        </fieldset>
        <label :class="fieldLabel">
          实际根因（可选）
          <textarea
            v-model="actualRootCause"
            :class="fieldTextarea"
            maxlength="4000"
            placeholder="填写你确认的实际根因"
          />
        </label>
        <label :class="fieldLabel">
          备注（可选）
          <textarea v-model="note" :class="fieldTextarea" maxlength="4000" placeholder="补充说明或判断依据" />
        </label>
        <p v-if="errorText(save.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">{{ errorText(save.error.value) }}</p>
        <p v-if="save.isSuccess.value" role="status" :class="noticeBox({ tone: 'info' })">反馈已保存</p>
        <PendingButton :pending="save.isPending.value" reason="正在保存反馈" type="submit">
          {{ own ? '更新反馈' : '提交反馈' }}
        </PendingButton>
      </form>
    </template>
  </section>
</template>
