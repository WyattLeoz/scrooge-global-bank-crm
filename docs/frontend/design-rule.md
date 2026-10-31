# Scrooge CRM — visual design rules

The interface follows an Attio-style direction: a white canvas, near-black ink, hairline greys, compact 13px UI text, a black primary action and spreadsheet-like tables. It reads as a calm, dense work tool for Agents who spend the day in client lists.

Tokens live in the `@theme` block of [`frontend/src/index.css`](../../frontend/src/index.css); shared components live in `frontend/src/components/ui/`. Use the tokens and components below instead of raw hex values.

## Decision record

Chosen on 31 October 2026 from a throwaway prototype that showed one Agent overview in six directions.

- **Chosen: Attio-style.** White canvas, neutral-cool greys on one hue, black primary button, square tags, compact rows, gridded tables.
- **Rejected: Ledger** (warm paper, forest green, serif titles). It felt like a traditional private bank, but it needs a serif webfont and reads as the least modern.
- **Rejected: Mercury-style** (lavender white, periwinkle accent, pill buttons, quick-action row). Calm and premium, but airy layouts fit fewer rows, and the accent sits close to Mercury's own brand colour.
- **Rejected: Dawn** (cream, terracotta, large radii). The warmest option, but it was the least bank-like, and its padding costs density in tables.
- **Rejected: Harbour** (slate, saturated blue, dark sidebar). It came out generic SaaS.
- **Rejected: Midnight** (dark navy, teal). Every other page would need dark styles, and the dark look was not wanted.

## Colour tokens

All neutrals share hue 265 at low chroma, so greys never drift warm against cool.

| Token | Value | Use |
| --- | --- | --- |
| `brand` | `oklch(0.21 0.012 265)` | Primary buttons, brand mark, active tab underline |
| `brand-hover` | `oklch(0.33 0.012 265)` | Primary hover (lightens, as black cannot darken) |
| `canvas` | `oklch(1 0 0)` | Page and card surface |
| `subtle` | `oklch(0.985 0.002 265)` | Sidebar, table header band, quiet panels |
| `container-low` | `oklch(0.967 0.003 265)` | Progress tracks, inset wells |
| `line` | `oklch(0.93 0.004 265)` | Structural borders: cards, header, sidebar, inputs |
| `line-subtle` | `oklch(0.955 0.003 265)` | Row dividers and column rules |
| `ink` | `oklch(0.21 0.012 265)` | Titles, names, primary text |
| `ink-secondary` | `oklch(0.44 0.012 265)` | Body and table cells |
| `ink-muted` | `oklch(0.54 0.012 265)` | Labels, column headers, counts (passes 4.5:1 on white) |
| `ink-legal` | `oklch(0.5 0.012 265)` | Hints and legal text |
| `accent` | `oklch(0.56 0.2 262)` | Data marks only, such as trend lines; never text, links or actions |

Tailwind's `slate` scale is redefined to the same neutral hue at the stock lightness steps, so existing `slate-*` utilities match the tokens. Prefer the tokens in new code.

Status colours stay on Tailwind's emerald, amber, rose and sky scales. Status is always written as text, never shown by colour alone.

## Typography

- Inter Variable for UI; JetBrains Mono Variable for identifiers, dates, money and other tabular data.
- UI text is 13px (`text-[13px]`); small labels and column headers are 12px (`text-xs`); body copy is 14px.
- Form controls render at 16px below the `sm` breakpoint so iOS Safari does not zoom on focus, and at 13px from `sm` up.
- Weight never changes on hover or selection; state is shown with colour or a fill.
- Numbers that change or stack in columns use the `tnum` utility.

## Components

- **Buttons** (`Button`, `ButtonLink`): `md` is 32px and `sm` is 28px, with `rounded-md`. Primary is `brand` on white text. Secondary, danger and warning are white with a `line` border and a 1px shadow. Ghost has no chrome. Press scales to 0.97. Transitions name their properties; never use `transition-all`.
- **Inputs** (`Field`): 36px, `rounded-md`, `line` border, a 1px shadow and a 1px `slate-900` focus ring.
- **Tags** (`Pill`, `Badge`): 22px, `rounded-md`, a soft tint with darker text of the same hue, no dot by default. `DotStatus` keeps its dot for quiet secondary status.
- **Avatars** (`Monogram`): 28px rounded squares.
- **Tables** (`DataTable`, `Table`, `.outreach-table`): a `subtle` header band with `ink-muted` 12px headers, 48px (`DataTable`) or 44px (`Table`) rows, `line-subtle` row dividers and column rules, and a `slate-50` row hover. Below `md`, `DataTable` stacks rows as record cards.
- **Tabs**: underlined section tabs keep one weight and switch colour and a `brand` underline. `Segmented` sits in a `slate-100` track with a raised white selection.
- **Cards**: white, `rounded-lg`, `line` border, no shadow.

## Agent overview

- **Top row**: the Follow-ups card on the left (about 1.7 : 1), with Overdue, Today and This week as a `Segmented` control, up to five rows per tab, and a link to the Follow-ups page for the rest. Three stat cards stack on the right, and below `lg` they sit in a row under it.
- **Stat cards**: a 13px label, a 26px semibold `tnum` figure, and one note line led by a tag. Draw a sparkline only when it comes from real history. Today that is the client count, built from each client's creation date, and it is drawn only when every client has loaded.
- **Your clients**: a `DataTable` of the Agent's clients, with verification problems first and then the most recently updated. There is no bulk last-contact data yet, so the table does not sort or show by last contact.

## Shell

- **Sidebar**: 256px, `subtle` background, `line` right border. The brand mark is a black rounded square. Nav items are 32px at 13px medium weight; the active item is a `slate-200` fill, and counts are plain muted numbers.
- **Top bar**: 56px, white, `line` bottom border, breadcrumbs on the left and page actions on the right.
- **Main**: centred, max 1440px wide.
