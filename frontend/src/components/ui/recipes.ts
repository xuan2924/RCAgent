import { cva } from 'class-variance-authority'

export const panelCard =
  'bg-surface p-4 border border-border rounded-panel min-w-0 flex flex-col max-w-full'

export const flushSection =
  'bg-surface border-b border-border min-w-0 flex flex-col max-w-full'

export const itemCard = cva(
  'px-3.5 py-2.5 border rounded-lg wrap-anywhere transition-colors [:is(ol,ul)>&]:m-0 [&_time]:text-tertiary [&_time]:text-xs [&_time]:font-mono [&_time]:tabular-nums',
  {
    variants: {
      highlight: {
        false: 'bg-surface border-border-subtle hover:border-border',
        true: 'bg-selected/50 border-primary ring-1 ring-primary/20',
      },
    },
    defaultVariants: { highlight: false },
  },
)

export const noticeBox = cva(
  'rounded-md text-xs leading-relaxed wrap-anywhere',
  {
    variants: {
      tone: {
        evidence:
          'my-1.5 [&:last-child]:mb-0 bg-evidence-subtle text-evidence-text px-3 py-2 border border-evidence-border',
        danger:
          'mb-1.5 [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border px-3 py-2 font-medium flex items-center justify-between flex-wrap gap-2',
        warning:
          'my-1.5 [&:last-child]:mb-0 text-warning bg-warning-subtle border border-warning-border px-3 py-2 font-medium flex items-center justify-between flex-wrap gap-2',
        info:
          'my-1.5 [&:last-child]:mb-0 text-info bg-info-subtle border border-info-border px-3 py-2',
        neutral:
          'my-1.5 [&:last-child]:mb-0 text-secondary bg-muted border border-border-subtle px-3 py-2',
      },
    },
    defaultVariants: { tone: 'evidence' },
  },
)

export const emptyState =
  'flex min-h-[132px] flex-col items-center justify-center gap-2 text-tertiary bg-muted/50 border border-dashed border-border rounded-lg p-5 text-center my-1 [&_svg]:text-placeholder [&_svg]:stroke-[1.5]'

export const formStack =
  'flex flex-col gap-3 flex-[1] [&_>_button]:self-start [&_>_button]:mt-auto [&_>_span]:self-start [&_>_span]:mt-auto max-w-full'

export const fieldLabel =
  'flex flex-col gap-1 text-xs font-medium text-secondary'

export const fieldInput =
  'bg-surface text-foreground border border-input-border rounded-md px-2.5 py-1.5 text-xs leading-normal h-8 w-full min-w-0 transition-colors placeholder:text-placeholder hover:border-tertiary focus:border-primary focus:shadow-focus focus:outline-none focus-visible:outline-none focus-visible:shadow-focus focus-visible:border-primary disabled:bg-muted-surface disabled:text-tertiary disabled:cursor-not-allowed'

export const fieldTextarea = `${fieldInput} h-auto min-h-[4.5rem] leading-relaxed py-2 resize-y`

export const checkboxLabel =
  'flex text-xs flex-row items-center gap-2 font-medium text-secondary cursor-pointer select-none px-2.5 py-1.5 rounded-md bg-muted border border-border-subtle w-fit transition-colors hover:border-input-border hover:text-foreground'

export const checkboxInput =
  'w-3.5 h-3.5 m-0 [accent-color:var(--color-primary)] rounded cursor-pointer shrink-0 focus-visible:outline-none focus-visible:shadow-focus focus-visible:border-primary'

export const sectionHeader =
  'flex items-center justify-between gap-3 mb-2.5 flex-wrap [&_h2]:m-0 [&_h3]:m-0'

export const sectionTitle =
  'text-sm font-semibold tracking-tight text-foreground m-0'

export const subTitle =
  'text-[0.8125rem] font-semibold tracking-tight text-foreground mt-3.5 mb-1.5'

export const itemTitle =
  'text-xs font-semibold text-foreground my-1'

export const bodyText = 'm-0 mb-1.5 text-[0.8125rem] leading-relaxed [&:last-child]:mb-0'

export const helpText =
  'm-0 mb-2 [&:last-child]:mb-0 text-secondary text-xs max-w-[82ch]'

export const codeBlock =
  'font-mono text-xs leading-relaxed whitespace-pre-wrap wrap-anywhere bg-foreground text-border px-3 py-2.5 rounded-md border border-code my-1.5 overflow-x-auto'

export const detailsBox =
  '[&_>_summary]:cursor-pointer [&_>_summary]:font-medium [&_>_summary]:text-foreground [&_>_summary]:py-1 [&_>_summary]:select-none [&_>_summary]:transition-colors [&_>_summary:hover]:text-primary'

export const summaryTrigger =
  'focus-visible:outline-none focus-visible:shadow-focus focus-visible:border-primary'

export const kvGrid = 'grid grid-cols-[repeat(auto-fit,minmax(190px,1fr))] gap-2.5 my-2.5'

export const kvTile =
  'px-3 py-2 bg-muted border border-border-subtle rounded-md flex flex-col gap-0.5'

export const kvLabel =
  'text-tertiary text-[11px] font-medium'

export const kvValue =
  'm-0 text-xs font-medium text-foreground wrap-anywhere whitespace-pre-wrap'

export const inlineLink =
  'inline-flex items-center gap-1 text-primary no-underline font-medium transition-colors hover:text-primary-hover focus-visible:outline-none focus-visible:shadow-focus focus-visible:rounded'

export const evidenceChip =
  'inline-flex items-center gap-1 rounded-md border border-evidence-border bg-evidence-subtle px-2 py-0.5 text-xs font-medium text-evidence-text cursor-pointer transition-colors hover:border-primary hover:bg-selected hover:text-primary focus-visible:outline-none focus-visible:shadow-focus'

export const traceLinkChip =
  'inline-flex items-center gap-1 rounded-md border border-badge-border bg-badge-subtle px-2 py-0.5 text-xs font-mono font-medium text-badge no-underline transition-colors hover:border-primary hover:bg-selected hover:text-primary focus-visible:outline-none focus-visible:shadow-focus'
