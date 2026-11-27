import { Activity, Inbox, TriangleAlert } from 'lucide-react';
import type { ReactNode } from 'react';
import type { Resource } from '@/hooks/use-resource';
import { clock } from '@/lib/live-data';

export function PageHeader({
  title,
  description,
  action,
}: {
  title: string;
  description: string;
  action?: ReactNode;
}) {
  return (
    <header className="page-header">
      <div>
        <h1>{title}</h1>
        <p>{description}</p>
      </div>
      {action}
    </header>
  );
}
export function Panel({
  title,
  meta,
  children,
  action,
}: {
  title: string;
  meta?: string;
  children: ReactNode;
  action?: ReactNode;
}) {
  return (
    <section className="panel">
      <header className="panel-head">
        <div>
          <h2>{title}</h2>
          {meta && <p>{meta}</p>}
        </div>
        {action}
      </header>
      {children}
    </section>
  );
}
export function Metric({ label, value, note }: { label: string; value: ReactNode; note: string }) {
  return (
    <div className="metric">
      <dt>{label}</dt>
      <dd>
        {value ?? <span aria-label="Unavailable">—</span>}
        <small>{note}</small>
      </dd>
    </div>
  );
}
export function State({
  title,
  detail,
  retry,
  loading = false,
}: {
  title: string;
  detail?: string;
  retry?: () => void;
  loading?: boolean;
}) {
  const Icon = loading ? Activity : retry ? TriangleAlert : Inbox;
  return (
    <div className="state" data-state={loading ? 'loading' : retry ? 'error' : 'empty'} role="status">
      <Icon size={19} aria-hidden="true" />
      <div>
        <strong>{title}</strong>
        {detail && <p>{detail}</p>}
        {loading && <span className="skeleton" aria-hidden="true" />}
      </div>
      {retry && (
        <button className="btn compact" onClick={retry}>
          Retry
        </button>
      )}
    </div>
  );
}
export function ResourceNotice({ resource, name }: { resource: Resource<unknown>; name: string }) {
  if (resource.state === 'loading') return <State loading title={`Loading ${name}…`} />;
  if (resource.state === 'error')
    return (
      <State
        title={`${name} unavailable`}
        detail={resource.message ?? undefined}
        retry={resource.retry}
      />
    );
  if (resource.state === 'stale')
    return (
      <State
        title={`Stale ${name}`}
        detail={`Refresh failed. Last successful read ${clock(resource.checked)}.`}
        retry={resource.retry}
      />
    );
  return null;
}
export function Timestamp({ value }: { value?: string | null }) {
  return value ? (
    <time dateTime={value} title={value}>
      {clock(value)}
    </time>
  ) : (
    <span className="muted">Unavailable</span>
  );
}
