import SpendingSimulator, { ScenarioResult } from './SpendingSimulator'
import { apiFetch } from './api'
import { useState } from 'react'

const money = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' })
const format = amount => money.format(amount)

export default function ExpenseQuestions() {
  const [question, setQuestion] = useState('')
  const [answer, setAnswer] = useState(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  async function ask(event) {
    event.preventDefault()
    setBusy(true)
    setError('')
    setAnswer(null)
    try {
      const response = await apiFetch('/api/expenses/questions', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ question: question.trim() }),
      })
      if (!response.ok) {
        const problem = await response.json().catch(() => null)
        throw new Error(problem?.detail || 'Could not answer your question. Try again.')
      }
      setAnswer(await response.json())
    } catch (failure) {
      setError(failure.message)
    } finally {
      setBusy(false)
    }
  }

  return <section id="ask-ledger" className="mb-6 rounded-2xl border border-line bg-card p-5">
    <form onSubmit={ask} className="mt-3 flex flex-wrap items-end gap-2">
      <label className="min-w-0 flex-1 basis-64">
        <span className="caption">Spending question</span>
        <input className="field w-full" value={question} maxLength={400} required disabled={busy}
          placeholder="How much did I spend on food last month?"
          onChange={event => { setQuestion(event.target.value); setAnswer(null); setError('') }} />
      </label>
      <button className="primary" disabled={busy || !question.trim()}>Ask</button>
    </form>
    <p className="mt-2 text-xs text-muted">Try “What if I cut Food by 20%?” or ask about your expenses and budgets. Ledger handles greetings and common monthly questions locally and uses Gemini for other questions.</p>
    {busy && <p role="status" className="mt-3 text-sm text-muted">Checking your expenses…</p>}
    {error && <p role="alert" className="mt-3 text-sm text-alert">{error}</p>}
    {answer?.message && !answer.current
      ? <p role="status" className="mt-4 rounded-xl bg-surface p-4 text-sm">{answer.message}</p>
      : answer?.scenario ? <ScenarioResult result={answer.scenario} />
        : answer && <Answer answer={answer} />}
    <SpendingSimulator />
  </section>
}

function Answer({ answer: { filters, current, baseline, budget, message } }) {
  const { operation, category, includes, excludes } = filters
  if (operation === 'ADVICE' && !category) return <GeneralSpendingAdvice current={current} message={message} />
  const largest = current.evidence[0]
  const drivers = baseline && [...new Set([...Object.keys(current.categories), ...Object.keys(baseline.categories)])]
    .map(name => ({ name, change: Math.round((current.categories[name] || 0) * 100) - Math.round((baseline.categories[name] || 0) * 100) }))
    .filter(row => row.change !== 0)
    .sort((a, b) => Math.abs(b.change) - Math.abs(a.change))
  return <div className="mt-4 rounded-xl bg-surface p-4 text-sm" aria-live="polite">
    {operation === 'LARGEST' && largest
      ? <p className="font-semibold">{largest.description} · {format(largest.amount)} · {largest.date} · #{largest.id}</p>
      : <p className="font-semibold">{current.count} matching {current.count === 1 ? 'expense' : 'expenses'} · {format(current.total)}</p>}
    <p className="mt-1 text-muted">{current.period.start} to {current.period.end} · {category || 'All categories'}</p>
    {!!includes.length && <p className="break-words text-muted">Merchant or description contains {includes.join(', ')}</p>}
    {!!excludes.length && <p className="break-words text-muted">Excluding merchant or description matches for {excludes.join(', ')}</p>}
    {budget && <div className="mt-2">
      {budget.budget == null ? <p>No {category} budget was set for this month.</p> : <>
        <p>{format(budget.spent)} recorded against a {format(budget.budget)} budget.
          {budget.remaining < 0 ? ` Spending exceeded the budget by ${format(-budget.remaining)}.`
            : ` ${format(budget.remaining)} remains.`}</p>
        {budget.status === 'forecast-over' && <p>The month-end forecast is {format(budget.forecast)}, including {format(budget.recurringDue)} in expected recurring charges.</p>}
      </>}
    </div>}
    {operation === 'ADVICE' && budget && <SpendingAdvice category={category} current={current} budget={budget} />}
    <Evidence result={current} label={operation === 'LARGEST' ? 'Largest expense' : 'Matching transactions'} />
    {baseline && <div className="mt-3 border-t border-line pt-3">
      <p>Comparison period {baseline.period.start} to {baseline.period.end} · {baseline.count} expenses · {format(baseline.total)}</p>
      <p>Change in recorded spending {format((Math.round(current.total * 100) - Math.round(baseline.total * 100)) / 100)}</p>
      {!!drivers.length && <ul className="mt-1 list-disc pl-5">
        {drivers.map(row => <li key={row.name}>{row.name} {row.change > 0 ? 'increased' : 'decreased'} by {format(Math.abs(row.change) / 100)}</li>)}
      </ul>}
      <Evidence result={baseline} label="Comparison transactions" />
    </div>}
  </div>
}

