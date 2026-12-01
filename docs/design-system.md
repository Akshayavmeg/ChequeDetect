# UI Design System — Mandatory for All Frontend Modules

**Status: MANDATORY.** Every screen built from the first frontend code onward (M1 login screen through M9 dashboard/reporting) must use the tokens and components defined here. No module ships its own ad-hoc colors, spacing, or component styles — all frontend work pulls from this system.

## 1. Design Direction

Premium, modern enterprise banking aesthetic. Blue-and-white only — no decorative gradients, no more than the palette below, no unnecessary animation. Clean layouts, generous spacing, a persistent sidebar, elegant tables, and subtle hover/transition feedback (never flashy).

**Avoid**: generic dashboard templates, excessive gradients, more than the defined color set, cluttered layouts, oversized decorative elements, unnecessary animation.

## 2. Color Tokens

| Token | Hex | Usage |
|---|---|---|
| `color-primary` | `#0B2447` | Deep navy — sidebar background, primary headings, primary button background |
| `color-primary-hover` | `#0F2F5C` | Primary button/link hover state |
| `color-secondary` | `#1D5FC2` | Corporate blue — secondary actions, links, active nav indicator, focus rings |
| `color-secondary-hover` | `#174DA0` | Secondary button hover state |
| `color-accent-light` | `#E8F0FC` | Light blue tint — active nav background, selected row, info banners |
| `color-bg` | `#FFFFFF` | Page/card background |
| `color-bg-subtle` | `#F5F8FC` | App shell background (behind cards), very light blue-grey |
| `color-border` | `#E1E8F0` | Card/table/input borders |
| `color-border-strong` | `#C7D4E3` | Dividers that need more contrast (table header rule) |
| `color-text-primary` | `#0F1B2D` | Headings, primary body text |
| `color-text-secondary` | `#5B6B82` | Secondary/muted text, helper text, table sub-labels |
| `color-text-on-primary` | `#FFFFFF` | Text/icons on navy or blue backgrounds |
| `color-success` | `#15803D` | Approved status text/icon |
| `color-success-bg` | `#E7F6EC` | Approved status pill background |
| `color-warning` | `#B45309` | Manual Review status text/icon |
| `color-warning-bg` | `#FDF1DC` | Manual Review status pill background |
| `color-danger` | `#B91C1C` | Rejected status text/icon |
| `color-danger-bg` | `#FBE9E9` | Rejected status pill background |

Status colors (`success`/`warning`/`danger`) are used **only** for cheque decision state (Approve/Manual Review/Reject) and form validation — never as decorative color.

## 3. Typography

