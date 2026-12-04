import { useCallback, useEffect, useState } from 'react'
import { AlertCircle, CheckCircle2 } from 'lucide-react'
import { Button } from './ui/Button'
import {
  ApiError,
  getConfirmations,
  putConfirmation,
  type ConfirmAction,
  type ConfirmFieldName,
  type ConfirmationFieldState,
  type ConfirmationStatusName,
} from '../lib/api'

/** The eight PaddleOCR-extracted fields, in cheque order. EXPECTED_PAYEE is separate: operator-entered, never OCR output. */
const OCR_FIELDS: ConfirmFieldName[] = ['ACCOUNT_NUMBER', 'AMOUNT', 'AMOUNT_WORDS', 'BANK_NAME', 'CHEQUE_DATE', 'CHEQUE_NUMBER', 'IFSC', 'PAYEE_NAME']

const LABELS: Record<ConfirmFieldName, string> = {
  ACCOUNT_NUMBER: 'Account number',
  AMOUNT: 'Amount (numeric, ₹ assumed)',
  AMOUNT_WORDS: 'Amount in words',
  BANK_NAME: 'Bank name',
  CHEQUE_DATE: 'Cheque date',
  CHEQUE_NUMBER: 'Cheque number',
  IFSC: 'IFSC code',
  PAYEE_NAME: 'Payee name',
  EXPECTED_PAYEE: 'Expected payee (optional)',
  ACCOUNT_HOLDER_NAME: 'Account holder name (optional)',
}

const STATUS_LABELS: Record<ConfirmationStatusName | 'UNCONFIRMED', string> = {
  UNCONFIRMED: 'Unconfirmed',
  CONFIRMED_AS_READ: 'Confirmed as read',
  CORRECTED: 'Corrected',
  MARKED_UNREADABLE: 'Cannot read',
}

const VERIFICATION_LABELS: Record<string, string> = {
  EVALUATED_RULE: 'rule-checked',
  PROXY_CONSISTENCY: 'consistency-checked',
  UNVERIFIED_HEURISTIC: 'unverified',
}

/** Amounts are shown with the rupee sign (currency is assumed, never stored). */
const show = (field: ConfirmFieldName, v: string) => (field === 'AMOUNT' ? `₹${v}` : v)

const HINTS: Partial<Record<ConfirmFieldName, string>> = {
  ACCOUNT_NUMBER: 'Digits only (9-18). Kept as text, leading zeros preserved.',
  AMOUNT: 'Numbers only, up to 2 decimals, no commas (for example 1500.50). Must be more than zero.',
  AMOUNT_WORDS: 'Letters only, for example "One thousand five hundred only".',
  BANK_NAME: 'The bank printed on the cheque.',
  CHEQUE_DATE: 'Format yyyy-mm-dd.',
  CHEQUE_NUMBER: 'Exactly 6 digits. Kept as text, leading zeros preserved.',
  IFSC: '11 characters: 4 letters, 0, then 6 letters or digits. Case is normalised.',
  EXPECTED_PAYEE: 'The payee this cheque should be made out to, if known. Used only by validation; nothing is assumed when empty.',
  ACCOUNT_HOLDER_NAME: 'The account holder name printed on the cheque, if any. It is compared only with the bank account-holder record, never with the payee, and a name near the signature is not proof of ownership.',
}

interface Props {
  chequeId: string
  token: string
  canWrite: boolean
  onChanged: () => void
}

type Message = { kind: 'error' | 'ok'; text: string }