function SpendingAdvice({ category, current, budget }) {
  const largest = current.evidence[0]
  return <div className="mt-3">
    <h3 className="font-semibold">Ways to manage your {category.toLowerCase()} spending</h3>
    <ul className="mt-1 list-disc space-y-1 pl-5">
      {largest && <li>Start by reviewing your largest recorded charge, {largest.description} ({format(largest.amount)} on {largest.date}, #{largest.id}). Decide whether a similar purchase could be planned or reduced next time.</li>}
      {!largest && <li>Log your {category.toLowerCase()} expenses for a week to see where your money goes.</li>}
      {budget.budget == null
        ? <li>Set a monthly {category} budget in Monthly Planning based on your typical spending and what you can afford. Check your total against it each week.</li>
        : budget.remaining > 0
          ? <li>Use the {format(budget.remaining)} remaining in your budget to plan upcoming purchases. Set aside essentials first.</li>
          : <li>Review upcoming purchases and see which optional ones you can postpone. Use this month’s recorded spending to plan next month’s limit.</li>}
      {category === 'Food' && <li>Plan groceries and meals before the week starts. Give dining out or delivery its own weekly limit if those purchases are where you want to cut back.</li>}
    </ul>
  </div>
}

function GeneralSpendingAdvice({ current, message }) {
  const suggestions = current.evidence.filter(row =>
    ['Food', 'Shopping', 'Entertainment', 'Other'].includes(row.category)
    && !/\b(grocer\w*|supermarket|pharmacy|medicine|school fees)\b/i.test(row.description))
    .slice(0, 3)

  return <div className="mt-4 space-y-3 rounded-xl bg-surface p-4 text-sm leading-relaxed" aria-live="polite">
    {current.count === 0 ? <p>Add a few expenses this month and I can help you find places to cut back.</p> : <>
      {suggestions.length > 0 ? <>
        <p>I’d start with one of these purchases. If you expect to make it again, see whether you could skip it or choose a cheaper option.</p>
        <ul className="list-disc space-y-1 pl-5">
          {suggestions.map(row => <li key={row.id}><strong>{row.description}</strong> cost {format(row.amount)}.
            {/subscription|membership/i.test(row.description) && ' Check how often you use it before the next renewal.'}
          </li>)}
        </ul>
      </> : <p>Start by looking for a purchase you expect to repeat that you’d be comfortable cutting back on.</p>}
      {message && <p>{message} <span className="text-muted">(Gemini analysis)</span></p>}
      <p className="text-muted">You recorded {format(current.total)} in spending from {current.period.start} to {current.period.end}.</p>
      <Evidence result={current} label="See supporting transactions" />
    </>}
  </div>
}

function Evidence({ result, label }) {
  if (!result.evidence.length) return null
  return <details className="mt-2">
    <summary className="cursor-pointer font-semibold">{label} ({result.evidence.length} of {result.count})</summary>
    <ul className="mt-1 divide-y divide-line">
      {result.evidence.map(row => <li className="break-words py-2" key={row.id}>
        {row.description} · {format(row.amount)}
        <div className="text-muted">#{row.id} · {row.date} · {row.category}{row.merchant && ` · ${row.merchant}`}</div>
      </li>)}
    </ul>
  </details>
}
