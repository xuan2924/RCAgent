<script setup lang="ts">
import { ref, watch, toRaw } from 'vue'
import { useQuery, useMutation, useQueryClient } from '@tanstack/vue-query'
import { approvals, type ToolPolicy } from '../api/approvals'
import Button from './ui/button/Button.vue'
import PendingButton from './PendingButton.vue'
const client = useQueryClient(), form = ref<ToolPolicy>(), saved = ref(false)
const query = useQuery({ queryKey: ['tool-policy'], queryFn: approvals.policy })
watch(query.data, value => { if (value && !form.value) form.value = structuredClone(toRaw(value)) }, { immediate: true })
const save = useMutation({ mutationFn: () => approvals.configure(form.value!), onMutate: () => { saved.value = false },
  onSuccess: result => { client.setQueryData(['tool-policy'], result); saved.value = true } })
</script>
<template>
  <section class="panel detail" aria-label="工具审批策略">
    <h2>工具审批策略</h2><p class="help">仅影响下一次运行。自动允许仍受角色权限、任务范围和预算约束；未实现能力始终拒绝。审批不能授权宿主机命令或任意真实修复。</p>
    <p v-if="query.isPending.value" role="status">正在读取策略…</p>
    <p v-else-if="query.error.value" role="alert" class="error">{{ query.error.value.message }} <Button variant="outline" @click="query.refetch()">重试</Button></p>
    <form v-else-if="form" class="detail" @submit.prevent="save.mutate()">
      <label v-for="(_, tool) in form.tools" :key="tool">{{ tool }}
        <select v-model="form.tools[tool]"><option v-if="tool !== 'workspace'" value="AUTO">自动允许</option><option value="CONFIRM">人工确认</option><option value="DENY">拒绝</option></select>
      </label>
      <p class="help">workspace 最低要求人工确认；服务端会将任何 AUTO 配置提升为 CONFIRM，仍需部署端显式启用隔离执行器。</p>
      <label>审批等待上限（秒）<input v-model.number="form.approvalSeconds" type="number" min="5" max="600" required /></label>
      <p class="help">等待不暂停父任务总超时；取消或失效租约使旧申请不可执行。等待中重启后不会自动重放该次审批。</p>
      <p v-if="save.error.value" role="alert" class="error">{{ save.error.value.message }}</p>
      <p v-if="saved" role="status">策略已保存，下次运行生效。</p>
      <PendingButton :pending="save.isPending.value" reason="正在保存审批策略" type="submit">保存工具策略</PendingButton>
    </form>
  </section>
</template>