/** Operator confirmation of OCR-read fields. The OCR reading is only a suggestion until the operator confirms or corrects it. */
export function ConfirmationSection({ chequeId, token, canWrite, onChanged }: Props) {
  const [fields, setFields] = useState<ConfirmationFieldState[] | null>(null)
  const [loadError, setLoadError] = useState<string | null>(null)
  const [busy, setBusy] = useState<ConfirmFieldName | null>(null)
  const [drafts, setDrafts] = useState<Partial<Record<ConfirmFieldName, string>>>({}) // one draft per field: editing one never touches another
  const [messages, setMessages] = useState<Partial<Record<ConfirmFieldName, Message>>>({})

  const load = useCallback(async () => {
    try {
      setFields((await getConfirmations(token, chequeId)).fields)
    } catch (e) {
      setLoadError(e instanceof Error ? e.message : 'Could not load the confirmations.')
    }
  }, [token, chequeId])

  useEffect(() => {
    void load()
  }, [load])

  const setMessage = (f: ConfirmFieldName, m: Message | null) =>
    setMessages((cur) => {
      const next = { ...cur }
      if (m) next[f] = m
      else delete next[f]
      return next
    })

  async function act(f: ConfirmationFieldState, action: ConfirmAction, value?: string) {
    setBusy(f.field)
    setMessage(f.field, null)
    try {
      await putConfirmation(token, chequeId, f.field, { action, value, expectedVersion: f.current?.version ?? 0 })
      setDrafts((d) => {
        const next = { ...d }
        delete next[f.field]
        return next
      })
      await load()
      setMessage(f.field, { kind: 'ok', text: action === 'CORRECT' ? 'Correction saved.' : action === 'CONFIRM_AS_READ' ? 'Confirmed as read.' : 'Marked as cannot read.' })
      onChanged()
    } catch (e) {
      if (e instanceof ApiError && e.status === 409) {
        setMessage(f.field, { kind: 'error', text: 'This field was changed by someone else. The latest values were reloaded.' })
        await load()
      } else {
        setMessage(f.field, { kind: 'error', text: e instanceof Error ? e.message : 'Could not save the confirmation.' })
      }
    } finally {
      setBusy(null)
    }
  }

  function card(f: ConfirmationFieldState) {
    const label = LABELS[f.field]
    const status = f.current?.status ?? 'UNCONFIRMED'
    const hasOcr = f.ocr?.value != null
    const isExpected = f.field === 'EXPECTED_PAYEE' || f.field === 'ACCOUNT_HOLDER_NAME'
    const baseline = f.current?.value ?? f.ocr?.value ?? ''
    const draft = drafts[f.field] ?? baseline
    const msg = messages[f.field]
    const unchanged = draft.trim() === (f.current?.value ?? '')
    const inputId = `cf-${f.field}`
    return (
      <li key={f.field} className="space-y-2 rounded-md border border-border bg-surface px-4 py-3 text-sm">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <label htmlFor={inputId} className="font-medium">{label}</label>
          <span
            className={`rounded-pill px-2.5 py-0.5 text-xs font-medium ${status === 'UNCONFIRMED' ? 'bg-surface-subtle text-text-secondary' : 'bg-accent-light text-secondary'}`}
          >
            {STATUS_LABELS[status]}
          </span>
        </div>

        {!isExpected && (
          <p className="text-text-secondary">
            Original OCR: {hasOcr ? <strong className="font-semibold text-text-primary">{show(f.field, f.ocr!.value!)}</strong> : 'nothing read'}
            {hasOcr && f.ocr!.confidence != null && ` (${Math.round(f.ocr!.confidence * 100)}%, ${VERIFICATION_LABELS[f.ocr!.verification ?? ''] ?? 'unverified'})`}
          </p>
        )}
        {f.current?.value && (
          <p>
            Confirmed value: <strong className="font-semibold">{show(f.field, f.current.value)}</strong>{' '}
            <span className="text-xs text-text-secondary">by {f.current.confirmedBy}</span>
          </p>
        )}
        {f.suggestion && status !== 'CONFIRMED_AS_READ' && status !== 'CORRECTED' && (
          <div className="flex flex-wrap items-center gap-2 rounded-md bg-accent-light px-3 py-2">
            <span>Possible match in banking records ending {f.suggestion.maskedAccount.slice(-4)}. It is not used until you confirm it.</span>
            {canWrite && (
              <Button variant="secondary" className="!px-3 !py-1" loading={busy === f.field} onClick={() => void act(f, 'CONFIRM_AS_READ')}>
                Use this
              </Button>
            )}
          </div>
        )}

        {canWrite && (
          <form
            className="space-y-2"
            onSubmit={(e) => {
              e.preventDefault()
              void act(f, 'CORRECT', draft)
            }}
          >
            <input
              id={inputId}
              aria-label={`${label} value`}
              value={draft}
              onChange={(e) => setDrafts((d) => ({ ...d, [f.field]: e.target.value }))}
              inputMode={f.field === 'AMOUNT' ? 'decimal' : undefined}
              autoComplete="off"
              className="w-full min-w-0 rounded-sm border border-border px-3 py-1.5 text-sm"
            />
            {HINTS[f.field] && <p className="text-xs text-text-secondary">{HINTS[f.field]}</p>}
            <div className="flex flex-wrap gap-2">
              <Button type="submit" className="!px-3 !py-1.5" loading={busy === f.field} disabled={draft.trim() === '' || unchanged} aria-label={`${isExpected ? 'Set' : 'Save correction for'} ${label}`}>
                {isExpected ? 'Set' : 'Save correction'}
              </Button>
              {hasOcr && !isExpected && (
                <Button type="button" variant="secondary" className="!px-3 !py-1.5" loading={busy === f.field} aria-label={`Confirm ${label} as read`} onClick={() => void act(f, 'CONFIRM_AS_READ')}>
                  Confirm as read
                </Button>
              )}
              <Button type="button" variant="secondary" className="!px-3 !py-1.5" disabled={busy === f.field} aria-label={`${label}: cannot read`} onClick={() => void act(f, 'MARK_UNREADABLE')}>
                {isExpected ? 'None' : 'Cannot read'}
              </Button>
            </div>
          </form>
        )}

        {msg && (
          <div
            role={msg.kind === 'error' ? 'alert' : 'status'}
            className={`flex items-start gap-2 rounded-md px-3 py-2 text-xs ${msg.kind === 'error' ? 'bg-danger-bg text-danger' : 'bg-accent-light text-secondary'}`}
          >
            {msg.kind === 'error' ? <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" /> : <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />}
            <span>{msg.text}</span>
          </div>
        )}
      </li>
    )
  }

  const byName = new Map((fields ?? []).map((f) => [f.field, f]))
  const ocrCards = OCR_FIELDS.map((n) => byName.get(n)).filter((f): f is ConfirmationFieldState => !!f)
  const operatorEntered = (['ACCOUNT_HOLDER_NAME', 'EXPECTED_PAYEE'] as ConfirmFieldName[]).map((n) => byName.get(n)).filter((f): f is ConfirmationFieldState => !!f)

  return (
    <section aria-label="Confirm extracted values" className="cd-panel">
      <div>
        <h3 className="text-base font-semibold text-text-primary">Confirm extracted values</h3>
        <p className="text-xs text-text-secondary">
          All eight fields are read from the image automatically and are unverified. The original OCR reading is always kept; your correction is stored beside it. Validation only uses values you confirm or correct here.
        </p>
      </div>

      {loadError && (
        <div role="alert" className="flex items-start gap-2 rounded-md bg-danger-bg px-4 py-3 text-sm text-danger">
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>{loadError}</span>
        </div>
      )}

      {!fields && !loadError && <p className="text-sm text-text-secondary">Loading…</p>}

      <ul className="grid gap-3 md:grid-cols-2">{ocrCards.map(card)}</ul>

      {operatorEntered.length > 0 && (
        <div className="space-y-2">
          <h4 className="text-sm font-semibold text-text-primary">Validation inputs (entered by you, not read by OCR)</h4>
          <ul className="grid gap-3 md:grid-cols-2">{operatorEntered.map(card)}</ul>
        </div>
      )}
      {!canWrite && <p className="text-xs text-text-secondary">You have view-only access: confirmations cannot be changed.</p>}
    </section>
  )
}
