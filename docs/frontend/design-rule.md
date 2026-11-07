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
- Numbers that change or stack in columns use the `tnum` utility, including counts that move as you type or tick, such as a note's character count.
- Text that arrives with data keeps its space from the first paint, so nothing below it drops when it comes. Examples are the inbox's case count, a non-breaking space until the count loads, and a stat card's note line, which is as tall as the 22px tag it may hold.

## Components

- **Buttons** (`Button`, `ButtonLink`): `md` is 32px and `sm` is 28px, with `rounded-md`. Primary is `brand` on white text. Secondary, danger and warning are white with a `line` border and a 1px shadow. Ghost has no chrome. Press scales to 0.97. Transitions name their properties; never use `transition-all`. While `loading`, a spinner takes the icon's place, or, on a button with no icon, sits over the hidden label so the button keeps its width.
- **Inputs** (`Field`): 36px, `rounded-md`, `line` border, a 1px shadow and a 1px `slate-900` focus ring.
- **Tags** (`Pill`, `Badge`): 22px, `rounded-md`, a soft tint with darker text of the same hue, no dot by default. `DotStatus` keeps its dot for quiet secondary status.
- **Icon chips** (`IconChip`): a lucide icon on a soft tint of one hue with darker text of the same hue, 28px (`md`) or 20px (`sm`), decorative only, so the label beside it carries the meaning. The kinds and channels keep one colour each across Overview, the Follow-ups page, the calendar and the panel (`lib/kindStyle.ts`): birthdays and milestones pink, promises amber, notes and email blue, overdue red, disputes orange, calls and fixed cases green, SMS violet, branch visits slate. Keep to these few tints; don't add a hue for a new kind without a reason.
- **Brand logos** (`assets/connectors/`): where something comes from or goes through Google, its logo stands in for a generic icon: Gmail on emailed follow-ups and Gmail cases, Google Calendar on calendar headings, Google Meet on the AI notetaker. Logos are decorative beside a text label.
- **Avatars** (`Monogram`): 28px rounded squares.
- **Tables** (`DataTable`, `Table`, `.outreach-table`): a `subtle` header band with `ink-muted` 12px headers, 48px (`DataTable`) or 44px (`Table`) rows, `line-subtle` row dividers and column rules, and a `slate-50` row hover. Below `md`, `DataTable` stacks rows as record cards, and so does the case inbox, whose table would otherwise scroll sideways.
- **Tabs**: underlined section tabs keep one weight and switch colour; one `brand` underline slides to the selected tab. It slides only when another tab is chosen; when the chosen tab changes width, as its count or the font loads, the underline follows at once, so nothing moves as a page opens. `Segmented` sits in a `slate-100` track with a raised white thumb that slides the same way. When either row is wider than its container, as on a phone, it scrolls sideways without a scrollbar and fades out at whichever end has more, and a chosen option scrolls clear of the fade.
- **Cards**: white, `rounded-lg`, `line` border, no shadow.

## Motion

Motion answers something the person did; nothing on the page animates just because it loaded.

