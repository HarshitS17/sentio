'use client';
import { useRef, useState } from 'react';

export function EvidenceId({ value }: { value: string }) {
  const details = useRef<HTMLDetailsElement>(null);
  const [status, setStatus] = useState('');
  const short = value.length > 20;
  async function copy() {
    try {
      await navigator.clipboard.writeText(value);
      setStatus('Copied');
    } catch {
      if (details.current) details.current.open = true;
      setStatus('Select the ID to copy manually.');
    }
  }
  return (
    <div className="evidence-id">
      {short ? (
        <details ref={details}>
          <summary aria-label="Inspect full article ID"><code>{value.slice(0, 8)}…{value.slice(-6)}</code></summary>
          <code className="full-id">{value}</code>
        </details>
      ) : <code className="full-id">{value}</code>}
      <button type="button" onClick={copy} aria-label="Copy full article ID">Copy ID</button>
      <span role="status">{status}</span>
    </div>
  );
}
