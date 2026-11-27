import Link from 'next/link';
import { ArrowRight, BookOpen, Layers3, Newspaper } from 'lucide-react';
import { Brand } from '@/components/layout/Sidebar';

const destinations = [
  {
    href: '/dashboard/stocks',
    title: 'Security directory',
    detail: 'Inspect raw price observations and rolling sentiment by symbol.',
    icon: Layers3,
  },
  {
    href: '/dashboard/news',
    title: 'News intelligence',
    detail: 'Trace a scored headline to its publisher and processing history.',
    icon: Newspaper,
  },
  {
    href: '/dashboard/analytics',
    title: 'Research scope',
    detail: 'Review the evidence required for next-trading-day research.',
    icon: BookOpen,
  },
];
export default function HomePage() {
  return (
    <main className="landing">
      <header>
        <Brand />
        <Link href="/dashboard" className="text-link">
          Open workspace <ArrowRight size={15} />
        </Link>
      </header>
      <div className="landing-grid">
        <section>
          <h1>Financial research workspace</h1>
          <p className="intro">
            Explore the securities Sentio monitors, the headlines it scores and the observations behind
            each reading.
          </p>
          <Link className="primary-btn" href="/dashboard">
            Open market overview <ArrowRight size={16} />
          </Link>
        </section>
        <nav aria-label="Research tools">
          {destinations.map((item) => (
            <Link className="landing-link" href={item.href} key={item.href}>
              <item.icon size={21} />
              <div>
                <h2>{item.title}</h2>
                <p>{item.detail}</p>
              </div>
              <ArrowRight size={15} />
            </Link>
          ))}
        </nav>
      </div>
      <footer>Sentio · Research workspace</footer>
    </main>
  );
}
