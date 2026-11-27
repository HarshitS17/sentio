'use client';
import { createContext, useContext } from 'react';
import { usePathname } from 'next/navigation';
import { useResource, type Resource } from '@/hooks/use-resource';
import { fetchTickers } from '@/lib/api';
import type { TickerCatalogItem } from '@/types';

const Catalog = createContext<Resource<TickerCatalogItem[]> | null>(null);
export function CatalogProvider({ children }: { children: React.ReactNode }) {
  const path = usePathname();
  const interval = ['/dashboard', '/dashboard/stocks', '/dashboard/watchlist'].includes(path)
    ? 30000
    : path.startsWith('/dashboard/stocks/')
      ? 60000
      : undefined;
  const catalog = useResource(fetchTickers, interval);
  return <Catalog.Provider value={catalog}>{children}</Catalog.Provider>;
}
export function useCatalog() {
  const catalog = useContext(Catalog);
  if (!catalog) throw Error('Catalog requires the workspace layout');
  return catalog;
}
