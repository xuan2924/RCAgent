import { onMounted, ref } from 'vue'

interface ChartTheme {
  primary: string
  danger: string
  warning: string
  success: string
  border: string
  surface: string
  foreground: string
  secondary: string
  font: string
  left?: number
  right?: number
  top?: number
  bottom?: number
  sliderSize?: number
  traceLeft?: number
  traceLabelWidth?: number
  axisGap?: number
  nodeSize?: number
  arrowSize?: number
  edgeWidth?: number
}

export function useChartTheme() {
  const theme = ref<ChartTheme>({
    primary: '',
    danger: '',
    warning: '',
    success: '',
    border: '',
    surface: '',
    foreground: '',
    secondary: '',
    font: '',
  })
  onMounted(() => {
    const styles = getComputedStyle(document.documentElement)
    const token = (name: string) => styles.getPropertyValue(name).trim()
    const dimension = (name: string) => {
      const value = Number.parseFloat(styles.getPropertyValue(name))
      return Number.isFinite(value) ? value : undefined
    }
    theme.value = {
      primary: token('--color-primary'),
      danger: token('--color-danger'),
      warning: token('--color-warning'),
      success: token('--color-success'),
      border: token('--color-border'),
      surface: token('--color-surface'),
      foreground: token('--color-foreground'),
      secondary: token('--color-secondary'),
      font: getComputedStyle(document.body).fontFamily,
      left: dimension('--chart-grid-left'),
      right: dimension('--chart-grid-right'),
      top: dimension('--chart-grid-top'),
      bottom: dimension('--chart-grid-bottom'),
      nodeSize: dimension('--topology-node-size'),
      arrowSize: dimension('--topology-arrow-size'),
      edgeWidth: dimension('--topology-edge-width'),
      sliderSize: dimension('--chart-slider-size'),
      traceLeft: dimension('--trace-grid-left'),
      traceLabelWidth: dimension('--trace-label-width'),
      axisGap: dimension('--chart-axis-gap'),
    }
  })
  return theme
}
