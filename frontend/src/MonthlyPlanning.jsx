import { apiFetch } from './api'
import { useEffect, useState } from 'react'
import Subscriptions from './Subscriptions'

const money = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' })
const amounts = value => value == null ? '—' : money.format(value)
const statusLabels = {
  'no-budget': 'No budget',
  within: 'Within budget',
  near: 'Near limit',
  'at-limit': 'At limit',
  over: 'Over budget',
  'forecast-over': 'Forecast over budget',
}
const cycleLabels = { WEEKLY: 'Weekly', FORTNIGHTLY: 'Every two weeks', MONTHLY: 'Monthly' }

async function loadPlan(month, signal) {
  const response = await apiFetch('/api/expenses/planning?' + new URLSearchParams({ month }), { signal })
  if (!response.ok) throw new Error('Could not load the spending plan.')
  return response.json()
}

export default function MonthlyPlanning({ month, expenseVersion, page }) {
  const [plan, setPlan] = useState(null)
  const [error, setError] = useState('')
  const [editing, setEditing] = useState(null)
  const [value, setValue] = useState('')
  const [saving, setSaving] = useState(false)
  const [refresh, setRefresh] = useState(0)
  const [notice, setNotice] = useState('')

  useEffect(() => {
    const controller = new AbortController()
    loadPlan(month, controller.signal).then(result => {
      setPlan(result)
      setError('')
    }).catch(failure => {
      if (!controller.signal.aborted) setError(failure.message)
    })
    return () => controller.abort()
  }, [month, expenseVersion, refresh])

  async function saveBudget(method) {
    setSaving(true)
    setError('')
    setNotice('')
    try {
      const path = '/api/expenses/planning/' + month + '/budgets/' + editing
      const options = method === 'PUT'
        ? { method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ amount: value }) }
        : { method }
      const response = await apiFetch(path, options)
      if (!response.ok) throw new Error('Could not save the budget. Please check the amount and try again.')
      setEditing(null)
      setRefresh(version => version + 1)
      setNotice(method === 'PUT' ? 'Budget saved.' : 'Budget removed.')
    } catch (failure) {
      setError(failure.message)
    } finally {
      setSaving(false)
    }
  }

  return <section id="monthly-planning" className="mb-6 rounded-2xl border border-line bg-card p-5">
    {error && <div role="alert" className="mt-3 text-sm text-alert">
      {error} {!plan && <button className="ml-2 underline" onClick={() => setRefresh(version => version + 1)}>Retry</button>}
    </div>}
    {notice && <p role="status" className="mt-3 text-sm text-muted">{notice}</p>}
    {!plan && !error && <p role="status" className="mt-3 text-sm text-muted">Loading spending plan…</p>}
    {plan && page === '/monthly-planning' && <>
      <div className="mt-4 overflow-x-auto">
        <table className="w-full whitespace-nowrap text-left text-sm">
          <thead className="bg-surface text-muted"><tr>
            {['Category', 'Spent', 'Budget', 'Remaining', 'Month-end', 'Status', ''].map(heading =>
              <th key={heading} scope="col" className="px-3 py-2">{heading}</th>)}
          </tr></thead>
          <tbody>
            {plan.categories.map(row => <tr key={row.category} className="border-b border-line">
              <th scope="row" className="px-3 py-2.5">{row.category}</th>
              <td className="px-3 py-2.5">{amounts(row.spent)}</td>
              <td className="px-3 py-2.5">{amounts(row.budget)}</td>
              <td className="px-3 py-2.5">{amounts(row.remaining)}</td>
              <td className="px-3 py-2.5">
                {amounts(row.forecast)}
                {row.recurringDue > 0 && <div className="text-xs text-muted">{money.format(row.recurringDue)} recurring due</div>}
              </td>
              <td className={'px-3 py-2.5 ' + (['over', 'forecast-over', 'at-limit', 'near'].includes(row.status) ? 'font-semibold text-alert' : 'text-muted')}>
                {statusLabels[row.status]}
              </td>
              <td className="px-3 py-2.5 text-right">
                <button className="secondary" disabled={saving} aria-label={row.category + ' budget'} onClick={() => {
                  setEditing(row.category)
                  setValue(row.budget ?? '')
                  setError('')
                }}>{row.budget == null ? 'Set budget' : 'Edit'}</button>
              </td>
            </tr>)}
          </tbody>
        </table>
      </div>
      {editing && <form className="mt-4 flex flex-wrap items-end gap-2 rounded-xl bg-surface p-3"
        onSubmit={event => { event.preventDefault(); void saveBudget('PUT') }}>
        <label><span className="caption">{editing} budget (₹)</span>
          <input autoFocus className="field" type="number" min="0.01" max="9999999999.99" step="0.01" required
            value={value} disabled={saving} onChange={event => setValue(event.target.value)} />
        </label>
        <button className="primary" disabled={saving}>{saving ? 'Saving…' : 'Save budget'}</button>
        {plan.categories.some(row => row.category === editing && row.budget != null) &&
          <button type="button" className="secondary" disabled={saving} onClick={() => saveBudget('DELETE')}>Remove budget</button>}
        <button type="button" className="secondary" disabled={saving} onClick={() => setEditing(null)}>Cancel</button>
      </form>}
      <p className="mt-3 text-sm text-muted">
        {plan.period === 'past' ? 'Month-end shows recorded spending for the completed month.'
          : plan.period === 'future' ? 'Tracked renewals are shown for this month. Full forecasts appear once the month starts.'
          : 'Estimates combine spending so far, upcoming renewals and recurring charges, and recent daily pacing.'}
      </p>
    </>}
    {plan && page === '/subscriptions' && <Subscriptions plan={plan} onChange={() => setRefresh(version => version + 1)} />}
    {plan && page === '/subscriptions' && <section id="recurring-charges" className="mt-6 min-w-0 border-t border-line pt-4">
      <h2 className="font-display text-3xl">Recurring charges</h2>
          {plan.recurring.length === 0 && <p className="mt-1 text-sm text-muted">No recurring patterns found for this month.</p>}
          <ul className="divide-y divide-line">
            {plan.recurring.map(row => <li key={row.evidence.at(-1).id} className="break-words py-2.5 text-sm">
              <p className="font-semibold">{row.merchant} · {money.format(row.amount)}</p>
              <p className="text-muted">{cycleLabels[row.cadence]} · {row.category} · Expected {row.nextDate}</p>
              {row.possibleSubscription && <p className="text-muted">Possible subscription</p>}
              {row.priceIncrease && <p className="font-semibold text-alert">Price rose from {money.format(row.previousAmount)}</p>}
              <Evidence rows={row.evidence} label="Recent charges" />
            </li>)}
          </ul>
    </section>}
    {plan && page === '/transaction-review' && <section id="unusual-charges" className="min-w-0">
      <h2 className="font-display text-3xl">Unusual charges</h2>
          {plan.anomalies.length === 0 && <p className="mt-1 text-sm text-muted">No unusual charges found for this month.</p>}
          <ul className="divide-y divide-line">
            {plan.anomalies.map(row => <li key={row.expense.id} className="break-words py-2.5 text-sm">
              <p className="font-semibold">{row.expense.description} · {money.format(row.expense.amount)}</p>
              <p className="text-muted">#{row.expense.id} · {row.expense.date} · {row.category}</p>
              <p className="text-muted">Compared with a median of {money.format(row.median)} across {row.sampleSize} prior {row.comparedBy} charges.</p>
              <Evidence rows={row.evidence} label="Recent comparison charges" />
            </li>)}
          </ul>
    </section>}
  </section>
}

function Evidence({ rows, label }) {
  return <details className="mt-1 text-sm text-muted">
    <summary className="cursor-pointer">{label}</summary>
    <ul className="mt-1 list-disc pl-5">
      {rows.map(row => <li key={row.id}>#{row.id} · {row.date} · {row.description} · {money.format(row.amount)}</li>)}
    </ul>
  </details>
}
