<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { useQueryClient } from '@tanstack/vue-query'
import { Activity, Bell, ClipboardList, FileSearch, ChartNoAxesCombined, Workflow, Network, BookOpen, Send, Settings, Tags, LogOut } from 'lucide-vue-next'
import { errorText } from './shared/api/client'
import { useSession } from './features/session/store'

const session = useSession(), router = useRouter(), client = useQueryClient(), error = ref('')
async function logout() {
  try { await session.logout(); client.clear(); await router.replace('/login') }
  catch (e) { error.value = errorText(e) || '退出失败，请重试' }
}
</script>
<template>
  <div class="h-screen flex overflow-hidden max-[650px]:flex-col max-[650px]:h-auto max-[650px]:overflow-visible">
    <aside class="w-[220px] shrink-0 h-full bg-surface border-r border-border px-3 py-3 flex flex-col gap-1.5 overflow-hidden max-[650px]:w-full max-[650px]:h-auto max-[650px]:border-r-0 max-[650px]:border-b max-[650px]:p-3">
      <RouterLink to="/tasks" class="shrink-0 text-foreground no-underline font-semibold flex gap-2 items-center text-[0.9375rem] tracking-tight px-2.5 py-1.5 rounded-md hover:bg-muted-surface focus-visible:outline-none focus-visible:shadow-focus [&_svg]:text-primary [&_svg]:shrink-0 [&_span]:text-[10px] [&_span]:font-semibold [&_span]:tracking-wider [&_span]:uppercase [&_span]:text-primary [&_span]:bg-badge-subtle [&_span]:border [&_span]:border-badge-border [&_span]:px-1.5 [&_span]:py-0.5 [&_span]:rounded [&_span]:ml-auto">
        <Activity :size="18" />
        脉策
        <span>RCAgent</span>
      </RouterLink>
      <div class="h-px bg-border-subtle my-1 shrink-0" />
      <nav
        v-if="session.username"
        class="flex-1 min-h-0 overflow-y-auto overflow-x-hidden flex flex-col gap-0.5 pr-0.5 [&_a]:shrink-0 [&_a]:whitespace-nowrap [&_a]:flex [&_a]:items-center [&_a]:gap-2.5 [&_a]:text-secondary [&_a]:no-underline [&_a]:rounded-md [&_a]:px-2.5 [&_a]:py-1.5 [&_a]:text-[0.8125rem] [&_a]:font-medium [&_a]:transition-colors [&_a_svg]:text-tertiary [&_a_svg]:shrink-0 [&_a:hover]:text-foreground [&_a:hover]:bg-muted-surface [&_a:hover_svg]:text-foreground [&_a[aria-current=page]]:text-primary [&_a[aria-current=page]]:bg-selected [&_a[aria-current=page]]:font-semibold [&_a[aria-current=page]_svg]:text-primary"
      >
        <RouterLink to="/alerts"><Bell :size="16" />告警归档</RouterLink>
        <RouterLink to="/tasks"><ClipboardList :size="16" />诊断任务</RouterLink>
        <RouterLink to="/logs"><FileSearch :size="16" />日志查询</RouterLink>
        <RouterLink to="/metrics"><ChartNoAxesCombined :size="16" />指标查询</RouterLink>
        <RouterLink to="/traces"><Workflow :size="16" />调用链查询</RouterLink>
        <RouterLink to="/evidence"><Network :size="16" />关联与拓扑</RouterLink>
        <div class="h-px bg-border-subtle my-1.5 shrink-0" />
        <RouterLink to="/knowledge"><BookOpen :size="16" />知识库</RouterLink>
        <RouterLink to="/deliveries"><Send :size="16" />出站投递</RouterLink>
        <RouterLink to="/configuration"><Settings :size="16" />诊断配置</RouterLink>
        <RouterLink to="/aliases"><Tags :size="16" />别名与业务域</RouterLink>
      </nav>
      <div v-if="session.username" class="mt-auto pt-2 border-t border-border-subtle flex items-center justify-between gap-2 px-1.5 text-xs font-medium text-secondary shrink-0 max-[650px]:mt-2">
        <span class="truncate font-mono text-foreground">{{ session.username }}</span>
        <button
          type="button"
          class="inline-flex items-center gap-1 px-2 py-1 rounded text-xs text-secondary hover:text-foreground hover:bg-muted-surface cursor-pointer border border-transparent hover:border-border transition-colors shrink-0"
          title="退出登录"
          @click="logout"
        >
          <LogOut :size="13" aria-hidden="true" />退出
        </button>
      </div>
    </aside>
    <main class="flex-1 min-w-0 h-full overflow-y-auto flex flex-col bg-muted max-[650px]:h-auto max-[650px]:overflow-y-visible">
      <p v-if="error" role="alert" class="m-3 mb-0 text-danger bg-danger-subtle border border-danger-border rounded-md px-3 py-2 text-xs font-medium flex items-center justify-between gap-2 shrink-0">{{ error }}</p>
      <RouterView />
    </main>
  </div>
</template>
