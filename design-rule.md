# Precision Ledger — Complete Styling & Theming Specification

---

## 1. Global Color Tokens & Palette

### Brand & Neutrals

- Primary / Brand Dark: `#0F172A` (Tailwind slate-900)
  - Usage: Primary action buttons (`bg-[#0F172A]`), brand mark text, active navigation icons, page headlines.
- Primary Hover: `#1E293B` (slate-800)
- Surface Base (Main Canvas & Cards): `#FFFFFF`
- Surface Subtle / Table Headers / Background: `#F8FAFC` (slate-50) / `#F8F9FF`
- Surface Container Low: `#EFF4FF` / `#F1F5F9`
- Border / Outline Variant: `#E2E8F0` (slate-200)
  - Usage: 1px solid structural borders on headers, sidebar, tables, cards, and input fields.
- Border Subtle / Inactive: `#F1F5F9` (slate-100)

### Typography Colors

- Text Primary: `#0F172A` (slate-900) — Main titles, client names, entity titles.
- Text Secondary: `#475569` (slate-600) — Breadcrumbs, table body cells, secondary labels.
- Text Muted / Helper: `#94A3B8` (slate-400) — Eyebrows, timestamps, footnote text, inactive icons.

### Regulatory & Status Accents

- Active / Compliant (Emerald):
  - Background: `#ECFDF5` (emerald-50)
  - Text: `#047857` (emerald-700)
  - Border: `#A7F3D0` (emerald-200)
  - Dot indicator: `#10B981` (emerald-500)
  - Usage: `SGD / MAS Active`, `APPROVED`, `Identity Verified`.
- Pending / Verification (Amber):
  - Background: `#FFFBEB` (amber-50)
  - Text: `#B45309` (amber-700)
  - Border: `#FDE68A` (amber-200)
  - Dot / Icon: `#F59E0B` (amber-500)
  - Usage: `PENDING VERIFICATION`, `Verify / View` button.
- Warning / Governance (Rose / Red):
  - Background: `#FFF1F2` (rose-50)
  - Text: `#E11D48` (rose-600)
  - Border: `#FECDD3` (rose-200)
  - Usage: `Suspend Account Operations`, critical dual-authorization notices.

---

## 2. Typography Hierarchy

### Font Families

- Primary Sans: `Inter, -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif`
- Tabular Monospace: `'JetBrains Mono', ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace`

### Scale & Rules

- Page Title / Headline:
  - Font: `Inter`
  - Size: `20px` (`text-xl`)
  - Weight: `600` (SemiBold)
  - Tracking: `-0.02em`
  - Color: `#0F172A`
- Category Eyebrows:
  - Font: `Inter`
  - Size: `11px` (`text-[11px]`)
  - Weight: `700` (Bold)
  - Tracking: `+0.08em` (`uppercase tracking-wider`)
  - Color: `#94A3B8`
- Table Column Headers:
  - Font: `Inter`
  - Size: `11px` (`text-[11px]`)
  - Weight: `600` (SemiBold)
  - Tracking: `+0.06em` (`uppercase tracking-wider`)
  - Color: `#475569`
- Body Text / Table Content:
  - Font: `Inter`
  - Size: `13px` / `14px` (`text-sm`)
  - Weight: `500` (Medium)
  - Color: `#0F172A` (primary) / `#475569` (secondary)
- Financials, UUIDs, Hashes & Timestamps:
  - Font: `'JetBrains Mono'`
  - Size: `12px` (`text-xs`) or `13px` (`text-sm`)
  - Weight: `500` (Medium) or `600` (SemiBold)
  - Feature settings: `font-feature-settings: 'tnum' 1;` (`tabular-nums`)
- Legal Disclaimer / Telemetry:
  - Font: `Inter`
  - Size: `11px` (`text-[11px]`)
  - Weight: `400` (Regular)
  - Color: `#64748B`

---

## 3. Geometry, Spacing & Border Radii

- Buttons & Action Items:
  - Radius: `rounded-lg` (8px / `0.5rem`)
  - Heights: `h-8` (`32px`) for primary actions, `h-7` (`28px`) for table row actions
  - Constraints: `white-space: nowrap; flex-shrink: 0;` (strictly prevents line breaks)
- Metric Cards & Section Containers:
  - Radius: `rounded-2xl` (`16px`) or `rounded-xl` (`12px`)
  - Border: `1px solid #E2E8F0`
  - Elevation: `shadow-none` or subtle `shadow-[0_1px_2px_rgba(0,0,0,0.04)]`
- Status Badges & Pills:
  - Radius: `rounded-full` (`9999px`)
  - Height: `h-6` (`24px`), `px-2.5`
  - Structure: Flex container with inline `w-1.5 h-1.5 rounded-full` dot and `nowrap` text.
- Avatars & Monogram Badges:
  - Radius: `rounded-lg` (`8px`)
  - Dimensions: `w-8 h-8` or `w-9 h-9`
- Search Inputs & Form Fields:
  - Radius: `rounded-xl` (`12px`)
  - Border: `1px solid #E2E8F0` with focus ring `ring-1 ring-slate-900`
  - Typography: `text-xs placeholder:text-slate-400`

---

## 4. Layout Shell & Component Architecture

### Sidebar (`w-64` / `256px`, fixed left)

- Background: `#FFFFFF`
- Right Border: `1px solid #E2E8F0`
- Top Header: Bank logo glyph with `"PRECISION LEDGER"` wordmark and `"● MAS Regulated • SG"` sub-caption.
- Navigation Items:
  - Default: `text-slate-600 hover:bg-slate-50 hover:text-slate-900 rounded-lg px-3 py-2 text-sm`
  - Active: `bg-slate-100 text-slate-900 font-semibold rounded-lg px-3 py-2 text-sm`
  - Counter badge: Pill with `bg-slate-100 text-slate-600 text-xs px-2 py-0.5 rounded-full`
- Bottom Profile:
  - User avatar `AL`, name `Alex Lee`, role `Admin SG • Singpass`, and settings gear trigger.

### Top Header Bar (`h-14` / `56px`)

- Background: `#FFFFFF`
- Bottom Border: `1px solid #E2E8F0`
- Left: Breadcrumb trail (`Clients > Registry`, `Clients / Amelia Tan [CLI-SG-92841]`)
- Right:
  - Regulatory Status: `SGD / MAS Active` pill
  - Utility icon triggers (sync ledger, notification bell with unread dot)
  - Action buttons (`Export Directory`, `+ Create Client`)

### Data Table Component

- Container: `border border-slate-200 rounded-xl overflow-hidden bg-white`
- Header Row: `bg-[#F8FAFC] border-b border-slate-200 text-[11px] font-semibold text-slate-600 uppercase tracking-wider py-3 px-4`
- Body Rows: `h-14 border-b border-slate-100 hover:bg-slate-50/70 transition-colors px-4 items-center`
- Monospace Data Columns: UUID (`usr_9a41...82b`), branch (`SG-CBD-01`), account numbers (`•••• •••• 4819`).
- Pagination Bar: Bottom anchored with previous/next buttons and page count indicator (`Page 1 of 29`).

### Compliance Footer (`py-3 px-8`)

- Border: `border-t border-slate-200 bg-white`
- Left: Statutory text `"Regulated pursuant to Monetary Authority of Singapore (MAS) Notice 644/658 on Technology Risk Management."`
- Right: Real-time telemetry `"Node: sg-south-mas-01 | Latency: 1.4ms"` in JetBrains Mono.
