export function PublicHeader({ home = false }: { home?: boolean }) {
  return <header className="mp-header">
    <a className="mp-brand font-display" href="/" aria-label="Milepost home">
      <img src="/icons/icon-192.png" width={36} height={36} alt="" />Milepost
    </a>
    <a className="mp-nav" href={home ? '#demo' : '/'}>{home ? 'Try the demo' : 'Open Milepost'} ↗</a>
  </header>;
}
