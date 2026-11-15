import { onMounted, ref } from 'vue'
interface ChartTheme {
  primary: string; danger: string; font: string
  left?: number; right?: number; top?: number; bottom?: number; sliderSize?: number; traceLeft?: number; traceLabelWidth?: number; axisGap?: number
}
export function useChartTheme() {
  const theme = ref<ChartTheme>({ primary: '', danger: '', font: '' })
  onMounted(() => {
    const styles = getComputedStyle(document.documentElement)
    const dimension = (name: string) => { const value = Number.parseFloat(styles.getPropertyValue(name)); return Number.isFinite(value) ? value : undefined }
    theme.value = {
      primary: styles.getPropertyValue('--color-primary').trim(), danger: styles.getPropertyValue('--color-danger').trim(), font: getComputedStyle(document.body).fontFamily,
      left: dimension('--chart-grid-left'), right: dimension('--chart-grid-right'), top: dimension('--chart-grid-top'), bottom: dimension('--chart-grid-bottom'),
      sliderSize: dimension('--chart-slider-size'), traceLeft: dimension('--trace-grid-left'), traceLabelWidth: dimension('--trace-label-width'), axisGap: dimension('--chart-axis-gap'),
    }
  })
  return theme
}
