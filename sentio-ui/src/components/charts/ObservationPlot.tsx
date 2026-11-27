'use client';
import { useId, useMemo, useState, type KeyboardEvent, type PointerEvent } from 'react';
import { State } from '@/components/shared/Workspace';
import { priceNumber, signed } from '@/lib/live-data';

export interface Point {
  id: string;
  time: string;
  value: number;
  samples?: number;
}

const hour = 3_600_000;
const day = 24 * hour;
const dayLabel = new Intl.DateTimeFormat('en-GB', {
  day: '2-digit', month: 'short', timeZone: 'UTC',
});
const monthLabel = new Intl.DateTimeFormat('en-GB', {
  month: 'short', year: 'numeric', timeZone: 'UTC',
});
const timeSteps = [
  1, 5, 10, 50, 100, 250, 500, 1000, 5000, 15000, 30000, 60000,
  300000, 900000, 1800000, hour, 2 * hour, 4 * hour, 6 * hour, 12 * hour,
  day, 2 * day, 7 * day, 14 * day, 30 * day, 90 * day, 180 * day, 365 * day,
];

function priceTicks(low: number, high: number) {
  if (low === high) return [low];
  const target = (high - low) / 4;
  const magnitude = 10 ** Math.floor(Math.log10(target));
  const multiple = [1, 2, 2.5, 5, 10].find(n => n * magnitude >= target) ?? 10;
  const step = multiple * magnitude;
  const start = Math.floor(low / step);
  const end = Math.ceil(high / step);
  // Very small differences between large prices can exceed floating-point resolution.
  if (!Number.isSafeInteger(start) || !Number.isSafeInteger(end) || end - start > 8) {
    return [low, high];
  }
  const ticks = Array.from({ length: end - start + 1 }, (_, i) =>
    Number(((start + i) * step).toPrecision(15)),
  );
  return ticks.every(Number.isFinite) && ticks[0] <= low && ticks[ticks.length - 1] >= high && new Set(ticks).size === ticks.length
    ? ticks : [low, high];
}

function timeTicks(first: number, last: number) {
  if (first === last) return [first];
  const range = last - first;
  const target = range / 4;
  const step = target > timeSteps[timeSteps.length - 1] ? target :
    timeSteps.reduce((best, n) => Math.abs(target - n) < Math.abs(target - best) ? n : best);
  const ticks: number[] = [];
  for (let t = Math.ceil(first / step) * step; t <= last; t += step) ticks.push(t);
  return ticks.length >= 2 ? ticks : [first, last];
}

function timeAxisLabel(ms: number, step: number, range: number) {
  const iso = new Date(ms).toISOString();
  if (step >= 31 * day) return monthLabel.format(ms);
  if (range >= 5 * day || (range >= hour && ms % day === 0)) return dayLabel.format(ms);
  if (step >= 60000) return iso.slice(11, 16);
  if (step >= 1000 || (step === 0 && ms % 1000 === 0)) return iso.slice(11, 19);
  return iso.slice(11, 23);
}

function layout(points: Point[], sentiment: boolean) {
  const sorted = points.map(point => ({ ...point, ms: Date.parse(point.time) }))
    .filter(point => Number.isFinite(point.ms) && Number.isFinite(point.value))
    .sort((a, b) => a.ms - b.ms);
  if (!sorted.length) return null;

  const values = sorted.map(point => point.value);
  const levels = sentiment ? [-1, -0.5, 0, 0.5, 1] : priceTicks(Math.min(...values), Math.max(...values));
  const low = levels[0], high = levels[levels.length - 1];
  const first = sorted[0].ms, last = sorted[sorted.length - 1].ms;
  const x = (ms: number) => first === last ? 50 : (ms - first) / (last - first) * 100;
  const y = (value: number) => low === high ? 50 : (high - value) / (high - low) * 100;
  const ticks = timeTicks(first, last);
  const timeStep = ticks.length > 1 ? ticks[1] - ticks[0] : 0;
  return {
    points: sorted.map(point => ({ ...point, x: x(point.ms), y: y(point.value) })),
    levels: levels.map(value => ({
      value,
      y: y(value),
      label: sentiment ? signed(value, 1) : priceNumber(value),
    })),
    times: ticks.map(ms => ({ ms, x: x(ms), label: timeAxisLabel(ms, timeStep, last - first) })),
  };
}

function readoutTime(time: string) {
  const iso = new Date(time).toISOString();
  // Date supplies the UTC clock, while the source supplies any sub-millisecond precision.
  const fraction = time.match(/:\d{2}\.(\d+)/)?.[1]?.replace(/0+$/, '');
  const seconds = iso.slice(17, 19);
  const clock = fraction || seconds !== '00' ? iso.slice(11, 19) : iso.slice(11, 16);
  return dayLabel.format(new Date(time)) + ' ' + iso.slice(0, 4) + ', ' + clock +
    (fraction ? '.' + fraction : '') + ' UTC';
}

