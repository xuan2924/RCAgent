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
  <div class="grid grid-cols-[236px_minmax(0,1fr)] h-screen overflow-hidden max-[650px]:grid-cols-[1fr] max-[650px]:h-auto max-[650px]:overflow-visible">
    <aside class="[background:rgba(255,255,255,0.92)] [backdrop-filter:blur(16px)] [border-right:1px_solid_var(--color-border)] p-[1.15rem_0.85rem] flex flex-col gap-2 h-screen overflow-y-auto shrink-[0] max-[650px]:static max-[650px]:h-auto max-[650px]:[border-right:none] max-[650px]:[border-bottom:1px_solid_var(--color-border)] max-[650px]:p-[0.85rem]">
      <RouterLink to="/tasks" class="text-foreground [text-decoration:none] font-bold [transition:background-color_0.2s_var(--ease-out-expo)] [&:hover]:text-foreground [&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary flex gap-2 items-center text-[1.0625rem] tracking-[-0.025em] p-[0.35rem_0.6rem] rounded-lg [&:hover]:bg-muted-surface [&_svg]:text-primary [&_svg]:shrink-[0] [&_span]:text-[0.625rem] [&_span]:font-semibold [&_span]:tracking-[0.04em] [&_span]:uppercase [&_span]:text-primary [&_span]:bg-badge-subtle [&_span]:border [&_span]:border-badge-border [&_span]:p-[0.1rem_0.4rem] [&_span]:rounded-full [&_span]:ml-auto">
        <Activity :size="20" />
        脉策
        <span>RCAgent</span>
      </RouterLink>
      <p class="m-[0_0_0.65rem] leading-[1.55] [&:last-child]:mb-0 [header_&]:mb-0 [header_&]:text-[0.8125rem] [aside>&]:p-[0_0.6rem] [aside>&]:m-[-0.15rem_0_0.35rem] [aside>&]:text-[0.725rem] [aside>&]:text-tertiary text-secondary text-[length:var(--text-help)] max-w-[82ch] max-[650px]:[aside>&]:hidden">运维诊断工作区</p>
      <nav class="flex flex-col gap-[0.2rem] [&_a]:flex [&_a]:items-center [&_a]:gap-[0.6rem] [&_a]:text-secondary [&_a]:bg-transparent [&_a]:[border:1px_solid_transparent] [&_a]:rounded-[0.45rem] [&_a]:p-[0.45rem_0.65rem] [&_a]:text-[0.8125rem] [&_a]:font-medium [&_a]:[transition:all_0.18s_var(--ease-out-expo)] [&_a_svg]:text-tertiary [&_a_svg]:shrink-[0] [&_a_svg]:[transition:color_0.18s_var(--ease-out-expo),transform_0.18s_var(--ease-out-expo)] [&_a:hover]:text-foreground [&_a:hover]:bg-muted-surface [&_a:hover_svg]:text-foreground [&_a[aria-current=page]]:text-primary [&_a[aria-current=page]]:bg-selected [&_a[aria-current=page]]:border-badge-border [&_a[aria-current=page]]:font-semibold [&_a[aria-current=page]]:shadow-[0_1px_2px_rgba(79,70,229,0.06)] [&_a[aria-current=page]_svg]:text-primary" v-if="session.username">
        <RouterLink class="text-primary [text-decoration:none] font-medium [transition:color_0.18s_var(--ease-out-expo),opacity_0.18s_var(--ease-out-expo)] [&:hover]:text-primary-hover [&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary" to="/alerts"><Bell :size="18" />告警归档</RouterLink>
        <RouterLink class="text-primary [text-decoration:none] font-medium [transition:color_0.18s_var(--ease-out-expo),opacity_0.18s_var(--ease-out-expo)] [&:hover]:text-primary-hover [&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary" to="/tasks"><ClipboardList :size="18" />诊断任务</RouterLink>
        <RouterLink class="text-primary [text-decoration:none] font-medium [transition:color_0.18s_var(--ease-out-expo),opacity_0.18s_var(--ease-out-expo)] [&:hover]:text-primary-hover [&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary" to="/logs"><FileSearch :size="18" />日志查询</RouterLink>
        <RouterLink class="text-primary [text-decoration:none] font-medium [transition:color_0.18s_var(--ease-out-expo),opacity_0.18s_var(--ease-out-expo)] [&:hover]:text-primary-hover [&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary" to="/metrics"><ChartNoAxesCombined :size="18" />指标查询</RouterLink>
        <RouterLink class="text-primary [text-decoration:none] font-medium [transition:color_0.18s_var(--ease-out-expo),opacity_0.18s_var(--ease-out-expo)] [&:hover]:text-primary-hover [&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary" to="/traces"><Workflow :size="18" />调用链查询</RouterLink>
        <RouterLink class="text-primary [text-decoration:none] font-medium [transition:color_0.18s_var(--ease-out-expo),opacity_0.18s_var(--ease-out-expo)] [&:hover]:text-primary-hover [&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary" to="/evidence"><Network :size="18" />关联与拓扑</RouterLink>
        <RouterLink class="text-primary [text-decoration:none] font-medium [transition:color_0.18s_var(--ease-out-expo),opacity_0.18s_var(--ease-out-expo)] [&:hover]:text-primary-hover [&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary" to="/knowledge"><BookOpen :size="18" />知识库</RouterLink>
        <RouterLink class="text-primary [text-decoration:none] font-medium [transition:color_0.18s_var(--ease-out-expo),opacity_0.18s_var(--ease-out-expo)] [&:hover]:text-primary-hover [&:focus-visible]:[outline:none] [&:focus-visible]:shadow-focus [&:focus-visible]:border-primary" to="/configuration"><Settings :size="18" />诊断配置</RouterLink>
      </nav>
      <div v-if="session.username" class="mt-auto p-[0.6rem_0.75rem] bg-muted border border-border-subtle rounded-[0.625rem] flex items-center justify-between gap-2 text-[0.78125rem] font-medium text-secondary max-[650px]:mt-0">
        <span>{{ session.username }}</span>
        <Button variant="outline" @click="logout">退出</Button>
      </div>
    </aside>
    <main class="h-screen overflow-y-auto p-[1.5rem_max(2rem,calc((100%_-_1440px)_/_2))_3.5rem] min-w-0 w-full max-[1100px]:p-5 max-[650px]:h-auto max-[650px]:overflow-y-visible max-[650px]:p-4">
      <p v-if="error" role="alert" class="m-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border rounded-lg p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem] wrap-anywhere">{{ error }}</p>
      <RouterView />
    </main>
  </div>
</template>
