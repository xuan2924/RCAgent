<script setup lang="ts">
import { ref } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { useRouter } from 'vue-router'
import { ClipboardList } from 'lucide-vue-next'
import { tasks, statusLabel } from '../api/tasks'
import TaskForm from '../components/TaskForm.vue'
import Button from '../components/ui/button/Button.vue'
const router = useRouter(), before = ref<string>()
const query = useQuery({ queryKey: ['tasks', before], queryFn: () => tasks.list(before.value), refetchInterval: 5000 })
</script>
<template>
  <header><h1>诊断工作台</h1><p class="help">从现象出发，保留可追溯的调查记录。</p></header>
  <div class="workspace">
    <TaskForm @created="id => router.push(`/tasks/${id}`)" />
    <section class="panel records">
      <div class="section-heading"><div><h2>任务记录</h2><p class="help">待执行不是已诊断；以持久化状态为准。</p></div><Button variant="outline" @click="query.refetch()">刷新</Button></div>
      <p v-if="query.isPending.value" role="status">正在读取任务…</p>
      <p v-else-if="query.error.value" class="error" role="alert">{{ query.error.value.message }}</p>
      <div v-else-if="!query.data.value?.length" class="empty"><ClipboardList :size="32" /><p>暂无任务，创建一次诊断开始记录。</p></div>
      <ul v-else class="task-list">
        <li v-for="task in query.data.value" :key="task.id">
          <RouterLink :to="`/tasks/${task.id}`" class="task-link"><strong>{{ task.service }}</strong><span class="badge">{{ statusLabel(task.status) }}</span><p>{{ task.symptom }}</p><small>{{ new Date(task.createdAt).toLocaleString() }}</small></RouterLink>
        </li>
      </ul>
      <div class="pagination"><Button v-if="before" variant="outline" @click="before = undefined">返回最新</Button><Button v-if="query.data.value?.length === 20" variant="outline" @click="before = query.data.value.at(-1)?.id">更早的任务</Button></div>
    </section>
  </div>
</template>
