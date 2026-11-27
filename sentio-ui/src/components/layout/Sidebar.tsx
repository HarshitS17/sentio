'use client';
import Link from 'next/link';
import { usePathname } from 'next/navigation';
import { PanelLeftClose, PanelLeftOpen } from 'lucide-react';
import { NAV_ITEMS } from '@/lib/constants';

export function Brand() {
  return (
    <Link className="brand" href="/" aria-label="Sentio home">
      <span className="brand-mark" aria-hidden="true">
        <i />
        <i />
        <i />
      </span>
      <span className="brand-name">Sentio</span>
    </Link>
  );
}
export function Navigation({ close }: { close?: () => void }) {
  const path = usePathname();
  return (
    <nav aria-label="Workspace navigation" className="nav-links">
      {NAV_ITEMS.map((item) => {
        const active =
          path === item.href || (item.href === '/dashboard/stocks' && path.startsWith(item.href + '/'));
        return (
          <Link
            key={item.href}
            href={item.href}
            aria-label={item.name}
            aria-current={active ? 'page' : undefined}
            onClick={close}
            className="nav-link"
            title={item.name}
          >
            <item.icon size={18} aria-hidden="true" />
            <span>{item.name}</span>
          </Link>
        );
      })}
    </nav>
  );
}
export default function Sidebar({ collapsed, toggle }: { collapsed: boolean; toggle: () => void }) {
  const Icon = collapsed ? PanelLeftOpen : PanelLeftClose;
  return (
    <aside className="rail">
      <Brand />
      <div className="nav-group">Workspace</div>
      <Navigation />
      <footer>
        <span className="rail-caption">Research workspace</span>
        <button
          className="icon-btn"
          onClick={toggle}
          aria-label={collapsed ? 'Expand sidebar' : 'Collapse sidebar'}
          title={collapsed ? 'Expand sidebar' : 'Collapse sidebar'}
        >
          <Icon size={17} />
        </button>
      </footer>
    </aside>
  );
}
