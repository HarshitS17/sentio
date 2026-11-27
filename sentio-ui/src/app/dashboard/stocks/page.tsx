'use client';
import { useLiveData } from '@/hooks/use-live-data';
import { SecurityTable } from '@/components/shared/SecurityTable';
import { PageHeader, Panel } from '@/components/shared/Workspace';
export default function StocksPage() {
  const market = useLiveData();
  return (
    <div className="page-stack">
      <PageHeader
        title="Security directory"
        description="Find a tracked symbol and inspect its price, sentiment and underlying evidence."
      />
      <Panel
        title="Tracked securities"
        meta="Prices use source units. The public catalog supplies symbols only."
      >
        <SecurityTable market={market} />
      </Panel>
    </div>
  );
}
