<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { useSession } from '../stores/session'
import PendingButton from '../components/PendingButton.vue'
const session = useSession(), router = useRouter()
const username = ref('admin'), password = ref(''), error = ref(''), pending = ref(false)
async function login() {
  pending.value = true; error.value = ''
  try { await session.login(username.value, password.value); await router.replace('/tasks') }
  catch (e) { error.value = e instanceof Error ? e.message : '登录失败' }
  finally { password.value = ''; pending.value = false }
}
</script>
<template>
  <section class="login-panel">
    <h1>登录脉策</h1><p class="help">管理员工作区 · 查询证据，追踪诊断任务。</p>
    <form @submit.prevent="login">
      <label>用户名<input v-model="username" required autocomplete="username" maxlength="100" /></label>
      <label>密码<input v-model="password" required type="password" autocomplete="current-password" /></label>
      <p v-if="error" role="alert" class="error">{{ error }}</p>
      <p v-if="pending" role="status">正在验证身份…</p>
      <PendingButton :pending="pending" reason="正在验证身份，请等待本次请求结束">登录</PendingButton>
    </form>
  </section>
</template>
