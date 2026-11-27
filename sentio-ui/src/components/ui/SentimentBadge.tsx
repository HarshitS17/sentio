import type { SentimentLabel } from '@/types';
export function SentimentBadge({ label }: { label: SentimentLabel | null | undefined }) {
  if (!label) return <span className="muted">Unclassified</span>;
  return (
    <span className={'sentiment ' + label.toLowerCase()}>{label[0] + label.slice(1).toLowerCase()}</span>
  );
}
