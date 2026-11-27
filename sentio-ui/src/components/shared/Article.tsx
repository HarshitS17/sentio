import Link from 'next/link';
import { ArrowUpRight } from 'lucide-react';
import { safeSourceUrl } from '@/lib/url';
import { signed } from '@/lib/live-data';
import type { NewsArticle, SentimentResult } from '@/types';
import { SentimentBadge } from '../ui/SentimentBadge';
import { EvidenceId } from './EvidenceId';
import { Timestamp } from './Workspace';

function Title({ title, source }: { title: string; source: string | null }) {
  const url = safeSourceUrl(source);
  return (
    <h3 className="story-title">
      {url ? (
        <a href={url} target="_blank" rel="noopener noreferrer">
          {title} <ArrowUpRight size={14} />
          <span className="sr-only"> (opens source in new tab)</span>
        </a>
      ) : (
        title
      )}
    </h3>
  );
}
const dateFormat = new Intl.DateTimeFormat('en-GB', {
  day: '2-digit', month: 'short', year: 'numeric', timeZone: 'UTC',
});
const hourFormat = new Intl.DateTimeFormat('en-GB', {
  hour: '2-digit', minute: '2-digit', timeZone: 'UTC', hourCycle: 'h23',
});

export function Article({ article: a }: { article: NewsArticle }) {
  const when = a.publishedAt ?? a.ingestedAt;
  return (
    <article className="article-row archive-story">
      <div className="article-clock">
        <span>{a.publishedAt ? 'Published' : 'Ingested'}</span>
        {when ? <time dateTime={when} title={when}>
          <span>{dateFormat.format(new Date(when))}</span><span>{hourFormat.format(new Date(when))} UTC</span>
        </time> : <span>Time unavailable</span>}
      </div>
      <div className="article-content">
        <div className="story-meta">
          <Link className="symbol" href={'/dashboard/stocks/' + a.ticker}>
            {a.ticker}
          </Link>
          <span className="source-name">{a.sourceName ?? 'Source unavailable'}</span>
          <SentimentBadge label={a.sentimentLabel} />
        </div>
        <Title title={a.title} source={a.sourceUrl} />
        {!a.publishedAt && <p className="meta">Publication time unavailable</p>}
        <details className="story-evidence">
          <summary>Evidence details</summary>
          <dl className="evidence-facts">
            <div>
              <dt>Article ID</dt>
              <dd><EvidenceId value={a.articleId} /></dd>
            </div>
            <div>
              <dt>Ingested</dt>
              <dd>
                <Timestamp value={a.ingestedAt} />
              </dd>
            </div>
            <div>
              <dt>Scored</dt>
              <dd>
                <Timestamp value={a.sentimentScoredAt} />
              </dd>
            </div>
            <div>
              <dt>Model</dt>
              <dd>{a.sentimentModel ?? 'Unavailable'}</dd>
            </div>
            <div>
              <dt>Sentiment score</dt>
              <dd>{signed(a.sentimentScore)}</dd>
            </div>
          </dl>
        </details>
      </div>
    </article>
  );
}
export function Headlines({ items }: { items: SentimentResult[] }) {
  return (
    <>
      {items.map((h, i) => (
        <article className="article-row" key={h.articleId ?? h.ticker + '-' + i}>
          <div className="story-meta">
            <Link className="symbol" href={'/dashboard/stocks/' + h.ticker}>
              {h.ticker}
            </Link>
            <SentimentBadge label={h.label} />
          </div>
          <Title title={h.headline} source={h.sourceUrl} />
          <p className="meta">
            Scored <Timestamp value={h.timestamp} />
          </p>
        </article>
      ))}
    </>
  );
}
