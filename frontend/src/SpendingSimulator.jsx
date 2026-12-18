import { useEffect, useState } from 'react'
import { apiFetch } from './api'

const categories = ['Food', 'Transport', 'Shopping', 'Bills', 'Health', 'Entertainment', 'Other']
const money = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' })
const format = amount => money.format(amount)

export default function SpendingSimulator() {
  const [mode, setMode] = useState('category')
  const [category, setCategory] = useState('Food')
  const [percent, setPercent] = useState('20')
  const [weekly, setWeekly] = useState('1')
  const [subscription, setSubscription] = useState('')
  const [subscriptions, setSubscriptions] = useState([])
  const [subscriptionError, setSubscriptionError] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [result, setResult] = useState(null)

  useEffect(() => {
    const controller = new AbortController()
    apiFetch('/api/expenses/subscriptions', { signal: controller.signal })
      .then(response => {
        if (!response.ok) throw new Error()
        return response.json()
      })
      .then(setSubscriptions)
      .catch(() => { if (!controller.signal.aborted) setSubscriptionError(true) })
    return () => controller.abort()
  }, [])

  async function calculate(event) {
    event.preventDefault()
    const body = {}
    if (mode === 'category') Object.assign(body, { category, reductionPercent: Number(percent) })
    if (mode === 'delivery') body.deliveryOrdersPerWeek = Number(weekly)
    if (subscription) body.subscriptionId = subscription
    setBusy(true)
    setError('')
    setResult(null)
    try {
      const response = await apiFetch('/api/expenses/scenarios', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(body),
      })
      const answer = await response.json().catch(() => null)
      if (!response.ok || !answer) throw new Error(answer?.detail || 'Could not calculate the scenario. Try again.')
      setResult(answer)
    } catch (failure) {
      setError(failure.message)
    } finally {
      setBusy(false)
    }
  }

  return <details className="mt-5 border-t border-line pt-4">
    <summary className="cursor-pointer font-semibold">What-if spending simulator</summary>
    <form className="mt-3 grid items-end gap-3 sm:grid-cols-2" onSubmit={calculate}
      onChange={() => { setResult(null); setError('') }}>
      <label><span className="caption">Spending change</span>
        <select className="field" value={mode} onChange={event => setMode(event.target.value)} disabled={busy}>
          <option value="category">Reduce a category</option>
          <option value="delivery">Limit food delivery</option>
          <option value="none">Subscription only</option>
        </select>
      </label>
      {mode === 'category' && <>
        <label><span className="caption">Category</span>
          <select className="field" value={category} onChange={event => setCategory(event.target.value)} disabled={busy}>
            {categories.map(name => <option key={name}>{name}</option>)}
          </select>
        </label>
        <label><span className="caption">Reduction (%)</span>
          <input className="field" type="number" min="0" max="100" step="1" required value={percent}
            onChange={event => setPercent(event.target.value)} disabled={busy} />
        </label>
      </>}
      {mode === 'delivery' && <label><span className="caption">Maximum orders per week</span>
        <input className="field" type="number" min="0" max="100" step="1" required value={weekly}
          onChange={event => setWeekly(event.target.value)} disabled={busy} />
      </label>}
      <label><span className="caption">Subscription to cancel (optional)</span>
        <select className="field" value={subscription} onChange={event => setSubscription(event.target.value)} disabled={busy || subscriptionError}>
          <option value="">{subscriptionError ? 'Could not load subscriptions' : subscriptions.length ? 'None' : 'No tracked subscriptions'}</option>
          {subscriptions.map(row => <option key={row.id} value={row.id}>{row.merchant} · {row.category}</option>)}
        </select>
      </label>
      <button className="primary justify-self-start" disabled={busy || (mode === 'none' && !subscription)}>
        {busy ? 'Calculating…' : 'Estimate savings'}
      </button>
    </form>
    {error && <p role="alert" className="mt-3 text-sm text-alert">{error}</p>}
    {result && <ScenarioResult result={result} />}
  </details>
}

export function ScenarioResult({ result }) {
  const hasSpendingEstimate = result.spendingScope && result.matchedExpenses > 0
  return <div className="mt-4 rounded-xl bg-surface p-4 text-sm" aria-live="polite">
    <h2 className="text-lg font-semibold">Estimated monthly savings {format(result.monthlySavings)}</h2>
    {result.aiAnalysis && <p className="mt-2">{result.aiAnalysis}</p>}
    {result.spendingScope && <div className="mt-2">
      {hasSpendingEstimate ? <>
        <p>{result.spendingScope} · {format(result.spendingBaseline)} estimated monthly baseline → {format(result.spendingAfter)} with this change.</p>
        <p className="mt-1 text-muted">Based on {result.matchedExpenses} matching expenses over {result.observedDays} days ({result.start} to {result.end}), scaled to an average month.</p>
      </> : <p>No matching {result.spendingScope.toLowerCase()} expenses in the last 90 days to estimate savings from this change.</p>}
      {result.reductionPercent != null && <p className="mt-1 text-muted">Assumes a {result.reductionPercent}% reduction.</p>}
      {result.deliveryOrdersPerWeek != null && <p className="mt-1 text-muted">
        Assumes up to {result.deliveryOrdersPerWeek} orders per week{result.averageDeliveryCost != null && ' at ' + format(result.averageDeliveryCost) + ' per order'}.
        Delivery matches Food expenses containing “delivery”, “Swiggy”, or “Zomato”.
      </p>}
    </div>}
    {result.subscriptionMerchant && <p className="mt-2">Cancelling {result.subscriptionMerchant} adds {format(result.subscriptionSavings)} in average monthly savings.</p>}
    <p className="mt-2 text-muted">Estimates only. Your expenses and subscriptions stay as they are.</p>
    {result.evidence.length > 0 && <details className="mt-2">
      <summary className="cursor-pointer font-semibold">Supporting expenses ({result.evidence.length} of {result.matchedExpenses})</summary>
      <ul className="mt-1 divide-y divide-line">
        {result.evidence.map(row => <li className="break-words py-2" key={row.id}>
          #{row.id} · {row.date} · {row.description} · {format(row.amount)}
        </li>)}
      </ul>
    </details>}
  </div>
}
