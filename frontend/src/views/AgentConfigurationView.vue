<script setup lang="ts">
import { ref, watch, toRaw } from 'vue'
import { useMutation, useQuery, useQueryClient } from '@tanstack/vue-query'
import { TabsRoot, TabsList, TabsTrigger, TabsContent, TooltipProvider, TooltipRoot, TooltipTrigger, TooltipPortal, TooltipContent, TooltipArrow } from 'reka-ui'
import { Bot, ShieldCheck, Cpu, CheckCircle2, AlertTriangle } from 'lucide-vue-next'
import { agent, type AgentSettings } from '../api/agent'
import { errorText } from '../api/client'
import Button from '../components/ui/button/Button.vue'
import PendingButton from '../components/PendingButton.vue'
import ToolPolicyForm from '../components/ToolPolicyForm.vue'
import EmbeddingPanel from '../components/EmbeddingPanel.vue'
import HelpTip from '../components/HelpTip.vue'
import { fieldLabel, fieldInput, fieldTextarea, noticeBox } from '../components/ui/recipes'

const client = useQueryClient(), form = ref<AgentSettings>(), saved = ref(false)
const activeTab = ref('orchestration')

const query = useQuery({ queryKey: ['agent-configuration'], queryFn: ({ signal }) => agent.configuration(signal) })
watch(query.data, value => { if (value && !form.value) form.value = structuredClone(toRaw(value.settings)) }, { immediate: true })
const save = useMutation({
  mutationFn: () => agent.configure(form.value!),
  onMutate: () => { saved.value = false },
  onSuccess: result => { client.setQueryData(['agent-configuration'], result); saved.value = true },
})

