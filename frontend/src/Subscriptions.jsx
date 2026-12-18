import { apiFetch } from './api'
import { useState } from 'react'

const endpoint = '/api/expenses/subscriptions'
const categories = ['Food', 'Transport', 'Shopping', 'Bills', 'Health', 'Entertainment', 'Other']
const frequencies = { WEEKLY: 'Weekly', FORTNIGHTLY: 'Every two weeks', MONTHLY: 'Monthly', YEARLY: 'Yearly' }
const money = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' })

export default function Subscriptions({ plan, onChange }) {
  const [draft, setDraft] = useState(null)
  const [removing, setRemoving] = useState(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const tracked = plan.subscriptions ?? []
  const detected = plan.recurring.filter(row => row.possibleSubscription && !tracked.some(subscription =>
    subscription.category === row.category && subscription.merchantKey === row.merchantKey))

  function edit(entry) {
    setRemoving(null)
    setError('')
    setNotice('')
    setDraft(entry)
  }

  async function save(method, id, body) {
    setBusy(true)
    setError('')
    setNotice('')
    try {
      const response = await apiFetch(endpoint + (id ? '/' + id : ''), {
        method,
        ...(body && { headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) }),
      })
      if (!response.ok) {
        const problem = await response.json().catch(() => null)
        throw new Error(problem?.detail || 'Could not save the subscription. Check the fields and try again.')
      }
      setDraft(null)
      setRemoving(null)
      setNotice(method === 'DELETE' ? 'Subscription removed.' : 'Subscription saved.')
      onChange()
    } catch (failure) {
      setError(failure.message)
    } finally {
      setBusy(false)
    }
  }

  function submit(event) {
    event.preventDefault()
    const { id, merchant, category, amount, frequency, firstRenewal } = draft
    void save(id ? 'PUT' : 'POST', id, { merchant: merchant.trim(), category, amount, frequency, firstRenewal })
  }

  const field = name => ({
    value: draft[name],
    disabled: busy,
    onChange: event => setDraft({ ...draft, [name]: event.target.value }),
  })

  return <section id="subscriptions">
    <div className="flex flex-wrap items-center justify-between gap-2">
      <button className="secondary" disabled={busy} onClick={() => edit({
        merchant: '', category: 'Bills', amount: '', frequency: 'MONTHLY', firstRenewal: '',
      })}>Add subscription</button>
    </div>
    {notice && <p className="mt-2 text-sm text-muted" role="status">{notice}</p>}
    {error && <p className="mt-2 text-sm text-alert" role="alert">{error}</p>}
    {draft && <form onSubmit={submit} className="mt-3 grid gap-3 rounded-xl bg-surface p-3 sm:grid-cols-2 lg:grid-cols-3">
      <label><span className="caption">Merchant</span><input className="field" required maxLength={120} {...field('merchant')} /></label>
      <label><span className="caption">Category</span><select className="field" {...field('category')}>
        {categories.map(category => <option key={category}>{category}</option>)}
      </select></label>
      <label><span className="caption">Amount (₹)</span><input className="field" required type="number" min="0.01" max="9999999999.99" step="0.01" {...field('amount')} /></label>
      <label><span className="caption">Billing frequency</span><select className="field" {...field('frequency')}>
        {Object.entries(frequencies).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
      </select></label>
      <label><span className="caption">{draft.id ? 'First tracked renewal' : 'Next charge date'}</span>
        <input className="field" required type="date" min="1900-01-01" max="9999-12-31" {...field('firstRenewal')} />
      </label>
      <div className="flex items-end gap-2">
        <button className="primary" disabled={busy || !draft.merchant.trim()}>Save subscription</button>
        <button className="secondary" type="button" disabled={busy} onClick={() => edit(null)}>Cancel</button>
      </div>
    </form>}
    {tracked.length === 0 && <p className="mt-2 text-sm text-muted">No subscriptions tracked yet.</p>}
    <ul className="divide-y divide-line">
      {tracked.map(row => <li className="flex flex-wrap items-center justify-between gap-2 py-2 text-sm" key={row.id}>
        <div className="min-w-0 break-words">
          <p className="font-semibold">{row.merchant} · {money.format(row.amount)}</p>
          <p className="text-muted">{row.category} · {frequencies[row.frequency]} · Schedule starts {row.firstRenewal}</p>
        </div>
        <div className="flex gap-2">
          <button className="secondary" disabled={busy} onClick={() => edit(row)}>Edit</button>
          <button className="secondary" disabled={busy} onClick={() => {
            edit(null)
            setRemoving(row)
          }}>Remove</button>
        </div>
      </li>)}
    </ul>
    {removing && <div className="mt-2 flex flex-wrap items-center gap-2 rounded-lg bg-surface p-3 text-sm">
      <span>Stop tracking {removing.merchant}?</span>
      <button className="secondary text-alert" disabled={busy} onClick={() => save('DELETE', removing.id)}>Confirm removal</button>
      <button className="secondary" disabled={busy} onClick={() => setRemoving(null)}>Cancel</button>
    </div>}
    {!!detected.length && <div className="mt-3">
      <h4 className="text-sm font-semibold">Detected subscriptions</h4>
      <ul className="divide-y divide-line">
        {detected.map(row => <li key={row.evidence.at(-1).id} className="flex flex-wrap items-center justify-between gap-2 py-2 text-sm">
          <span>{row.merchant} · {money.format(row.amount)} · {frequencies[row.cadence]} · Expected {row.nextDate}</span>
          <button className="secondary" disabled={busy} onClick={() => edit({
            merchant: row.merchant, category: row.category, amount: row.amount, frequency: row.cadence,
            firstRenewal: row.nextDate,
          })}>Confirm subscription</button>
        </li>)}
      </ul>
    </div>}
    {!!plan.renewals?.length && <div className="mt-3">
      <h4 className="text-sm font-semibold">Renewals for {plan.month}</h4>
      <ul className="divide-y divide-line">
        {plan.renewals.map(row => <li key={row.subscriptionId + '/' + row.date} className="flex flex-wrap justify-between gap-2 py-2 text-sm">
          <span>{row.date} · {row.merchant} · {money.format(row.amount)}</span>
          <span className="text-muted">{row.expenseId ? 'Recorded · #' + row.expenseId
            : row.date < plan.asOf ? 'No matching charge' : 'Upcoming'}</span>
        </li>)}
      </ul>
    </div>}
  </section>
}
