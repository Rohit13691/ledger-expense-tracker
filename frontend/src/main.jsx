import { apiFetch } from './api'
import { useEffect, useState } from 'react'
import { createRoot } from 'react-dom/client'
import MonthlyPlanning from './MonthlyPlanning'
import TransactionReview from './TransactionReview'
import LedgerHeader from './LedgerHeader'
import AuthGate from './AuthGate'
import ExpenseQuestions from './ExpenseQuestions'
import { currentPage, pages } from './pages'
import './styles.css'

const categories = ['Food', 'Transport', 'Shopping', 'Bills', 'Health', 'Entertainment', 'Other']
const money = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' })
const dateFormat = new Intl.DateTimeFormat('en-IN', { dateStyle: 'medium', timeZone: 'UTC' })

function today() {
  const date = new Date()
  return new Date(date.getTime() - date.getTimezoneOffset() * 60_000).toISOString().slice(0, 10)
}

function newExpense() {
  return { description: '', merchant: '', category: 'Food', amount: '', date: today() }
}

async function request(path = '', options) {
  const response = await apiFetch('/api/expenses' + path, options)
  if (!response.ok) throw new Error('Request failed (' + response.status + ')')
  if (!options) return response.json()
}

function App({ onLogout, signingOut, signOutError }) {
  const [page, setPage] = useState(currentPage)
  const [expenses, setExpenses] = useState([])
  const [month, setMonth] = useState(today().slice(0, 7))
  const [category, setCategory] = useState('')
  const [draft, setDraft] = useState(null)
  const [deleting, setDeleting] = useState(null)
  const [loading, setLoading] = useState(true)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [formError, setFormError] = useState('')
  const [file, setFile] = useState(null)
  const [uploading, setUploading] = useState(false)
  const [uploadError, setUploadError] = useState('')
  const [importReport, setImportReport] = useState(null)
  const [reviewIndex, setReviewIndex] = useState(null)

  async function load() {
    setLoading(true)
    setError('')
    try {
      setExpenses(await request())
    } catch {
      setError('Could not load expenses. Check that the backend is running and retry.')
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => { void load() }, [])
  useEffect(() => {
    const sync = () => setPage(currentPage())
    window.addEventListener('popstate', sync)
    return () => window.removeEventListener('popstate', sync)
  }, [])
  useEffect(() => {
    document.title = pages[page] + ' | Ledger'
    document.getElementById('page-title')?.focus({ preventScroll: true })
    window.scrollTo(0, 0)
  }, [page])

  function navigate(event, path) {
    if (event && (event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey)) return
    event?.preventDefault()
    if (page === path) return
    window.history.pushState(null, '', path)
    setPage(path)
  }

  function addExpense() {
    navigate(null, '/transactions')
    open(newExpense())
  }

  const showFilters = ['/', '/transactions', '/spending-insights'].includes(page)
  const showPlanning = ['/monthly-planning', '/subscriptions', '/transaction-review'].includes(page)

  const visible = expenses.filter(expense =>
    (!month || expense.date.startsWith(month)) && (!category || expense.category === category))
  const totals = new Map()
  let total = 0
  for (const expense of visible) {
    const cents = Math.round(expense.amount * 100)
    totals.set(expense.category, (totals.get(expense.category) ?? 0) + cents)
    total += cents
  }
  const breakdown = [...totals].sort((a, b) => b[1] - a[1])

  function open(expense, index = null) {
    setFormError('')
    setReviewIndex(index)
    setDraft(expense)
  }

  async function upload(event) {
    event.preventDefault()
    if (!file) return
    setUploadError('')
    if (file.size > 8 * 1024 * 1024) {
      setUploadError('Choose a file up to 8 MB.')
      return
    }
    setUploading(true)
    try {
      const data = new FormData()
      data.append('file', file)
      const response = await apiFetch('/api/expenses/import', { method: 'POST', body: data })
      if (!response.ok) {
        const problem = await response.json().catch(() => null)
        throw new Error(problem?.detail || 'Could not import this file. Check the backend and try again.')
      }
      setImportReport(await response.json())
      setFile(null)
      event.target.reset()
      setMonth('')
      setCategory('')
      await load()
    } catch (failure) {
      setUploadError(failure.message)
    } finally {
      setUploading(false)
    }
  }

  async function mutate(path, options, resolvedReview = draft ? reviewIndex : null) {
    setBusy(true)
    setFormError('')
    try {
      await request(path, options)
      if (resolvedReview !== null) {
        setImportReport(report => ({ ...report, review: report.review.filter(row => row.id !== resolvedReview) }))
        setReviewIndex(null)
      }
      setDraft(null)
      setDeleting(null)
      await load()
    } catch (failure) {
      const message = failure.message + '. Check your connection and try again.'
      if (resolvedReview !== null && !draft) setError(message)
      else setFormError(message)
    } finally {
      setBusy(false)
    }
  }

  function save(event) {
    event.preventDefault()
    const { id, description, merchant, category, amount, date } = draft
    const entry = { description, merchant, category, amount, date }
    if (!entry.description.trim()) {
      setFormError('Enter a description.')
      return
    }
    const path = reviewIndex !== null ? '/import/' + importReport.fileId + '/review/' + reviewIndex : id ? '/' + id : ''
    void mutate(path, {
      method: id ? 'PUT' : 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(entry),
    })
  }

  return (
    <>
      <LedgerHeader page={page} navigate={navigate} onAdd={addExpense} onLogout={onLogout} signingOut={signingOut} />

      <main className="mx-auto max-w-6xl px-5 py-9 sm:px-8 sm:py-12">
        <div className="mb-7 flex flex-wrap items-end justify-between gap-4">
          <h1 id="page-title" tabIndex={-1} className="font-display text-5xl outline-none sm:text-6xl">{pages[page]}</h1>
          {page === '/transactions' && <button className="primary" onClick={addExpense}>＋ Add expense</button>}
        </div>

        {signOutError && <p role="alert" className="mb-4 text-sm text-alert">{signOutError}</p>}
        {showFilters && <div className="mb-5 flex flex-wrap items-end gap-3">
          <label><span className="caption">Month</span><input className="field" type="month" value={month} onChange={event => setMonth(event.target.value)} /></label>
          <label><span className="caption">Category</span><select className="field" value={category} onChange={event => setCategory(event.target.value)}>
            <option value="">All categories</option>
            {categories.map(name => <option key={name}>{name}</option>)}
          </select></label>
          <button className="secondary mb-0.5" onClick={() => { setMonth(''); setCategory('') }}>Clear filters</button>
        </div>}

        {(showFilters || page === '/import') && error && <div role="alert" className="mb-5 flex flex-wrap items-center gap-3 rounded-xl border border-alert-line bg-alert-surface p-4 text-alert">
          {error}<button className="secondary" onClick={load}>Retry</button>
        </div>}

        {page === '/import' && <section className="mb-5 rounded-2xl border border-line bg-card p-5">
        <form className="grid gap-4" onSubmit={upload}>
          <label><span className="caption">Expense file</span>
            <input className="field" type="file" required disabled={uploading}
              accept=".pdf,.png,.jpg,.jpeg,.webp,.xls,.xlsx,.eml" onChange={event => setFile(event.target.files[0] || null)} />
          </label>
          <p className="text-sm text-muted">PDF, image, Excel, or exported email (.eml) up to 8 MB. Files that need AI extraction are sent to Google Gemini. Check flagged transactions before saving them.</p>
          {uploading && <p role="status">Reading your file…</p>}
          {uploadError && <p role="alert" className="text-alert">{uploadError}</p>}
          <div className="flex justify-end gap-2">
            <button className="primary" disabled={uploading}>Import expenses</button>
          </div>
        </form>
        </section>}

        {page === '/import' && importReport && <section id="import-results" className="mb-5 rounded-xl border border-line bg-card p-5">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <h2 className="font-display text-3xl">Import results</h2>
            <button className="secondary" onClick={() => setImportReport(null)}>Dismiss</button>
          </div>
          <p role="status" className="mt-2 text-muted">
            {importReport.duplicate ? 'This file was already processed. No expenses were added again.'
              : importReport.imported ? importReport.imported + ' expenses added.'
                : 'No expenses were added.'}
            {importReport.review.length > 0 && ' ' + importReport.review.length + ' need review.'}
          </p>
          {importReport.review.length > 0 && <ul className="mt-3 divide-y divide-line">
            {importReport.review.map(({ id, expense, reason, match }) => <li key={id} className="flex flex-wrap items-start justify-between gap-3 py-3">
              <div className="min-w-0 break-words"><strong>{expense.description || 'Unidentified expense'}</strong>
                <p className="text-sm text-muted">{[expense.date, expense.amount, expense.currency].filter(Boolean).join(' · ')}</p>
                <p className="text-sm text-muted">{reason}</p>
                {match && <p className="text-sm text-muted">Expense #{match.id} · {match.merchant || match.description} · {match.date} · {money.format(match.amount)}</p>}
                <ReceiptDetails details={expense} />
              </div>
              <div className="flex gap-2">
              <button className="secondary shrink-0" disabled={busy} onClick={() => mutate('/import/' + importReport.fileId + '/review/' + id, { method: 'DELETE' }, id)}>Skip</button>
              <button className="secondary shrink-0" disabled={busy} onClick={() => open({
                description: expense.description || '',
                merchant: expense.normalizedMerchant || expense.merchant || '',
                category: categories.includes(expense.category) ? expense.category : 'Other',
                date: expense.date || '',
                amount: ['INR', '₹'].includes(expense.currency?.toUpperCase()) ? expense.amount || '' : '',
              }, id)}>Review</button>
              </div>
            </li>)}
          </ul>}
        </section>}

        {page === '/' && <div className="mb-6 grid gap-4 sm:grid-cols-3">
          <section className="rounded-2xl bg-brand p-5 text-white">
            <h2 className="text-sm font-semibold text-mint">Total spent</h2>
            <p className="mt-3 break-words font-display text-4xl">{loading || error ? '—' : money.format(total / 100)}</p>
          </section>
          <section className="rounded-2xl border border-line bg-card p-5">
            <h2 className="text-sm font-semibold text-muted">Transactions</h2>
            <p className="mt-3 font-display text-4xl">{loading || error ? '—' : visible.length}</p>
          </section>
          <section className="rounded-2xl border border-line bg-card p-5">
            <h2 className="text-sm font-semibold text-muted">Top category</h2>
            <p className="mt-3 font-display text-4xl">{loading || error ? '—' : breakdown[0]?.[0] ?? '—'}</p>
          </section>
        </div>}

        {page === '/ask-ledger' && <ExpenseQuestions />}
        {page === '/transaction-review' && <TransactionReview expenseVersion={expenses} onEdit={open} onRemove={expense => {
          setFormError('')
          setDeleting(expense)
        }} />}
        {showPlanning && <>
          <label className="mb-5 block max-w-56"><span className="caption">Month</span>
            <input className="field" type="month" value={month || today().slice(0, 7)} onChange={event => setMonth(event.target.value)} />
          </label>
          <MonthlyPlanning key={page + (month || today().slice(0, 7))} month={month || today().slice(0, 7)}
            expenseVersion={expenses} page={page} />
        </>}

        {page === '/transactions' && <section id="transactions" className="min-w-0 overflow-hidden rounded-2xl border border-line bg-card">
            {loading && <p role="status" className="px-5 pb-5 text-muted">Loading expenses…</p>}
            {!loading && !error && (visible.length ? (
              <div className="overflow-x-auto">
                <table className="w-full text-left text-sm">
                  <thead className="bg-surface text-muted"><tr>
                    <th scope="col" className="px-5 py-3">Expense</th>
                    <th scope="col" className="px-3 py-3">Date</th>
                    <th scope="col" className="px-3 py-3 text-right">Amount</th>
                    <th scope="col" className="px-5 py-3 text-right">Actions</th>
                  </tr></thead>
                  <tbody>
                    {visible.map(expense => <tr key={expense.id} className="border-t border-line">
                      <td className="break-words px-5 py-3 [overflow-wrap:anywhere]">
                        <strong>{expense.description}</strong>
                        <div className="text-muted">{[expense.merchant, expense.category].filter(Boolean).join(' · ')}</div>
                        {expense.receipt && <ReceiptDetails details={expense.receipt} />}
                      </td>
                      <td className="whitespace-nowrap px-3 py-3 text-muted">{dateFormat.format(new Date(expense.date))}</td>
                      <td className="whitespace-nowrap px-3 py-3 text-right font-semibold">{money.format(expense.amount)}</td>
                      <td className="whitespace-nowrap px-5 py-3 text-right">
                        <button className="mr-3 underline" aria-label={'Edit ' + expense.description} onClick={() => open(expense)}>Edit</button>
                        <button className="text-alert underline" aria-label={'Delete ' + expense.description} onClick={() => { setFormError(''); setDeleting(expense) }}>Delete</button>
                      </td>
                    </tr>)}
                  </tbody>
                </table>
              </div>
            ) : <p className="px-5 pb-5 text-muted">{expenses.length ? 'No expenses match these filters.' : 'Add your first expense to get started.'}</p>)}
        </section>}

        {page === '/spending-insights' && <div className="grid items-start gap-5 lg:grid-cols-2">
          <section id="category-breakdown" className="rounded-2xl border border-line bg-card p-5">
            <h2 className="font-display text-3xl">Spending by category</h2>
            {!loading && !error && (breakdown.length ? (
              <ul className="mt-4 grid gap-4">
                {breakdown.map(([name, amount]) => <li key={name}>
                  <div className="mb-1.5 flex justify-between gap-2 text-sm"><span>{name}</span><strong>{money.format(amount / 100)}</strong></div>
                  <div aria-hidden="true" className="h-2 rounded-full bg-surface">
                    <div className="h-full rounded-full bg-chart" style={{ width: (amount / total * 100) + '%' }} />
                  </div>
                </li>)}
              </ul>
            ) : <p className="mt-3 text-muted">Category totals appear here as you add expenses.</p>)}
          </section>
          <SpendingInsights key={JSON.stringify([month, category, visible.length, breakdown])}
            month={month} category={category} available={!loading && !error && visible.length > 0} />
        </div>}
      </main>

      {draft && <Modal title={draft.id ? 'Edit expense' : reviewIndex === null ? 'Add expense' : 'Review expense'} busy={busy} close={() => setDraft(null)}>
        <form className="grid gap-4" onSubmit={save}>
          <label><span className="caption">Description</span><input autoFocus className="field" required maxLength="120" value={draft.description} onChange={event => setDraft({ ...draft, description: event.target.value })} /></label>
          <label><span className="caption">Merchant (optional)</span><input className="field" maxLength="120" value={draft.merchant ?? ''} onChange={event => setDraft({ ...draft, merchant: event.target.value })} /></label>
          <label><span className="caption">Category</span><select className="field" value={draft.category} onChange={event => setDraft({ ...draft, category: event.target.value })}>
            {categories.map(name => <option key={name}>{name}</option>)}
          </select></label>
          <label><span className="caption">Amount (₹)</span><input className="field" type="number" required min="0.01" max="9999999999.99" step="0.01" value={draft.amount} onChange={event => setDraft({ ...draft, amount: event.target.value })} /></label>
          <label><span className="caption">Date</span><input className="field" type="date" required value={draft.date} onChange={event => setDraft({ ...draft, date: event.target.value })} /></label>
          {formError && <p role="alert" className="text-alert">{formError}</p>}
          <div className="flex justify-end gap-2"><button type="button" className="secondary" disabled={busy} onClick={() => setDraft(null)}>Cancel</button><button className="primary" disabled={busy}>{busy ? 'Saving…' : 'Save expense'}</button></div>
        </form>
      </Modal>}

      {deleting && <Modal title="Delete expense?" busy={busy} close={() => setDeleting(null)}>
        <p className="mb-5 break-words text-muted">Remove {deleting.description} (#{deleting.id}, {money.format(deleting.amount)}, {dateFormat.format(new Date(deleting.date))}) from your ledger?</p>
        {formError && <p role="alert" className="mb-4 text-alert">{formError}</p>}
        <div className="flex justify-end gap-2">
          <button autoFocus className="secondary" disabled={busy} onClick={() => setDeleting(null)}>Cancel</button>
          <button className="rounded-lg bg-danger px-4 py-2.5 font-semibold text-white" disabled={busy} onClick={() => mutate('/' + deleting.id, { method: 'DELETE' })}>{busy ? 'Deleting…' : 'Delete expense'}</button>
        </div>
      </Modal>}
    </>
  )
}

function ReceiptDetails({ details }) {
  const items = details.lineItems || []
  if (!details.tax && !items.length && details.categoryConfidence == null && !details.originalTotal) return null

  return <details className="mt-1 text-sm text-muted">
    <summary className="cursor-pointer">Source details</summary>
    <div className="mt-1 space-y-1">
      {details.originalTotal && <div>Original total {details.currency} {details.originalTotal}</div>}
      {details.tax && <div>Tax {details.currency} {details.tax}</div>}
      {details.categoryConfidence != null && <div>AI category confidence {details.categoryConfidence}%</div>}
      {items.length > 0 && <ul className="list-disc pl-5">
        {items.map((item, index) => <li key={index}>{item.description}{item.quantity && ' × ' + item.quantity}
          {item.total && ' · ' + [details.currency, item.total].filter(Boolean).join(' ')}</li>)}
      </ul>}
    </div>
  </details>
}

function SpendingInsights({ month, category, available }) {
  const [insights, setInsights] = useState(null)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')

  async function analyze() {
    setLoading(true)
    setError('')
    setInsights(null)
    try {
      const filters = new URLSearchParams()
      if (month) filters.set('month', month)
      if (category) filters.set('category', category)
      const response = await apiFetch('/api/expenses/insights?' + filters, { method: 'POST' })
      const result = await response.json().catch(() => null)
      if (!response.ok || !result) {
        throw new Error(result?.detail || 'Could not analyze spending. Try again.')
      }
      setInsights(result)
    } catch (failure) {
      setError(failure.message)
    } finally {
      setLoading(false)
    }
  }

  return <section id="spending-insights" className="mb-6 rounded-2xl border border-line bg-card p-5">
    <div className="flex flex-wrap items-start justify-between gap-3">
      <div>
        <h2 className="font-display text-3xl">AI spending insights</h2>
        <p className="mt-1 text-sm text-muted">Send category totals and transaction counts for the current filters to Google Gemini.</p>
      </div>
      <button className="secondary" disabled={!available || loading} onClick={analyze}>
        {loading ? 'Analyzing…' : insights ? 'Analyze again' : 'Analyze spending'}
      </button>
    </div>
    {loading && <p role="status" className="mt-3 text-sm text-muted">Analyzing your spending…</p>}
    {error && <p role="alert" className="mt-3 text-sm text-alert">{error}</p>}
    {insights && <div className="mt-4 border-t border-line pt-4" aria-live="polite">
      {insights.source === 'local' && <p className="mb-2 text-sm text-muted">Gemini unavailable. These suggestions were generated locally.</p>}
      <p className="font-medium">{insights.summary}</p>
      <ul className="mt-2 list-disc space-y-1 pl-5 text-muted">
        {insights.suggestions.map((suggestion, index) => <li key={index}>{suggestion}</li>)}
      </ul>
    </div>}
  </section>
}

function Modal({ title, busy, close, children }) {
  return <dialog
    aria-labelledby="dialog-title"
    className="m-auto max-h-[90dvh] w-[calc(100%-2rem)] max-w-md overflow-auto rounded-2xl border border-line bg-card p-6 text-ink shadow-xl backdrop:bg-overlay/60"
    ref={element => { if (element && !element.open) element.showModal() }}
    onCancel={event => { event.preventDefault(); if (!busy) close() }}
  >
    <h2 id="dialog-title" className="mb-4 font-display text-4xl">{title}</h2>
    {children}
  </dialog>
}

createRoot(document.getElementById('root')).render(<AuthGate>{session => <App {...session} />}</AuthGate>)