</script>
<template>
  <div class="flex-1 flex flex-col min-w-0">
    <TabsRoot v-model="activeTab" class="flex-1 flex flex-col min-w-0">
      <header class="sticky top-0 z-30 px-4 h-12 bg-surface/95 backdrop-blur-md border-b border-border shadow-subtle flex items-center justify-between gap-4 shrink-0">
        <div class="flex items-center gap-4 h-full">
          <h1 class="m-0 text-sm font-semibold tracking-tight text-foreground shrink-0">诊断配置</h1>
          <div class="h-4 w-px bg-border" aria-hidden="true" />
          <TabsList class="flex items-center gap-5 h-full" aria-label="诊断配置分类">
            <TabsTrigger
              value="orchestration"
              class="h-full inline-flex items-center gap-1.5 text-xs font-medium border-0 border-b-2 border-transparent bg-transparent text-secondary cursor-pointer transition-colors hover:text-foreground data-[state=active]:border-primary data-[state=active]:text-primary"
            >
              <Bot :size="14" aria-hidden="true" />模型与编排
            </TabsTrigger>
            <TabsTrigger
              value="security"
              class="h-full inline-flex items-center gap-1.5 text-xs font-medium border-0 border-b-2 border-transparent bg-transparent text-secondary cursor-pointer transition-colors hover:text-foreground data-[state=active]:border-primary data-[state=active]:text-primary"
            >
              <ShieldCheck :size="14" aria-hidden="true" />安全与工具策略
            </TabsTrigger>
            <TabsTrigger
              value="embedding"
              class="h-full inline-flex items-center gap-1.5 text-xs font-medium border-0 border-b-2 border-transparent bg-transparent text-secondary cursor-pointer transition-colors hover:text-foreground data-[state=active]:border-primary data-[state=active]:text-primary"
            >
              <Cpu :size="14" aria-hidden="true" />语义检索
            </TabsTrigger>
          </TabsList>
        </div>
        <span class="hidden sm:inline text-[11px] text-tertiary">修改后下次运行生效</span>
      </header>

      <div class="flex-1 p-4 lg:p-6">
        <div class="max-w-4xl mx-auto">
          <TabsContent value="orchestration">
            <p class="text-xs text-secondary" v-if="query.isPending.value" role="status">正在读取配置…</p>
            <div v-else-if="errorText(query.error.value)" role="alert" :class="noticeBox({ tone: 'danger' })">
              <span>{{ errorText(query.error.value) }}</span>
              <Button variant="outline" @click="query.refetch()">重试</Button>
            </div>
            <form v-else-if="form" class="bg-surface border border-border rounded-lg divide-y divide-border-subtle" @submit.prevent="save.mutate()">
              <!-- Section 1: Model & Prompt -->
              <div class="p-4 space-y-3">
                <div class="flex items-center justify-between gap-2 flex-wrap">
                  <h2 class="m-0 text-sm font-semibold text-foreground">模型与提示词</h2>
                  <TooltipProvider :delay-duration="120">
                    <TooltipRoot>
                      <TooltipTrigger as-child>
                        <span
                          class="inline-flex items-center gap-1.5 text-[11px] font-medium px-2.5 py-0.5 rounded-full border cursor-help"
                          :class="query.data.value?.keyConfigured
                            ? 'bg-success-subtle text-success border-success-border'
                            : 'bg-warning-subtle text-warning border-warning-border'"
                        >
                          <CheckCircle2 v-if="query.data.value?.keyConfigured" :size="12" aria-hidden="true" />
                          <AlertTriangle v-else :size="12" aria-hidden="true" />
                          {{ query.data.value?.keyConfigured ? 'ENV 密钥已注入' : '未配置 ENV 密钥' }}
                        </span>
                      </TooltipTrigger>
                      <TooltipPortal>
                        <TooltipContent
                          class="z-50 max-w-xs rounded-lg bg-foreground/95 px-3 py-2 text-xs leading-relaxed text-white shadow-lg"
                          :side-offset="6"
                        >
                          模型地址与密钥由服务端环境变量 RCAGENT_MODEL_API_KEY 注入，页面不保存或回显密钥。
                          <TooltipArrow class="fill-foreground/95" />
                        </TooltipContent>
                      </TooltipPortal>
                    </TooltipRoot>
                  </TooltipProvider>
                </div>

                <div class="grid grid-cols-1 sm:grid-cols-[minmax(220px,320px)_1fr] gap-3 items-start">
                  <label :class="fieldLabel">
                    <span>模型名称</span>
                    <input :class="[fieldInput, 'font-mono']" v-model="form.model" required maxlength="128" pattern="[a-zA-Z0-9._:-]+" />
                  </label>
                </div>

                <label :class="fieldLabel">
                  诊断系统提示词
                  <textarea :class="fieldTextarea" v-model="form.prompt" required maxlength="8000" rows="3" />
                </label>
              </div>

              <!-- Section 2: Compact 4-Column Run Budget -->
              <div class="p-4 space-y-2.5">
                <div class="flex items-center gap-2">
                  <h2 class="m-0 text-sm font-semibold text-foreground">运行预算</h2>
                  <HelpTip text="单次模型请求上限 30 秒 / 4096 输出 token；达到预算将明确中止。" />
                </div>
                <div class="grid grid-cols-2 sm:grid-cols-4 gap-3 max-w-2xl">
                  <label :class="fieldLabel">最多模型轮次<input :class="[fieldInput, 'font-mono tabular-nums']" v-model.number="form.limits.rounds" type="number" min="1" max="32" step="0.001" required /></label>
                  <label :class="fieldLabel">最多工具调用<input :class="[fieldInput, 'font-mono tabular-nums']" v-model.number="form.limits.toolCalls" type="number" min="1" max="64" step="0.001" required /></label>
                  <label :class="fieldLabel">上下文字符上限<input :class="[fieldInput, 'font-mono tabular-nums']" v-model.number="form.limits.contextCharacters" type="number" min="1000" max="200000" step="0.001" required /></label>
                  <label :class="fieldLabel">单轮响应字符上限<input :class="[fieldInput, 'font-mono tabular-nums']" v-model.number="form.limits.responseCharacters" type="number" min="1000" max="32000" step="0.001" required /></label>
                </div>
              </div>

              <div class="px-4 py-3 bg-muted/40 flex items-center justify-between gap-3 flex-wrap">
                <div class="flex-1 min-w-0">
                  <p v-if="errorText(save.error.value)" :class="noticeBox({ tone: 'danger' })" class="m-0" role="alert">{{ errorText(save.error.value) }}</p>
                  <p v-else-if="saved" role="status" class="m-0 text-xs text-success font-medium">配置已保存，下次运行生效</p>
                </div>
                <PendingButton :pending="save.isPending.value" reason="正在保存配置" type="submit">保存配置</PendingButton>
              </div>
            </form>

          </TabsContent>

          <TabsContent value="security">
            <ToolPolicyForm />
          </TabsContent>

          <TabsContent value="embedding">
            <EmbeddingPanel />
          </TabsContent>
        </div>
      </div>
    </TabsRoot>
  </div>
</template>
