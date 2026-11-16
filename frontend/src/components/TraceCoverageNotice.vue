<script setup lang="ts">
import type { TraceCoverage } from '../api/traces'
// Optional for cached responses from before the additive coverage contract.
defineProps<{ coverage?: TraceCoverage }>()
</script>
<template>
  <p v-if="coverage" class="m-[0.5rem_0] [&:last-child]:mb-0 bg-evidence-subtle text-evidence-text p-[0.6rem_0.9rem] [border:1px_solid_var(--color-evidence-border)] [border-left:3px_solid_var(--color-evidence)] rounded-lg text-[0.78125rem]"><strong>采样证据边界：</strong>{{ coverage.notice }}</p>
</template>
