import { useEffect, useState } from 'react'
import { Menu } from 'lucide-react'
import { Button } from './components/ui/button'
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuSeparator, DropdownMenuTrigger } from './components/ui/dropdown-menu'
import { Switch } from './components/ui/switch'

import { pages } from './pages'

export default function LedgerHeader({ page, navigate, onAdd, onLogout, signingOut }) {
  const [dark, setDark] = useState(() => document.documentElement.classList.contains('dark'))

  useEffect(() => {
    const preference = window.matchMedia('(prefers-color-scheme: dark)')
    const sync = event => {
      if (localStorage.getItem('ledger-theme')) return
      document.documentElement.classList.toggle('dark', event.matches)
      setDark(event.matches)
    }
    preference.addEventListener('change', sync)
    return () => preference.removeEventListener('change', sync)
  }, [])

  function changeTheme(enabled) {
    document.documentElement.classList.toggle('dark', enabled)
    localStorage.setItem('ledger-theme', enabled ? 'dark' : 'light')
    setDark(enabled)
  }

  return <header className="sticky top-0 z-30 border-b border-line bg-card">
    <div className="mx-auto flex max-w-6xl items-center gap-3 px-5 py-3 sm:px-8">
      <DropdownMenu modal={false}>
        <DropdownMenuTrigger asChild>
          <Button variant="outline" size="icon-lg" aria-label="Open Ledger menu"><Menu /></Button>
        </DropdownMenuTrigger>
        <DropdownMenuContent align="start" sideOffset={8} className="w-56">
          <DropdownMenuItem onSelect={onAdd}>Add expense</DropdownMenuItem>
          <DropdownMenuSeparator />
          {Object.entries(pages).map(([path, label]) => <DropdownMenuItem key={path} asChild>
            <a href={path} aria-current={page === path ? 'page' : undefined}
              className={page === path ? 'bg-accent font-semibold' : undefined}
              onClick={event => navigate(event, path)}>{label}</a>
          </DropdownMenuItem>)}
          <DropdownMenuSeparator />
          <DropdownMenuItem disabled={signingOut} onSelect={onLogout}>Sign out</DropdownMenuItem>
        </DropdownMenuContent>
      </DropdownMenu>
      <a href="/" onClick={event => navigate(event, '/')} className="flex items-center gap-2 text-lg font-bold tracking-tight">
        <span aria-hidden="true" className="grid size-9 place-items-center rounded-lg bg-brand text-mint">L</span>
        Ledger
      </a>
      <label className="ml-auto flex cursor-pointer items-center gap-2 text-sm font-medium">
        <span>Dark mode</span>
        <Switch checked={dark} onCheckedChange={changeTheme} />
      </label>
    </div>
  </header>
}