- **Curves** (tokens in `index.css`): `--ease-out` (`cubic-bezier(0.23, 1, 0.32, 1)`, also Tailwind's `ease-out`) for things that arrive or answer a press, and `--ease-panel` (`cubic-bezier(0.32, 0.72, 0, 1)`) for the side panel and sidebar. Exits use plain `ease-in` and run quicker than entrances.
- **Times**: presses and colour changes 150ms; tabs, toasts and new messages 200–220ms; dialogs 200ms in and 150ms out; the side panel 280ms in and 180ms out; the sidebar 250ms. No transition or entrance runs longer than 300ms. The one exception is an Ask the Lake answer's chart, whose bars or line take 1.2 seconds to draw so the numbers can be read as they are plotted.
- **Properties**: animate `opacity`, `translate`, `scale` and `rotate` only. Name them in `transition-[…]`; never `transition-all`, and never animate `width`, `height` or margins. A sliding indicator moves with `translate`: the tab underline is a 1px bar stretched by `scale`. The one exception is the `Segmented` thumb, which resizes by `width` because scaling would bend its rounded corners and ring.
- **Dialogs and the side panel** (`Dialog`, `Drawer`): the dialog settles in from 97% and the panel slides from the right edge, each with its backdrop on the same timing. Where the browser supports `overlay`, closing fades out instead of vanishing, and `useLingering` keeps the content on screen until it has gone.
- **New content**: a new conversation turn, step, note or timeline entry rises 6px as it fades in (`rise-in`), and a new chip such as a pinned fact grows from 95% (`pop-in`). A case requirement's status icon also pops in when a saved change swaps it, but not when a case opens. `useArrivals` marks only what arrived after the list loaded, so nothing plays an entrance when a page opens. Toasts rise 16px and drop slightly as they leave. A field's error fades in over 150ms. Follow-ups that a phone's Show more reveals rise in too. A once-only confirmation, such as a client's documents submitted, rises in with its tick popping a beat later. Moving to the next step of a sign-in or password-reset flow rises the card in (`AuthLayout`'s `step`); the step a page opens on stays still. A sign-in error fades in like a field's. While Ask the Lake works, each step it reports rises in over 320ms, steps that come back in the same fetch 150ms apart, and its "Reading your question…" line fades to "Working on the next step…". The answer arrives whole, so its words fade in one after another in reading order, as if being written (`LakeMarkdown`'s `reveal`): 320ms each, starting 8–30ms apart so any answer is written within about 1.4 seconds. How it got the answer, the rating row and the questions to ask next then rise in 80ms apart. An answer's chart rises in with them and its bars grow, or its line draws across, over 1.2 seconds (`AnswerChart`); with reduced motion it is drawn whole. Answer reviews show the same text all at once. Smart Case Desk's Draft reply writes a model's draft the same way (`WordReveal`), over the reply box and in the same type, and the box takes over once the last word is in, so nothing moves; a click skips to the box. Its facts and warnings fade in beside it. A template draft appears whole. The client upload page fades between its loading, form and expired-link states.
- **Leaving**: something removed from a list, such as an unpinned fact, a deleted note or a follow-up the agent dealt with, stays in its place for 150ms and fades out (`useDepartures` with `leavingClass`), quicker than things arrive. It is `inert` meanwhile, so it can't be clicked or read. With reduced motion it goes at once. A list that refetches with the same items, or a move to another client or tab, plays no exit. On the Client Memory board a snoozed client fades out of the column it left, and the column's count drops at once.
- **Reordering**: when the same items change order, as with the priority rules' up and down buttons, `useReorderMotion` slides each moved item from where it was to where it now sits (FLIP, 220ms ease-in-out). The moved item still holds focus from its button, so it passes over the ones making way. A list rebuilt with new keys, such as rules back from the service, doesn't move.
- **Disclosures**: content in an opened `<details>` fades in, and fades out a little quicker as it closes. The rule in `index.css` covers every `<details>`. It is a transition on `::details-content`, so a section that starts open stays still. Content a button opens rather than a `<details>`, such as a priority rule's conditions, a note's edit form, a case's meeting note or the authenticator's setup key, fades in over 180ms the same way. A lone meeting note that starts open stays still. Content that swaps in place, such as the calendar's picked day, fades in only after someone has picked one.
- **Icon swaps**: two icons that trade places, such as copy and copied, show and hide password, pin and unpin, flag and remove flag, the sidebar's collapse toggle, the microphone's start and stop, or a password rule's cross and tick, both stay mounted and cross-fade. Use `IconSwap` (from `Button.tsx`), or the `iconSwap` and `iconSwapHidden` classes where the two icons differ in size or colour. The one leaving shrinks to 30%, fades and blurs over 300ms, so the swap back animates too.
- **Arrows**: a link or button that ends in an arrow or chevron takes `group/arrow`, and its icon takes `arrowNudge` (from `Button.tsx`), so the icon moves 2px toward where it leads while hovered. Touch screens don't get it, because Tailwind's `hover:` applies only where a real hover exists.
- **Live states**: something that is listening or working shows a calm repeating cue on a pseudo-element (the microphone's ring), not a pulse on the whole control. The AI notetaker's status has a dot beside it: amber while it joins or waits to be let in, and rose with the same breathing ring once it is in the call. A new state fades in when someone sends it or takes it out, or when the call moves it on, but not when the panel first opens. A refresh icon that spins while loading takes `useSpinToRest`, so once loading ends it finishes its turn and comes to rest upright instead of snapping back.
- **Reduced motion**: the global `prefers-reduced-motion` rule in `index.css` cuts every animation and transition to nearly zero, to a single pass and to no delay, so a staggered entrance never sits hidden, so a spinner rests upright rather than freezing part-way round. New motion needs nothing extra, but must still make sense with it off.

## Agent overview

- **Top row**: the Follow-ups card on the left (about 1.7 : 1), with Overdue, Today and This week as a `Segmented` control, up to five rows per tab, and a link to the Follow-ups page for the rest. Three stat cards stack on the right, and below `lg` they sit in a row under it.
- **Stat cards**: a 13px label, a 26px semibold `tnum` figure, and one note line led by a tag. Draw a sparkline only when it comes from real history. Today that is the client count, built from each client's creation date, and it is drawn only when every client has loaded.
- **Your clients**: a `DataTable` of the Agent's clients, with verification problems first and then the most recently updated. There is no bulk last-contact data yet, so the table does not sort or show by last contact.

## Shell

- **Sidebar**: 256px, `subtle` background, `line` right border. The brand mark is a black rounded square. Nav items are 32px at 13px medium weight; the active item is a `slate-200` fill, and counts are plain muted numbers.
- **Top bar**: 56px, white, `line` bottom border, breadcrumbs on the left and page actions on the right. Every page builds its trail with `TopBar`, linked crumbs separated by chevrons; below the Smart Case Desk inbox, the first crumb leads back to it. The divider after refresh shows only when Debrief or page actions follow it.
- **Keyboard**: the header's search button and ⌘K (Ctrl+K off a Mac) or ⌥K open the command palette, which lists the actions below and every sidebar page. ⌥D opens Debrief, or Add to memory on a client's page; ⌥R refreshes; ⌥N starts a new case; ⌥1–⌥9 open the sidebar tabs in their saved order; `?` lists every key. Holding ⌥ shows the numbers in the sidebar and the letters under Refresh and Debrief. Shortcuts live in `lib/shortcuts.ts`, and a new one is added to `SHORTCUTS` so the palette, the `?` sheet, tooltips and `aria-keyshortcuts` all show it. ⌥ letters and `?` do nothing while a field has focus or another dialog is open, and browser keys such as ⌘R stay the browser's. Admins get only the palette, Refresh and the sheet.
- **Main**: centred, max 1440px wide.
