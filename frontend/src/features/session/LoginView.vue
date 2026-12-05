<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { useSession } from './store'
import { errorText } from '../../shared/api/client'
import PendingButton from '../../shared/ui/PendingButton.vue'
import { fieldLabel, fieldInput, noticeBox } from '../../shared/ui/recipes'
const session = useSession(), router = useRouter()
const username = ref('admin'), password = ref(''), error = ref(''), pending = ref(false)
async function login() {
  pending.value = true; error.value = ''
  try { await session.login(username.value, password.value); await router.replace('/tasks') }
  catch (e) { error.value = errorText(e) || '登录失败' }
  finally { password.value = ''; pending.value = false }
}
</script>
<template>
  <section class="max-w-[380px] mx-auto my-[14vh] bg-surface p-6 border border-border rounded-lg shadow-floating">
    <h1 class="text-base font-semibold tracking-tight text-foreground m-0">登录脉策 RCAgent</h1>
    <p class="mt-1 mb-4 text-xs text-tertiary">运维诊断与可观测工作台</p>
    <form class="flex flex-col gap-3" @submit.prevent="login">
      <label :class="fieldLabel">用户名<input :class="fieldInput" v-model="username" required autocomplete="username" maxlength="100" /></label>
      <label :class="fieldLabel">密码<input :class="fieldInput" v-model="password" required type="password" autocomplete="current-password" /></label>
      <p v-if="error" role="alert" :class="noticeBox({ tone: 'danger' })">{{ error }}</p>
      <p class="m-0 text-xs text-secondary" v-if="pending" role="status">正在验证身份…</p>
      <PendingButton :pending="pending" reason="正在验证身份">登录</PendingButton>
    </form>
  </section>
</template>
