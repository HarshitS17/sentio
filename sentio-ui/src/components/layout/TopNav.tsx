'use client';
import { useState } from 'react';
import Link from 'next/link';
import { usePathname } from 'next/navigation';
import * as Dialog from '@radix-ui/react-dialog';
import { Menu, X, ChevronRight } from 'lucide-react';
import { NAV_ITEMS } from '@/lib/constants';
import { Brand, Navigation } from './Sidebar';
import CommandPalette from './CommandPalette';
import { useCatalog } from './Catalog';
import { clock } from '@/lib/live-data';

export default function TopNav() {
  const [open, setOpen] = useState(false);
  const path = usePathname();
  const catalog = useCatalog();
  const match = NAV_ITEMS.find(
    (item) =>
      path === item.href || (item.href === '/dashboard/stocks' && path.startsWith(item.href + '/')),
  );
  const crumb = match?.name ?? path.split('/').at(-1);
  const status = {
    available: 'Catalog connected',
    stale: 'Catalog stale',
    error: 'Catalog offline',
    loading: 'Connecting',
  }[catalog.state];
  return (
    <header className="topbar">
      <Dialog.Root open={open} onOpenChange={setOpen}>
        <Dialog.Trigger className="icon-btn mobile-trigger" aria-label="Open navigation">
          <Menu size={20} />
        </Dialog.Trigger>
        <Dialog.Portal>
          <Dialog.Overlay className="overlay" />
          <Dialog.Content className="drawer" aria-describedby={undefined}>
            <Dialog.Title className="sr-only">Workspace navigation</Dialog.Title>
            <div className="drawer-head">
              <Brand />
              <Dialog.Close aria-label="Close navigation" className="icon-btn">
                <X size={19} />
              </Dialog.Close>
            </div>
            <Navigation close={() => setOpen(false)} />
          </Dialog.Content>
        </Dialog.Portal>
      </Dialog.Root>
      <Link className="mobile-brand" href="/" aria-label="Sentio home">
        Sentio
      </Link>
      <div className="breadcrumbs">
        <span>Workspace</span>
        <ChevronRight size={13} />
        <strong>{crumb}</strong>
        {path.startsWith('/dashboard/stocks/') && (
          <>
            <ChevronRight size={13} />
            <strong>{path.split('/').at(-1)}</strong>
          </>
        )}
      </div>
      <div className="top-actions">
        <span
          className={'status-chip ' + catalog.state}
          role="status"
          title={catalog.checked ? 'Catalog last read ' + clock(catalog.checked) : status}
        >
          <i />
          {status}
        </span>
        <CommandPalette />
      </div>
    </header>
  );
}
