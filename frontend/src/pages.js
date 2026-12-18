export const pages = {
  '/': 'Expense overview',
  '/transactions': 'Transactions',
  '/spending-insights': 'Spending analysis',
  '/ask-ledger': 'Ask Ledger',
  '/transaction-review': 'Transaction review',
  '/monthly-planning': 'Budgets and forecasts',
  '/subscriptions': 'Subscriptions and recurring charges',
  '/import': 'Import expenses',
}

const previousPages = {
  '/category-breakdown': '/spending-insights',
  '/recurring-charges': '/subscriptions',
  '/unusual-charges': '/transaction-review',
}

export function currentPage() {
  const path = window.location.pathname.replace(/\/$/, '') || '/'
  return Object.hasOwn(pages, path) ? path : Object.hasOwn(previousPages, path) ? previousPages[path] : '/'
}
