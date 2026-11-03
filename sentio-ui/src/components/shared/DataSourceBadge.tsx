'use client';

import React from 'react';
import { FlaskConical, WifiOff, AlertTriangle, LoaderCircle, RefreshCw, type LucideIcon } from 'lucide-react';

export type DataBadgeVariant = 'demo' | 'insecure' | 'waiting' | 'loading' | 'live' | 'stale' | 'unavailable';

export interface DataSourceBadgeProps {
  variant: DataBadgeVariant;
  /** Short explanation shown next to the label and used as the tooltip. */
  detail?: string | null;
  className?: string;
}

const VARIANTS: Record<
  DataBadgeVariant,
  { label: string; icon: LucideIcon | null; className: string }
> = {
  demo: {
    label: 'Demo Data',
    icon: FlaskConical,
    className: 'bg-[#F59E0B]/10 text-[#F59E0B] border-[#F59E0B]/25',
  },
  insecure: {
    label: 'Insecure API URL',
    icon: AlertTriangle,
    className: 'bg-[#EF4444]/10 text-[#EF4444] border-[#EF4444]/25',
  },
  waiting: {
    label: 'Waiting for data',
    icon: WifiOff,
    className: 'bg-[#3B82F6]/10 text-[#3B82F6] border-[#3B82F6]/25',
  },
  live: {
    // No icon component — rendered as a pulsing dot instead, which reads as
    // "connected" more naturally than a static glyph.
    label: 'Live',
    icon: null,
    className: 'bg-[#22C55E]/10 text-[#22C55E] border-[#22C55E]/25',
  },
  stale: {
    label: 'Stale Data',
    icon: RefreshCw,
    className: 'bg-[#F59E0B]/10 text-[#F59E0B] border-[#F59E0B]/25',
  },
  loading: {
    label: 'Loading',
    icon: LoaderCircle,
    className: 'bg-white/5 text-[#94A3B8] border-white/10',
  },
  unavailable: {
    label: 'Unavailable',
    icon: WifiOff,
    className: 'bg-[#EF4444]/10 text-[#EF4444] border-[#EF4444]/25',
  },
};

/**
 * The single source of truth for "is this real?".
 *
 * Every page that can fall back to mock data renders this badge. It is deliberately
 * loud — amber "Demo Data", red for a broken config — because the failure this
 * prevents is a deployment that looks healthy while showing nothing real.
 *
 * Before this existed, the dashboard regenerated random numbers on a 3-second
 * timer under a heading reading "Live · updates every 3s", so a backend that was
 * entirely disconnected was indistinguishable from a working one.
 */
export function DataSourceBadge({ variant, detail, className = '' }: DataSourceBadgeProps) {
  const config = VARIANTS[variant];
  const Icon = config.icon;

  return (
    <span
      title={detail ?? undefined}
      className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-[11px] font-semibold border ${config.className} ${className}`}
    >
      {Icon ? <Icon className={`w-3 h-3 ${variant === 'loading' ? 'animate-spin' : ''}`} /> : <span className="w-1.5 h-1.5 rounded-full bg-current animate-pulse" />}
      {config.label}
      {detail ? <span className="font-normal opacity-80 hidden sm:inline">· {detail}</span> : null}
    </span>
  );
}

/**
 * Full-width banner for the case where the whole page is running on mock data.
 *
 * A small badge can be missed in a corner; a banner across the top of the content
 * cannot. Render this on pages that are entirely mock when the API is down.
 */
export function DemoDataBanner({
  reason,
  apiUrl,
}: {
  reason: string | null;
  apiUrl: string;
}) {
  return (
    <div className="flex items-start gap-3 p-4 rounded-xl bg-[#F59E0B]/10 border border-[#F59E0B]/25">
      <FlaskConical className="w-5 h-5 text-[#F59E0B] shrink-0 mt-0.5" />
      <div className="min-w-0">
        <p className="text-sm font-semibold text-[#F59E0B]">
          Showing demo data — live sentiment is unavailable
        </p>
        <p className="text-xs text-[#94A3B8] mt-1 leading-relaxed">
          {reason ? `${reason}. ` : ''}
          Prices and sentiment below are generated locally and are <strong>not</strong>{' '}
          real market data.
        </p>
        <p className="text-[11px] text-[#64748B] mt-2 font-mono break-all">
          NEXT_PUBLIC_API_URL = {apiUrl}
        </p>
      </div>
    </div>
  );
}

/**
 * Banner for an http:// backend behind an https:// page.
 *
 * Browsers block this outright as mixed content, so every request fails and the
 * page silently drops to demo mode. Naming the cause is far more actionable than
 * a generic "unreachable".
 */
export function InsecureUrlBanner({ apiUrl }: { apiUrl: string }) {
  return (
    <div className="flex items-start gap-3 p-4 rounded-xl bg-[#EF4444]/10 border border-[#EF4444]/25">
      <AlertTriangle className="w-5 h-5 text-[#EF4444] shrink-0 mt-0.5" />
      <div className="min-w-0">
        <p className="text-sm font-semibold text-[#EF4444]">
          API URL is not HTTPS — the browser will block every request
        </p>
        <p className="text-xs text-[#94A3B8] mt-1 leading-relaxed">
          This page is served over HTTPS, so a plain-HTTP backend counts as mixed
          content and is refused by the browser. Point <code>NEXT_PUBLIC_API_URL</code> at the
          TLS-terminated domain (for example <code>https://sentio.your-domain.com</code>).
        </p>
        <p className="text-[11px] text-[#64748B] mt-2 font-mono break-all">Currently: {apiUrl}</p>
      </div>
    </div>
  );
}
