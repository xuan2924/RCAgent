import { cva } from 'class-variance-authority'

export const panelCard =
  'bg-surface p-[1.15rem_1.25rem] border border-border rounded-panel shadow-card min-w-0 flex flex-col [transition:box-shadow_0.25s_var(--ease-out-expo),border-color_0.25s_var(--ease-out-expo)] max-w-full'

export const itemCard = cva(
  'p-[0.85rem_1rem] m-[0.5rem_0] border rounded-[0.625rem] wrap-anywhere [transition:border-color_0.2s_var(--ease-out-expo),background-color_0.2s_var(--ease-out-expo)] [:is(ol,ul)>&]:m-0 [&_time]:text-secondary [&_time]:text-[length:var(--text-help)] [&_time]:tabular-nums',
  {
    variants: {
      highlight: {
        false: 'bg-muted border-border-subtle [&:hover]:border-border',
        true: 'bg-selected/50 border-primary shadow-subtle ring-2 ring-primary/15',
      },
    },
    defaultVariants: { highlight: false },
  },
)

export const noticeBox = cva(
  'rounded-lg text-[0.78125rem] leading-[1.5] wrap-anywhere',
  {
    variants: {
      tone: {
        evidence:
          'm-[0.5rem_0] [&:last-child]:mb-0 bg-evidence-subtle text-evidence-text p-[0.6rem_0.9rem] [border:1px_solid_var(--color-evidence-border)] [border-left:3px_solid_var(--color-evidence)]',
        danger:
          'm-[0_0_0.5rem] [&:last-child]:mb-0 text-danger bg-danger-subtle border border-danger-border p-[0.55rem_0.85rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem]',
        warning:
          'm-[0.5rem_0] [&:last-child]:mb-0 text-warning bg-warning-subtle border border-warning-border p-[0.65rem_0.9rem] text-[0.8125rem] font-medium flex items-center justify-between flex-wrap gap-[0.65rem]',
        info:
          'm-[0.5rem_0] [&:last-child]:mb-0 text-info bg-info-subtle border border-info-border p-[0.6rem_0.9rem]',
        neutral:
          'm-[0.5rem_0] [&:last-child]:mb-0 text-secondary bg-muted border border-border-subtle p-[0.6rem_0.9rem]',
      },
    },
    defaultVariants: { tone: 'evidence' },
  },
)

export const emptyState =
  'flex min-h-[170px] flex-col items-center justify-center gap-[0.65rem] text-tertiary bg-linear-to-b from-muted/60 to-muted-surface/40 [border:1px_dashed_var(--color-border)] rounded-[0.675rem] p-[1.5rem_1.25rem] text-center m-[0.4rem_0] [&_svg]:text-placeholder [&_svg]:[stroke-width:1.6]'

export const formStack =
  'flex flex-col gap-3 flex-[1] [&_>_button]:self-start [&_>_button]:mt-auto [&_>_span]:self-start [&_>_span]:mt-auto max-w-full'

export const fieldLabel =
  'flex flex-col gap-[0.275rem] text-[0.75rem] font-semibold tracking-[-0.005em] text-secondary'

export const fieldInput =
  'bg-surface text-foreground border border-input-border rounded-[0.4375rem] p-[0.35rem_0.625rem] text-[0.8125rem] leading-[1.4] min-h-[34px] w-full min-w-0 shadow-control [transition:border-color_0.18s_var(--ease-out-expo),box-shadow_0.18s_var(--ease-out-expo),background-color_0.18s_var(--ease-out-expo)] placeholder:text-placeholder hover:border-placeholder focus:border-primary focus:shadow-focus focus:outline-none focus-visible:outline-none focus-visible:shadow-focus focus-visible:border-primary'

export const fieldTextarea = `${fieldInput} min-h-[4.5rem] leading-[1.5] p-[0.45rem_0.65rem] resize-y`

