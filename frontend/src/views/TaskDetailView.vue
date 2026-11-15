<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { useQuery } from '@tanstack/vue-query'
import { tasks, statusLabel } from '../api/tasks'
import Button from '../components/ui/button/Button.vue'
const route = useRoute(), id = computed(() => String(route.params.id))
const query = useQuery({ queryKey: ['task', id], queryFn: () => tasks.get(id.value) })
</script>
<template>
  <RouterLink to="/tasks">返回诊断工作台</RouterLink>
  <header><h1>诊断详情</h1><p class="help">任务状态与报告分别展示，不将未执行任务解释为无异常。</p></header>
  <p v-if="query.isPending.value" role="status">正在读取任务…</p>
  <p v-else-if="query.error.value" role="alert" class="error">{{ query.error.value.message }} <Button variant="outline" @click="query.refetch()">重试</Button></p>
  <section v-else-if="query.data.value" class="panel detail">
    <div class="section-heading"><h2>{{ query.data.value.service }}</h2><span class="badge">{{ statusLabel(query.data.value.status) }}</span></div>
    <dl><dt>任务 ID</dt><dd>{{ query.data.value.id }}</dd><dt>现象</dt><dd>{{ query.data.value.symptom }}</dd><dt>故障窗口 (UTC)</dt><dd>{{ query.data.value.start }} 至 {{ query.data.value.end }}</dd><dt>创建人</dt><dd>{{ query.data.value.createdBy }}</dd></dl>
    <p v-if="query.data.value.failure" role="alert" class="error">{{ query.data.value.failure }}</p>
    <div class="notice">{{ query.data.value.status === 'QUEUED' ? '此任务尚未执行，目前没有诊断结论或证据报告。' : '暂无报告。' }}</div>
  </section>
</template>