- Font family: `Inter, -apple-system, Segoe UI, system-ui, sans-serif` (no new font-loading dependency; system fallback is acceptable if `Inter` isn't bundled).
- Weights used: 400 (body), 500 (labels, table headers), 600 (headings, button text), 700 (page titles only).

| Token | Size / Line-height | Weight | Usage |
|---|---|---|---|
| `text-page-title` | 28px / 36px | 700 | Page-level heading (e.g., "Review Queue") |
| `text-section-title` | 20px / 28px | 600 | Card/section heading |
| `text-body` | 14px / 22px | 400 | Default body text, table cells |
| `text-body-strong` | 14px / 22px | 500 | Emphasized body text, form labels |
| `text-caption` | 12px / 18px | 400 | Helper text, timestamps, metadata |
| `text-button` | 14px / 20px | 600 | Button labels |

## 4. Spacing & Layout

4px base unit. Use only these steps — no arbitrary spacing values:

`4, 8, 12, 16, 24, 32, 48, 64` (px)

- Card internal padding: 24px.
- Gap between cards/sections: 24px (desktop), 16px (tablet).
- Form field vertical rhythm: 16px between fields, 8px between label and input.
- Page content max-width: 1280px, centered, with the sidebar fixed at 260px wide.

## 5. Elevation, Radius & Borders

| Token | Value | Usage |
|---|---|---|
| `radius-sm` | 4px | Inputs, buttons, badges (non-pill) |
| `radius-md` | 8px | Cards, modals |
| `radius-pill` | 999px | Status badges |
| `shadow-card` | `0 1px 2px rgba(15,27,45,0.04), 0 1px 8px rgba(15,27,45,0.06)` | Default card elevation — subtle, never heavy |
| `shadow-card-hover` | `0 2px 4px rgba(15,27,45,0.06), 0 4px 16px rgba(15,27,45,0.08)` | Hover elevation on interactive cards/rows only |
| `border-default` | `1px solid color-border` | Cards, tables, inputs |

## 6. Components

### 6.1 Buttons
- **Primary** (`bg: color-primary`, `text: color-text-on-primary`, hover: `color-primary-hover`): the single call-to-action per view (Approve, Submit, Upload).
- **Secondary** (`bg: transparent`, `border: 1px solid color-secondary`, `text: color-secondary`, hover `bg: color-accent-light`): secondary actions (Cancel, Export).
- **Danger** (`bg: color-danger`, `text: white`): destructive/reject actions only.
- All buttons: `radius-sm`, `text-button`, 10px vertical / 16px horizontal padding, `transition: background-color 150ms ease`. No shadow on buttons.

### 6.2 Cards
- `bg: color-bg`, `border: border-default`, `radius-md`, `shadow-card`, 24px padding.
- Card header: `text-section-title` + optional right-aligned action button.
- No nested card-on-card shadows — flat background behind cards is `color-bg-subtle`.

### 6.3 Status Badges (Approve / Manual Review / Reject)
Pill-shaped (`radius-pill`), 4px/10px padding, `text-caption` weight 500, dot + label:

| Decision | Badge bg | Badge text |
|---|---|---|
| Approved | `color-success-bg` | `color-success` |
| Manual Review | `color-warning-bg` | `color-warning` |
| Rejected | `color-danger-bg` | `color-danger` |

These three are the **only** semantic colors in the system — never reused for anything unrelated to decision/validation state.

### 6.4 Tables
- Header row: `text-body-strong`, `color-text-secondary`, `bg: color-bg-subtle`, `border-bottom: border-strong`.
- Body rows: `text-body`, `border-bottom: border-default`, 16px vertical padding per cell.
- Row hover: `bg: color-accent-light`, transition 100ms — signals clickability on rows that open a detail view.
- Numeric columns (amount, scores) right-aligned; status column renders the badge from §6.3.

### 6.5 Forms
- Label: `text-body-strong`, `color-text-primary`, 8px below it to the input.
- Input: `border-default`, `radius-sm`, 10px/12px padding, `color-bg` background; focus state: `border-color: color-secondary` + 2px `color-accent-light` outline ring — no color other than the palette above.
- Helper text: `text-caption`, `color-text-secondary`; error state: `color-danger` text + `color-danger` border, no icon clutter.

### 6.6 Sidebar Navigation
- Fixed width 260px, `bg: color-primary`, full viewport height.
- Nav item (inactive): `text-body-strong`, `color-text-on-primary` at 80% opacity, icon + label, 12px/16px padding.
- Nav item (active): `bg: color-accent-light` tint over navy is not readable — instead active state uses a 3px `color-secondary` left border + `bg: rgba(255,255,255,0.08)` + full-opacity white text.
- Hover (inactive item): `bg: rgba(255,255,255,0.06)`, 100ms transition — subtle only.

### 6.7 Charts & Data Visualization
- Use `color-secondary` as the single default series color; use the three status colors only when the chart is literally showing Approve/Manual Review/Reject breakdown (e.g., a donut of today's decisions).
- Gridlines: `color-border`, never darker. Axis labels: `text-caption`, `color-text-secondary`.
- No 3D effects, no gradient fills on bars/areas.

## 7. Motion

- Transitions limited to `background-color`, `border-color`, `box-shadow`, 100–150ms ease, on hover/focus only.
- No page-transition animation, no skeleton shimmer beyond a simple static placeholder, no decorative motion.

## 8. Responsive Behavior

- **Desktop** (≥1280px): fixed 260px sidebar + content, as described above.
- **Tablet** (768–1279px): sidebar collapses to icon-only (64px) with labels on hover/tap; tables scroll horizontally inside their own container rather than reflowing into cards.
- Mobile phone layout is explicitly out of scope per the project brief (desktop/tablet only).

## 9. Implementation Mapping (for M1/M2 — not implemented yet)

When frontend work starts, these tokens map directly to a Tailwind theme extension (`tailwind.config.js`), so components consume `bg-primary`, `text-secondary`, `shadow-card`, etc. rather than raw hex values or ad-hoc classes:

```js
// Reference only — not applied until frontend implementation begins
theme: {
  extend: {
    colors: {
      primary: { DEFAULT: '#0B2447', hover: '#0F2F5C' },
      secondary: { DEFAULT: '#1D5FC2', hover: '#174DA0' },
      accent: { light: '#E8F0FC' },
      surface: { DEFAULT: '#FFFFFF', subtle: '#F5F8FC' },
      border: { DEFAULT: '#E1E8F0', strong: '#C7D4E3' },
      text: { primary: '#0F1B2D', secondary: '#5B6B82', onPrimary: '#FFFFFF' },
      success: { DEFAULT: '#15803D', bg: '#E7F6EC' },
      warning: { DEFAULT: '#B45309', bg: '#FDF1DC' },
      danger: { DEFAULT: '#B91C1C', bg: '#FBE9E9' },
    },
    borderRadius: { sm: '4px', md: '8px', pill: '999px' },
    boxShadow: {
      card: '0 1px 2px rgba(15,27,45,0.04), 0 1px 8px rgba(15,27,45,0.06)',
      'card-hover': '0 2px 4px rgba(15,27,45,0.06), 0 4px 16px rgba(15,27,45,0.08)',
    },
  },
}
```

A shared component library (`Button`, `Card`, `Badge`, `Table`, `FormField`, `Sidebar`) implementing these tokens is built once at the start of frontend work and reused by every module — no module re-implements its own button or card styling.
