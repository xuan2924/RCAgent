<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { useQueryClient } from '@tanstack/vue-query'
import { Activity, ClipboardList, FileSearch, ChartNoAxesCombined, Workflow, Network, Bell, BookOpen, Settings } from 'lucide-vue-next'
import { useSession } from './stores/session'
import Button from './components/ui/button/Button.vue'
const session = useSession(), router = useRouter(), client = useQueryClient(), error = ref('')
async function logout() {
  try { await session.logout(); client.clear(); await router.replace('/login') }
  catch (e) { error.value = e instanceof Error ? e.message : '退出失败，请重试' }
}
</script>
<template>
  <div class="app-shell">
    <aside class="sidebar">
      <RouterLink to="/tasks" class="brand">
        <Activity :size="20" />
        脉策
        <span>RCAgent</span>
      </RouterLink>
      <p class="help">运维诊断工作区</p>
      <nav v-if="session.username">
        <RouterLink to="/alerts"><Bell :size="18" />告警归档</RouterLink>
        <RouterLink to="/tasks"><ClipboardList :size="18" />诊断任务</RouterLink>
        <RouterLink to="/logs"><FileSearch :size="18" />日志查询</RouterLink>
        <RouterLink to="/metrics"><ChartNoAxesCombined :size="18" />指标查询</RouterLink>
        <RouterLink to="/traces"><Workflow :size="18" />调用链查询</RouterLink>
        <RouterLink to="/evidence"><Network :size="18" />关联与拓扑</RouterLink>
        <RouterLink to="/knowledge"><BookOpen :size="18" />知识库</RouterLink>
        <RouterLink to="/configuration"><Settings :size="18" />诊断配置</RouterLink>
      </nav>
      <div v-if="session.username" class="account">
        <span>{{ session.username }}</span>
        <Button variant="outline" @click="logout">退出</Button>
      </div>
    </aside>
    <main>
      <p v-if="error" role="alert" class="error">{{ error }}</p>
      <RouterView />
    </main>
  </div>
</template>
