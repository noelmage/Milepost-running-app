import { useState } from 'react';
import { Link2 } from 'lucide-react';

export type ManagePreview = (action: 'publish' | 'revoke') => Promise<{ token?: string; expires?: number }>;

export function PreviewSharing({ manage, finished }: { manage: ManagePreview; finished: boolean }) {
  const [link, setLink] = useState('');
  const [message, setMessage] = useState('');
  const [busy, setBusy] = useState(false);
  async function change(action: 'publish' | 'revoke') {
    setBusy(true);
    setMessage('');
    try {
      const { token } = await manage(action);
      setLink(token ? window.location.origin + '/#preview=' + token : '');
      setMessage(token ? 'Preview ready for seven days.' : 'Preview access turned off.');
    } catch {
      setMessage('Could not update the preview. Check your connection and try again.');
    } finally {
      setBusy(false);
    }
  }
  return <section className="mb-5 rounded-2xl border border-[var(--border)] p-4">
    <h3 className="flex items-center gap-2 font-bold"><Link2 size={18} /> Read-only preview</h3>
    <p className="mt-2 text-sm">Anyone with the link can see the race name, start, viewing stop names, distances and target times for seven days. Check names for private details first.</p>
    <p className="mt-1 text-xs text-[var(--muted)]">A snapshot only. No crew access or live updates. Creating a link replaces the previous one.</p>
    <div className="mt-2 flex flex-wrap gap-2">
      {!finished && <button type="button" disabled={busy}
        className="mp-primary" onClick={() => void change('publish')}>{link ? 'Replace preview link' : 'Create preview link'}</button>}
      <button type="button" disabled={busy} className="mp-outline" onClick={() => void change('revoke')}>Revoke preview</button>
    </div>
    {link && <div className="mt-3 flex flex-wrap items-center gap-2">
      <input aria-label="Preview link" readOnly value={link} onFocus={e => e.target.select()}
        className="min-h-11 min-w-0 flex-1 rounded-lg border border-[var(--border)] px-2 text-sm" />
      <button type="button" className="mp-outline" disabled={busy} onClick={async () => {
        try {
          await navigator.clipboard.writeText(link);
          setMessage('Preview link copied.');
        } catch { setMessage('Select and copy the link above.'); }
      }}>Copy preview link</button>
    </div>}
    <p className="mt-1 text-sm" role="status">{message}</p>
  </section>;
}
