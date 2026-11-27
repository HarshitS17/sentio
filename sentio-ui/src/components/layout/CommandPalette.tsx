'use client';
import { useEffect, useRef, useState } from 'react';
import { useRouter } from 'next/navigation';
import { Search, X } from 'lucide-react';
import * as Dialog from '@radix-ui/react-dialog';
import { NAV_ITEMS } from '@/lib/constants';
import { useCatalog } from './Catalog';

export default function CommandPalette() {
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState('');
  const input = useRef<HTMLInputElement>(null);
  const catalog = useCatalog();
  const router = useRouter();
  useEffect(() => {
    function shortcut(e: KeyboardEvent) {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k' && !e.repeat) {
        e.preventDefault();
        setOpen((previous) => !previous);
        setQuery('');
      }
    }
    window.addEventListener('keydown', shortcut);
    return () => window.removeEventListener('keydown', shortcut);
  }, []);
  const entries = [
    ...NAV_ITEMS.map((i) => ({ name: i.name, href: i.href, kind: 'Page' })),
    ...(catalog.data ?? []).map((i) => ({
      name: i.symbol,
      href: '/dashboard/stocks/' + i.symbol,
      kind: 'Security',
    })),
  ];
  const matches = entries.filter((i) => i.name.toLowerCase().includes(query.trim().toLowerCase()));
  function navigate(href: string) {
    setOpen(false);
    router.push(href);
  }
  return (
    <Dialog.Root
      open={open}
      onOpenChange={(value) => {
        setOpen(value);
        setQuery('');
      }}
    >
      <Dialog.Trigger className="search-trigger" aria-label="Search workspace">
        <Search size={16} />
        <span>Search workspace</span>
        <kbd>⌘/Ctrl K</kbd>
      </Dialog.Trigger>
      <Dialog.Portal>
        <Dialog.Overlay className="overlay" />
        <Dialog.Content
          className="palette"
          aria-describedby={undefined}
          onOpenAutoFocus={(e) => {
            e.preventDefault();
            input.current?.focus();
          }}
        >
          <div className="dialog-head">
            <Dialog.Title>Search workspace</Dialog.Title>
            <Dialog.Close aria-label="Close search" className="icon-btn">
              <X size={17} />
            </Dialog.Close>
          </div>
          <input
            ref={input}
            type="search"
            aria-label="Find a security or page"
            placeholder="Find a security or page"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter' && matches[0]) navigate(matches[0].href);
            }}
          />
          <div className="results">
            {matches.map((item) => (
              <button key={item.href} className="result" onClick={() => navigate(item.href)}>
                {item.name}
                <small>{item.kind}</small>
              </button>
            ))}
            {!matches.length && <p>No matches.</p>}
          </div>
          {catalog.state !== 'available' && (
            <p className="muted">
              Security catalog {catalog.state === 'error' ? 'unavailable' : catalog.state}.
            </p>
          )}
        </Dialog.Content>
      </Dialog.Portal>
    </Dialog.Root>
  );
}
