'use client';
import { useState } from 'react';
import Sidebar from './Sidebar';
import TopNav from './TopNav';
import { CatalogProvider, useCatalog } from './Catalog';
import { API_IS_INSECURE } from '@/lib/constants';

function ConnectionNotice() {
  const catalog = useCatalog();
  return catalog.state === 'error' && API_IS_INSECURE ? (
    <p className="notice" role="alert">
      This workspace requires an HTTPS backend. Check NEXT_PUBLIC_API_URL.
    </p>
  ) : null;
}

export default function Shell({ children }: { children: React.ReactNode }) {
  const [collapsed, setCollapsed] = useState(false);
  return (
    <CatalogProvider>
      <div className={'workspace' + (collapsed ? ' collapsed' : '')}>
        <a href="#workspace-content" className="skip-link">
          Skip to content
        </a>
        <Sidebar collapsed={collapsed} toggle={() => setCollapsed((v) => !v)} />
        <div className="workspace-main">
          <TopNav />
          <main id="workspace-content" tabIndex={-1} className="content">
            <ConnectionNotice />
            {children}
          </main>
        </div>
      </div>
    </CatalogProvider>
  );
}