export function ObservationPlot({ points, unit, sentiment = false }: {
  points: Point[]; unit: string; sentiment?: boolean;
}) {
  const plot = useMemo(() => layout(points, sentiment), [points, sentiment]);
  const [pinned, setPinned] = useState<string | null>(null);
  const [preview, setPreview] = useState<string | null>(null);
  const tipId = useId();
  if (!plot) return <State title="No plottable observations" detail="A timestamp and a numeric value are required." />;

  const data = plot.points;
  const pinnedPoint = data.find(point => point.id === pinned);
  const active = pinnedPoint ?? data.find(point => point.id === preview);
  const latest = data[data.length - 1];
  const shown = active ?? latest;
  const display = (value: number) => sentiment ? signed(value) : priceNumber(value);

  function inspect(event: PointerEvent<HTMLDivElement>) {
    if (event.pointerType !== 'mouse' || pinnedPoint) return;
    const box = event.currentTarget.getBoundingClientRect();
    const x = event.clientX - box.left, y = event.clientY - box.top;
    const distance = (point: typeof shown) =>
      Math.hypot(box.width * point.x / 100 - x, box.height * point.y / 100 - y);
    const nearest = data.reduce((a, b) => distance(a) <= distance(b) ? a : b);
    setPreview(nearest.id);
  }

  function navigate(event: KeyboardEvent<HTMLButtonElement>, index: number) {
    if (event.key === 'Escape') {
      setPinned(null);
      setPreview(null);
      return;
    }
    const destination: Record<string, number> = {
      ArrowRight: index + 1, ArrowLeft: index - 1, Home: 0, End: data.length - 1,
    };
    if (!(event.key in destination)) return;
    event.preventDefault();
    const next = Math.max(0, Math.min(data.length - 1, destination[event.key]));
    setPinned(null);
    event.currentTarget.parentElement?.querySelectorAll<HTMLButtonElement>('.plot-point')[next]?.focus();
    setPreview(data[next].id);
  }

  return (
    <figure className="observation-chart">
      <figcaption>
        <span className="series-label">{unit}</span>
        <span>{data.length} {data.length === 1 ? 'observation' : 'observations'} · UTC</span>
      </figcaption>
      <p className="sr-only" id={tipId + '-help'}>
        Use the arrow keys to inspect points. Enter pins a point. Escape clears selection.
      </p>
      <div className="chart-frame">
        <div className="chart-y" aria-hidden="true">
          {plot.levels.map(level => (
            <span key={level.value} style={{ top: level.y + '%' }}>{level.label}</span>
          ))}
        </div>
        <div className="chart-field" role="group" aria-label={unit + ' by observation time'}
          aria-describedby={tipId + '-help'} onPointerMove={inspect} onPointerLeave={() => setPreview(null)}>
          {plot.levels.map(level => (
            <i aria-hidden="true" key={level.value} className={level.value === 0 ? 'chart-rule reference' : 'chart-rule'}
              style={{ top: level.y + '%' }} />
          ))}
          {plot.times.map(tick => (
            <i aria-hidden="true" key={tick.ms} className="chart-time-rule" style={{ left: tick.x + '%' }} />
          ))}
          {active && <div className="chart-guides" aria-hidden="true">
            <i style={{ left: active.x + '%' }} /><b style={{ top: active.y + '%' }} />
          </div>}
          {data.map((point, index) => (
            <button key={point.id} type="button" className={active?.id === point.id ? 'plot-point inspected' : 'plot-point'}
              style={{ left: point.x + '%', top: point.y + '%' }} tabIndex={point.id === shown.id ? 0 : -1}
              aria-label={point.time + ' · ' + display(point.value) + ' ' + unit}
              aria-pressed={point.id === pinnedPoint?.id} aria-describedby={active?.id === point.id ? tipId : undefined}
              onFocus={() => setPreview(point.id)} onBlur={() => setPreview(null)}
              onKeyDown={event => navigate(event, index)}
              onClick={() => {
                setPinned(pinnedPoint?.id === point.id ? null : point.id);
                setPreview(point.id);
              }} />
          ))}
        </div>
        <div className="chart-x" aria-hidden="true">
          {plot.times.map(tick => (
            <span key={tick.ms} style={{ left: tick.x + '%' }}
              className={tick.x < 6 ? 'left-edge' : tick.x > 94 ? 'right-edge' : undefined}>
              {tick.label}
            </span>
          ))}
        </div>
      </div>
      <div className="chart-readout" id={tipId} role={active ? 'tooltip' : undefined}>
        <span className="readout-kind">{pinnedPoint ? 'Pinned' : active ? 'Inspecting' : 'Latest'}</span>
        <strong>{display(shown.value)}</strong>
        <time dateTime={shown.time} title={shown.time}>{readoutTime(shown.time)}</time>
        {shown.samples != null && <span>{shown.samples} {shown.samples === 1 ? 'sample' : 'samples'}</span>}
      </div>
      <details className="chart-data">
        <summary>Observation values</summary>
        <div className="detail-scroll">
          <table className="evidence-table">
            <thead><tr>
              <th scope="col">Source timestamp</th><th scope="col">{unit}</th>
              {sentiment && <th scope="col">Samples</th>}
            </tr></thead>
            <tbody>{data.map(point => (
              <tr key={point.id}>
                <td><time dateTime={point.time}>{point.time}</time></td><td>{point.value}</td>
                {sentiment && <td>{point.samples}</td>}
              </tr>
            ))}</tbody>
          </table>
        </div>
      </details>
    </figure>
  );
}
