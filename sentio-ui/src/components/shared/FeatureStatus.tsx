import Link from 'next/link';
import { ArrowLeft } from 'lucide-react';
import { PageHeader } from './Workspace';
export function FeatureStatus({ title, reason }: { title: string; reason: string }) {
  return (
    <section className="page-stack">
      <PageHeader title={title + ' unavailable'} description={reason} />
      <Link href="/dashboard" className="text-link">
        <ArrowLeft size={15} />
        Back to overview
      </Link>
    </section>
  );
}
