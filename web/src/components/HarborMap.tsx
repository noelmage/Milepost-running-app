// A schematic of the fictional Harbor Half. No remote maps or location access.
export function HarborMap({ active = 1 }: { active?: number }) {
  const stops = [
    { x: 82, y: 188, name: 'Museum', tx: 41, ty: 226 },
    { x: 313, y: 90, name: 'River Park', tx: 278, ty: 57 },
    { x: 430, y: 244, name: 'Old Port', tx: 390, ty: 286 },
  ];
  return <svg viewBox="0 0 520 332" className="mp-map" role="img" aria-label="Sample course from Museum to River Park and Old Port">
    <defs>
      <pattern id="blocks" width="91" height="63" patternUnits="userSpaceOnUse" patternTransform="rotate(-19)">
        <rect width="91" height="63" fill="#fcf7ec"/>
        <rect x="4" y="5" width="38" height="52" rx="4" fill="#e6dfcf"/>
        <rect x="47" y="5" width="39" height="20" rx="4" fill="#ebe4d6"/>
        <rect x="47" y="29" width="39" height="28" rx="4" fill="#e6dfcf"/>
      </pattern>
      <pattern id="trees" width="31" height="26" patternUnits="userSpaceOnUse" patternTransform="rotate(15)">
        <rect width="31" height="26" fill="#c2d7b7"/><circle cx="7" cy="8" r="4" fill="#9abb92"/><circle cx="24" cy="21" r="5" fill="#aac69e"/>
      </pattern>
      <path id="harbor-route" d="M-12 258 82 226V188L65 139Q61 125 78 119L162 90Q176 85 181 102L196 144Q202 159 218 151L313 90 355 110Q367 116 361 132L341 175Q335 188 348 197L430 244 548 207"/>
    </defs>
    <rect width="520" height="332" fill="url(#blocks)"/>
    <path d="M256 -9 425 34 368 157 272 120Z M-10 32 76 4 87 54 -10 86Z M-20 312 134 252 164 342H0" fill="url(#trees)"/>
    <path d="M140 345C144 197 254 243 281 140S185 68 213 -20" fill="none" stroke="#a5c9d4" strokeWidth="56"/>
    <path d="M132 354C146 218 236 239 271 140S175 68 204 -20" fill="none" stroke="#d5e8e9" strokeWidth="3"/>
    <path d="M-10 165 190 94M225 147 325 83 530 178M51 350 291 206 531 298" stroke="#fffaf0" strokeWidth="16" fill="none"/>
    <use href="#harbor-route" stroke="#fff9ed" strokeWidth="14" fill="none" strokeLinejoin="round"/>
    <use href="#harbor-route" stroke="#c64a2e" strokeWidth="7" fill="none" strokeLinejoin="round"/>
    <path d="M83 188 194 193 245 160 313 90" stroke="#224e3e" strokeDasharray="3 8" strokeLinecap="round" strokeWidth="4" fill="none"/>
    <g fontFamily="system-ui" fontSize="17" fontWeight="750" fill="#1b342a">
      {stops.map(({ x, y, name, tx, ty }, i) => <g key={name}>
        <rect x={tx-9} y={ty-19} rx="7" width={name.length * 9 + 24} height="28" fill="#fffdf7"/>
        <text x={tx} y={ty+1}>{name}</text>
        {active === i && <circle cx={x} cy={y} r="31" fill="#234d3c" opacity=".19"/>}
        <circle cx={x} cy={y} r="18" stroke="#fffdf7" strokeWidth="4" fill={active === i ? '#214f3e' : '#c64a2e'}/>
        <text x={x} y={y+6} textAnchor="middle" fill="white">{i+1}</text>
      </g>)}
    </g>
    <g transform="translate(34 33)" fill="#19382e"><circle r="20" fill="#fffcf5"/><path d="M0 -15 8 10 0 6 -8 10Z"/></g>
  </svg>;
}
