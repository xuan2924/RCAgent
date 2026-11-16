<script setup lang="ts">
import { ref, watch, toRaw } from 'vue'
import { useMutation, useQuery, useQueryClient } from '@tanstack/vue-query'
import { agent, type AgentSettings } from '../api/agent'
import Button from '../components/ui/button/Button.vue'
import PendingButton from '../components/PendingButton.vue'
const client = useQueryClient(), form = ref<AgentSettings>(), saved = ref(false)
const query = useQuery({ queryKey: ['agent-configuration'], queryFn: agent.configuration })
watch(query.data, value => { if (value && !form.value) form.value = structuredClone(toRaw(value.settings)) }, { immediate: true })
const save = useMutation({ mutationFn: () => agent.configure(form.value!), onMutate: () => { saved.value = false },
  onSuccess: result => { client.setQueryData(['agent-configuration'], result); saved.value = true } })
</script>
<template>
  <header><h1>诊断配置</h1><p class="help">调整主 Agent 的模型与执行限制。修改仅影响下一次运行，已有运行使用开始时的配置。</p></header>
  <p v-if="query.isPending.value" role="status">正在读取配置…</p>
  <p v-else-if="query.error.value" role="alert" class="error">{{ query.error.value.message }} <Button variant="outline" @click="query.refetch()">重试</Button></p>
  <form v-else-if="form" class="panel detail" @submit.prevent="save.mutate()">
    <h2>模型与提示词</h2>
    <p class="notice">模型密钥：{{ query.data.value?.keyConfigured ? '已配置' : '未配置' }}。请在服务环境设置 RCAGENT_MODEL_API_KEY；页面不保存或回显密钥。对话模型不代表已具备 Embedding 能力。</p>
    <label>模型名称<input v-model="form.model" required maxlength="128" pattern="[a-zA-Z0-9._:-]+" /></label>
    <p class="help">默认 deepseek-chat；模型地址由部署环境管理。</p>
    <label>诊断提示词<textarea v-model="form.prompt" required maxlength="8000" rows="5" /></label>
    <p class="help">追加诊断风格与检查建议；不能改变服务器权限、证据引用或报告格式规则。</p>
    <h2>运行预算</h2><p class="help">达到预算会明确失败，不会静默丢弃证据。字符预算不是精确 token 或费用上限。</p>
    <div class="time-range">
      <label>最多模型轮次<input v-model.number="form.limits.rounds" type="number" min="1" max="32" required /></label>
      <label>最多工具调用<input v-model.number="form.limits.toolCalls" type="number" min="1" max="64" required /></label>
      <label>上下文字符上限<input v-model.number="form.limits.contextCharacters" type="number" min="1000" max="200000" required /></label>
      <label>单轮响应字符上限<input v-model.number="form.limits.responseCharacters" type="number" min="1000" max="32000" required /></label>
    </div>
    <p class="help">模型单次请求最多 30 秒、4096 输出 token；任务总超时由部署调度配置控制。</p>
    <p v-if="save.error.value" class="error" role="alert">{{ save.error.value.message }}</p>
    <p v-if="saved" role="status">配置已保存，下次运行生效。</p>
    <PendingButton :pending="save.isPending.value" reason="正在保存配置" type="submit">保存配置</PendingButton>
  </form>
</template>
