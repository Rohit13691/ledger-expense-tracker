import { apiFetch } from './api'
import { useEffect, useState } from 'react'

const endpoint = '/api/expenses/review/duplicates'
const money = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' })
const date = new Intl.DateTimeFormat('en-IN', { dateStyle: 'medium', timeZone: 'UTC' })
const pairId = ({ first, second }) => first.id + '/' + second.id

export default function TransactionReview({ expenseVersion, onEdit, onRemove }) {
  const [pairs, setPairs] = useState(null)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  const [status, setStatus] = useState('')
  const [revision, setRevision] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    apiFetch(endpoint, { signal: controller.signal })
      .then(response => {
        if (!response.ok) throw new Error('Could not load possible duplicates.')
        return response.json()
      })
      .then(result => {
        if (controller.signal.aborted) return
        setPairs(result)
        setError('')
      })
      .catch(() => {
        if (!controller.signal.aborted) setError('Could not load possible duplicates.')
      })
    return () => controller.abort()
  }, [expenseVersion, revision])

  async function keepBoth(pair) {
    setSaving(true)
    setError('')
    setStatus('')
    try {
      const response = await apiFetch(endpoint + '/' + pairId(pair) + '/keep', { method: 'PUT' })
      if (!response.ok) throw new Error('Could not save this decision. Refresh the matches and try again.')
      setPairs(rows => rows.filter(row => pairId(row) !== pairId(pair)))
      setStatus('Both expenses kept.')
      setRevision(value => value + 1)
    } catch (failure) {
      setError(failure.message)
    } finally {
      setSaving(false)
    }
  }

  return <section id="transaction-review" className="mb-6 rounded-2xl border border-line bg-card p-5">
    <h2 className="font-display text-3xl">Possible duplicates</h2>
    <p className="mt-1 text-sm text-muted">Review expenses with the same merchant and date that differ by ₹1 or less.</p>
    {error && <p role="alert" className="mt-3 text-sm text-alert">
      {error} <button className="underline" onClick={() => setRevision(value => value + 1)}>Refresh matches</button>
    </p>}
    {status && <p role="status" className="mt-3 text-sm text-muted">{status}</p>}
    {!pairs && !error && <p role="status" className="mt-3 text-sm text-muted">Checking for possible duplicates…</p>}
    {pairs?.length === 0 && <p className="mt-3 text-sm text-muted">No possible duplicates to review.</p>}
    {!!pairs?.length && <ul className="mt-4 space-y-3">
      {pairs.map(pair => <li key={pairId(pair)} className="rounded-xl border border-line p-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h3 className="font-semibold">{pair.first.merchant || pair.first.description}</h3>
            <p className="text-sm text-muted">{date.format(new Date(pair.first.date))} · {pair.difference === 0 ? 'Same amount' : money.format(pair.difference) + ' difference'}</p>
          </div>
          <button className="secondary" disabled={saving} onClick={() => keepBoth(pair)}>Keep both</button>
        </div>
        <div className="mt-3 grid gap-3 sm:grid-cols-2">
          {[pair.first, pair.second].map(expense => <div key={expense.id} className="min-w-0 rounded-lg bg-surface p-3 text-sm">
            <p className="break-words font-semibold">{expense.description} · {money.format(expense.amount)}</p>
            <p className="mt-1 text-muted">#{expense.id} · {expense.category}</p>
            <div className="mt-2 flex flex-wrap gap-x-4 gap-y-1">
              <button className="underline" disabled={saving} aria-label={'Edit expense #' + expense.id} onClick={() => onEdit(expense)}>Edit</button>
              <button className="text-alert underline" disabled={saving} aria-label={'Remove expense #' + expense.id} onClick={() => onRemove(expense)}>Remove duplicate</button>
            </div>
          </div>)}
        </div>
      </li>)}
    </ul>}
  </section>
}
