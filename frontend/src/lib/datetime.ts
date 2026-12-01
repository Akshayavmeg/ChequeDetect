/** One date/time format for every screen: the viewer's locale and time zone, with the zone abbreviation so two people in different zones can still reconcile what they see. */
const FMT = new Intl.DateTimeFormat(undefined, { year: 'numeric', month: 'short', day: '2-digit', hour: '2-digit', minute: '2-digit', timeZoneName: 'short' })
export function formatDateTime(iso: string | null | undefined): string {
  if (!iso) return '—'
  const d = new Date(iso)
  return Number.isNaN(d.getTime()) ? '—' : FMT.format(d)
}
