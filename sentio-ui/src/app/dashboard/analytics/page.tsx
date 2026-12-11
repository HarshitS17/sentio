import { CorporateEvents } from "@/components/shared/CorporateEvents";

import { PageHeader } from '@/components/shared/Workspace';

export default function AnalyticsPage() {
  return (
    <div className="page-stack research-page">
      <PageHeader title="Research scope" description="India-first equity research · methodology and public availability" />
      <article className="research-brief">
        <header className="research-question">
          <h2>Research question</h2>
          <p>Does financial news improve estimates of next-session direction for Indian equities?</p>
        </header>
        <div className="brief-columns">
          <div className="brief-method">
            <CorporateEvents />
            <section>
              <h2>Methodology</h2>
              <p>For equities in the India research catalog, the target is the direction of the next NSE session’s adjusted close-to-close return. Each historical decision uses only information available by its fixed cutoff.</p>
              <p>The evaluation design compares news features with price and market baselines. Sessions are split in time order, with a final period held out for evaluation.</p>
            </section>
            <section>
              <h2>Evidence requirements</h2>
              <p>Rights-cleared prices, corporate actions and issuer-linked news are required. Publication and ingestion times establish when an article was first available to the research pipeline.</p>
            </section>
          </div>
          <aside className="brief-scope">
            <section className="validation-status">
              <h2>Validation status</h2>
              <p>Synthetic fixtures exercise the research pipeline. Real-data predictive performance remains unvalidated.</p>
            </section>
            <section>
              <h2>Public availability</h2>
              <p>The workspace exposes configured securities, rolling sentiment, raw price observations and scored news.</p>
              <p>Event classification, story grouping and evaluation artifacts are research-only. No forecast is published.</p>
            </section>
          </aside>
        </div>
      </article>
    </div>
  );
}