export const checkboxLabel =
  'flex text-[0.75rem] tracking-[-0.005em] flex-row items-center gap-[0.45rem] font-medium text-secondary cursor-pointer select-none p-[0.3rem_0.6rem] rounded-[0.4375rem] bg-muted border border-border-subtle w-fit [transition:all_0.18s_var(--ease-out-expo)] hover:border-input-border hover:text-foreground hover:bg-muted-surface'

export const checkboxInput =
  'w-[0.9375rem] h-[0.9375rem] m-0 [accent-color:var(--color-primary)] rounded cursor-pointer shrink-0 focus-visible:outline-none focus-visible:shadow-focus focus-visible:border-primary'

export const sectionHeader =
  'flex items-center justify-between gap-3 mb-[0.65rem] flex-wrap [&_h2]:m-0 [&_h3]:m-0'

export const sectionTitle =
  'text-[0.9375rem] font-semibold tracking-[-0.015em] leading-[1.35] text-foreground m-[0_0_0.25rem]'

export const subTitle =
  'text-[0.875rem] font-semibold tracking-[-0.01em] leading-[1.4] text-foreground m-[0.85rem_0_0.35rem]'

export const itemTitle =
  'text-[0.8125rem] font-semibold text-foreground m-[0.5rem_0_0.25rem]'

export const bodyText = 'm-[0_0_0.5rem] leading-[1.55] [&:last-child]:mb-0'

export const helpText =
  'm-[0_0_0.65rem] [&:last-child]:mb-0 text-secondary text-[length:var(--text-help)] max-w-[82ch]'

export const codeBlock =
  'font-mono text-[0.78125rem] leading-[1.55] whitespace-pre-wrap wrap-anywhere bg-foreground text-border p-[0.65rem_0.85rem] rounded-[0.45rem] [border:1px_solid_var(--color-code)] m-[0.45rem_0] overflow-x-auto'

export const detailsBox =
  '[&_>_summary]:cursor-pointer [&_>_summary]:font-medium [&_>_summary]:text-foreground [&_>_summary]:p-[0.25rem_0] [&_>_summary]:select-none [&_>_summary]:[transition:color_0.18s_var(--ease-out-expo)] [&_>_summary:hover]:text-primary'

export const summaryTrigger =
  'focus-visible:outline-none focus-visible:shadow-focus focus-visible:border-primary'

export const kvGrid = 'grid grid-cols-[repeat(auto-fit,minmax(200px,1fr))] gap-3 m-[0.85rem_0]'

export const kvTile =
  'p-[0.65rem_0.85rem] bg-muted border border-border-subtle rounded-lg flex flex-col gap-[0.2rem]'

export const kvLabel =
  'text-tertiary text-[0.725rem] font-semibold uppercase tracking-[0.03em]'

export const kvValue =
  'm-0 text-[0.8125rem] font-medium text-foreground wrap-anywhere whitespace-pre-wrap'

export const inlineLink =
  'inline-flex items-center gap-1 text-primary [text-decoration:none] font-medium [transition:color_0.18s_var(--ease-out-expo),opacity_0.18s_var(--ease-out-expo)] hover:text-primary-hover focus-visible:outline-none focus-visible:shadow-focus focus-visible:rounded'

export const evidenceChip =
  'inline-flex items-center gap-1 rounded-full border border-evidence-border bg-evidence-subtle px-2.5 py-0.5 text-[0.75rem] font-medium text-evidence-text cursor-pointer transition-colors hover:border-primary hover:bg-selected hover:text-primary focus-visible:outline-none focus-visible:shadow-focus'

export const traceLinkChip =
  'inline-flex items-center gap-1 rounded-full border border-badge-border bg-badge-subtle px-2.5 py-0.5 text-[0.75rem] font-mono font-medium text-badge [text-decoration:none] transition-colors hover:border-primary hover:bg-selected hover:text-primary focus-visible:outline-none focus-visible:shadow-focus'
