const paths={
  lock:'M5 10h14v11H5zM8 10V7a4 4 0 0 1 8 0v3m-4 4v3',
  aim:'M4 12a8 8 0 1 0 16 0 8 8 0 0 0-16 0M12 1v5m0 12v5M1 12h5m12 0h5M10 12h4m-2-2v4',
  crown:'M2 6l5.5 4L12 3l4.5 7L22 6l-3 11H5z M5 21h14',
  sound:'M11 4 5 9H2v6h3l6 5z M15 8q4 4 0 8 M18 5q7 7 0 14',
  mute:'M11 4 5 9H2v6h3l6 5z M16 9l6 6m0-6-6 6',
  book:'M12 6Q8 3 2 5v14q6-2 10 1 4-3 10-1V5q-6-2-10 1v14',
  people:'M15 21v-2q0-4-6-4t-6 4v2M9 3a4 4 0 1 0 .01 0M16 4a4 4 0 0 1 0 7.5m2 4q4 .5 4 5',
  time:'M12 2a10 10 0 1 0 .01 0M12 6v6l4 2',
  user:'M12 3a4 4 0 1 0 .01 0M4 21q0-6 8-6t8 6',
  dice:'M4 3h16l1 1v16l-1 1H4l-1-1V4z M8 8h.1M16 8h.1M12 12h.1M8 16h.1M16 16h.1',
  right:'M3 12h18m-7-7 7 7-7 7',plus:'M5 12h14M12 5v14',
  close:'M5 5l14 14M19 5 5 19',check:'m4 12 5 5L20 6',
  copy:'M9 9h12v12H9zM15 6V3H3v12h3', back:'M20 12H4m7 7-7-7 7-7',
  flag:'M5 22V3q4-3 9 0t7 0v10q-3 3-7 0t-9 0',
  bot:'M12 3v4m-2-4h4M5 7h14l2 2v9l-2 2H5l-2-2V9ZM9 12v2m6-2v2M1 12v3m22-3v3',
  card:'M6 2h12l1 1v18l-1 1H6l-1-1V3ZM12 7l3 5-3 5-3-5Z',
  chat:'M4 4h16l2 2v10l-2 2H9l-6 4v-5l-1-1V6zM7 11h.2m4.8 0h.2m4.8 0h.2',
  send:'M3 3l19 9-19 9 3-9ZM6 12h15', log:'M5 4h14v16H5zM9 9h6M9 14h6',
  fire:'M12 2q1 6-5 9Q4 9 5 8 0 21 12 22 26 21 18 8l-1 5q0-6-5-11ZM12 14q-6 8 0 8t0-8',
  anchor:'M12 8a3 3 0 1 0-.01 0M12 8v14M8 11h8M2 15q10 14 20 0M2 19v-4h4m12 0h4v4',
  moon:'M20 15A9 9 0 0 1 9 3a9 9 0 1 0 11 12Z'
};
export function icon(name,size=19){
  return `<svg aria-hidden="true" width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="${name==='dice'?2.3:1.65}" stroke-linecap="round" stroke-linejoin="round"><path d="${paths[name]}"/></svg>`;
}
const times=(n,fn)=>Array.from({length:n},(_,i)=>fn(i)).join('');
const spark=(x,y,r)=>`<path transform="translate(${x} ${y}) scale(${r/10})" d="M0-14 2-2 10 0 2 2 0 14-2 2-10 0-2-2Z" stroke="none" fill="#ffdf95"/>`;
function stars(n){
  let seed=811;
  const rnd=()=> (seed=seed*16807%2147483647)/2147483647;
  return times(n,i=>`<circle cx="${(rnd()*218).toFixed(1)}" cy="${(rnd()*219).toFixed(1)}" r="${i%4===0?1:0.55}" opacity="${rnd().toFixed(2)}"/>`);
}
export function sky(){
  return `<svg viewBox="0 0 1440 900" preserveAspectRatio="xMidYMid slice" width="100%" height="100%">
    <g transform="scale(6.6 4.5)" fill="#d7d1a9" opacity=".49">${stars(300).replaceAll('r="1"','r="0.29"').replaceAll('r="0.55"','r="0.17"')}</g>
    <g fill="none" stroke="#a8cdca" stroke-width=".75" opacity=".11">
      ${times(42,i=>`<path d="M-40 ${670+i*5} q200 ${-115+i*4} 436 16 T870 ${705+i*6} T1540 ${590+i*8}"/>`)}
      ${times(16,i=>`<path d="M-10 ${204-i*8} Q230 ${258-i*13} 397 -30 M1240 -30 Q1280 ${165-i*7} 1500 ${280-i*10}"/>`)}
    </g></svg>`;
}
export function orbit(){
  return `<svg class="orbit" viewBox="0 0 550 550" fill="none" stroke="#dcbc81"><circle cx="275" cy="275" r="227" opacity=".36"/><circle cx="275" cy="275" r="213" opacity=".2" stroke-dasharray="2 5"/><circle cx="275" cy="275" r="187" opacity=".22"/>
  ${times(96,i=>`<path transform="rotate(${i*3.75} 275 275)" opacity=".5" d="M275 48v${i%4===0?12:5}"/>`)}
  ${spark(275,47,13)+spark(90,144,7)+spark(460,144,7)+spark(49,250,6)+spark(505,284,8)}</svg>`;
}
export function insignia(){
  const burst=times(42,i=>`<path transform="rotate(${i*360/42} 200 200)" d="M200 55v${i%3?15:28}" stroke="#ab9160" opacity=".6"/>`);
  return `<svg class="seal" viewBox="0 0 400 400" aria-hidden="true">
   <defs>
    <linearGradient id="metal" x1="0" y1="0" x2=".6" y2="1"><stop stop-color="#bc9458"/><stop offset=".4" stop-color="#fff0b9"/><stop offset="1" stop-color="#bb9054"/></linearGradient>
    <linearGradient id="glass" x2=".65" y2="1"><stop stop-color="#205260"/><stop offset=".6" stop-color="#103443"/><stop offset="1" stop-color="#071d29"/></linearGradient>
   </defs>
   <g fill="none" stroke="url(#metal)"><circle cx="200" cy="200" r="152"/><circle cx="200" cy="200" r="146"/>
   <circle cx="200" cy="200" r="119" stroke-dasharray="2 5"/>${burst}
   ${times(7,i=>`<g transform="rotate(${360*i/7} 200 200)"><path d="M187 50 200 33 213 50 200 67Z" fill="#103341"/><path d="M200 40l6 10-6 10-6-10Z" fill="url(#metal)"/></g>`)}
   </g>
   <g stroke="url(#metal)" stroke-linejoin="round">
    <path fill="url(#glass)" stroke-width="4" d="M200 86Q242 124 301 119L293 202Q288 273 200 323 112 273 107 202L99 119Q158 124 200 86Z"/>
    <path fill="#152d39" d="M200 99Q239 130 289 131L281 200Q277 266 200 310 123 266 119 200L111 131Q161 130 200 99Z"/>
    <path fill="#275359" d="M200 104Q162 134 116 135L123 201Q126 259 200 305Z"/>
    ${times(2,i=>`<g transform="${i?'translate(400 0) scale(-1 1)':''}">
      <path stroke-width="1.3" d="M180 260Q145 234 148 190" fill="none"/>
      ${times(6,j=>`<g transform="translate(${148+.84*j*j} ${190+j*12}) rotate(${-25+j*10})"><path d="M0 2Q-14 1-17-13-4-10 0 2M0 2Q12-3 10-14 0-9 0 2" fill="url(#metal)" stroke="none"/></g>`)}
    </g>`)}
    <path fill="#e9d39c" d="M189 177H211L207 257 200 285 193 257Z"/>
    <path fill="#ba8a51" d="M200 177H211L207 257 200 285Z"/>
    <path fill="#242832" stroke-width="2" d="M196 175v-38h8v38Z"/>
    <path fill="url(#metal)" d="M162 183l8-11h60l8 11-38-4ZM200 117l9 12-9 14-9-14Z"/>
    <path d="M200 164l12 12-12 12-12-12Z" fill="#692d38" stroke-width="2"/>
   </g>
   ${spark(200,175,6)+spark(132,151,6)+spark(268,151,6)+spark(157,160,3)+spark(243,160,3)}
  </svg>`;
}
