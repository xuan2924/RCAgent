import { defineConfig } from 'vitest/config'
import vue from '@vitejs/plugin-vue'
import tailwindcss from '@tailwindcss/vite'
// Observation navigation regressions exercise the real DST overlap, on every host.
process.env.TZ = 'America/New_York'
export default defineConfig({
  plugins: [vue(), tailwindcss()],
  server: { proxy: { '/api': 'http://localhost:8080' } },
  test: { environment: 'jsdom', clearMocks: true },
})
