import {icon as i} from './art.js';
import {roles,deck} from './rules.js';

const shortName=id=>id==='loyal'?'忠臣':roles[id]?.[0];
const sideClass=side=>side==='蓝'?'cool':'warm';
export function optionsFor(r){
  return [...new Set(deck(r.size,r.config))].map(id=>({id,name:shortName(id),side:roles[id][1]}));
}

// A single tab keeps its own notes. Only public deck information is used.
export function privateNotes(storage){
  let key='',values={};
  function sync(room){
    const next=room?.gameId&&!['end','aborted'].includes(room.phase)
      ? `avalon-notes:${room.code}:${room.gameId}:${room.me}` : '';
    if(next===key)return;
    values={};
    try{
      if(key&&room&&room.code===key.split(':')[1])storage.removeItem(key);
      const saved=next&&JSON.parse(storage.getItem(next));
      if(saved&&typeof saved==='object'&&!Array.isArray(saved)){
        const ids=optionsFor(room).map(x=>x.id);
        for(const p of room.players)if(p.seat!==room.me&&ids.includes(saved[p.seat]))values[p.seat]=saved[p.seat];
      }
    }catch{/* Storage may be disabled. Keep notes in memory. */}
    key=next;
  }
  function set(room,seat,id){
    sync(room);
    if(!key||room.me===seat||!room.players.some(p=>p.seat===seat))return;
    if(id==='')delete values[seat];
    else if(optionsFor(room).some(x=>x.id===id))values[seat]=id;
    else return;
    try{storage.setItem(key,JSON.stringify(values))}catch{}
  }
  function button(seat){
    const id=values[seat],name=id?shortName(id):'';
    return `<button data-do="guess" data-seat="${seat}" class="guessBtn ${id?sideClass(roles[id][1]):''}" aria-expanded="false"
        aria-controls="guessPicker" title="${name?'修改猜测':'身份未知，点击猜测'} · 仅自己可见" aria-label="${seat} 号，${name?'猜测为'+name+'，修改猜测':'身份未知，猜测身份'}">
        ${name?`<span class="${name.length===3?'trio':''}">${name}</span>`:'<span class="unknown" aria-hidden="true">?</span>'}</button>`;
  }
  function menu(room,seat){
    const items=optionsFor(room);
    return `<div class="noteTitle">${seat} 号 · 猜测身份<button data-do="closeGuess" aria-label="关闭猜测">${i('close',16)}</button></div>
      <p>仅自己可见 · 本局有效</p>
      ${['蓝','红'].map(side=>`<div class="roleList ${sideClass(side)}">${items.filter(v=>v.side===side).map(({id,name})=>
        `<button data-do="mark" data-id="${id}" aria-pressed="${values[seat]===id}">${name}</button>`).join('')}</div>`).join('')}
      <button class="clearGuess" data-do="mark" data-id="" ${values[seat]?'':'disabled'}>清除猜测</button>`;
  }
  return {sync,set,button,menu};
}

export function record(r,h,compare=false){
  const result=r.results.find(x=>x.round===h.round);
  const inspection=result&&r.inspections.find(x=>x.after===h.step);
  const chips=ss=>ss.map(n=>`<span class="chip ${n===r.me?'myChip':''}" aria-label="${n} 号${n===r.me?'（我）':''}">${n}</span>`).join('')||'<span class="none">无</span>';
  const votes=yes=>`<div class="logRow ${yes?'forVote':'againstVote'}">
    <span class="rowName">${i(yes?'check':'close',14)}${yes?'赞成':'反对'}</span>
    <div>${chips(h.seats.filter(n=>h.votes[n]===yes))}</div></div>`;
  return `<article class="entry ${h.pass?'approved':'rejected'}">
    <div class="logTitle"><h3>任务 ${h.quest}</h3><span>提案 ${h.attempt}</span>
      <strong>${h.yes} ∶ ${h.no}　${h.pass?'通过':h.yes===h.no?'平票否决':'否决'}</strong></div>
    <div class="logRow lineup"><span class="rowName" aria-label="队长 ${h.leader} 号">${i('crown',15)}${h.leader} 号</span>
       <div><span class="leadIn">提名</span>${chips(h.team)}</div></div>
    ${votes(true)}${votes(false)}
    ${result?`<div class="taskResult ${result.success?'blueInk':'redInk'}">${i(result.success?'flag':'fire',16)}任务${result.success?'成功':'失败'}</div>`:h.pass?'<div class="taskResult">任务执行中</div>':''}
    ${inspection?`<div class="ladyLog">${i('moon',14)}仙女查验　${inspection.from} 号 → ${inspection.to} 号</div>`:''}
    ${compare?`<button data-do="compare" class="compare" data-round="${h.round}">对比上次提案 ${i('right',14)}</button>`:''}
    </article>`;
}

// Original heraldic seals, drawn in vector paths so the cards scale on phones.
function seal(yes){
  const ticks=Array.from({length:24},(_,n)=>`<path transform="rotate(${n*15} 40 40)" d="M40 3v${n%3?3:6}"/>`).join('');
  const symbol=yes?'<path d="M40 16Q49 23 59 23L57 40Q55 53 40 63Q25 53 23 40L21 23Q31 23 40 16Z" fill="currentColor" fill-opacity=".14"/><path d="m29 38 8 8 15-17" stroke-width="4"/>':
    '<g id="blade"><path d="M19 15l8 4 28 32-4 4-29-32ZM44 56l13-12m-4 9 9 9m-3 0 3-3" stroke-width="2.5"/></g><use href="#blade" transform="translate(80 0) scale(-1 1)"/>';
  return `<svg aria-hidden="true" viewBox="0 0 80 80" stroke="currentColor" stroke-linecap="round" stroke-linejoin="round" fill="none"><g opacity=".62">${ticks}<circle cx="40" cy="40" r="30"/><circle cx="40" cy="40" r="34"/></g>${symbol}</svg>`;
}
export function ballotCards(pick){
  const card=(id,name)=>`<button class="ballot ${id}" data-do="${id}" aria-label="${name}" aria-pressed="${pick===id}">
      <span class="edge"></span>${seal(id==='yes')}<strong>${name}</strong>
      <span class="jewel"></span><span class="chosen">${i('check',15)}</span></button>`;
  return `<div class="ballotTray" role="group" aria-label="选择一张表决牌，确认前可以改选">
    <div class="hand">${card('yes','赞成')}${card('no','反对')}</div>
    <button data-do="cast" class="gold" ${pick?'':'disabled'}>${castText(pick)}</button></div>`;
}
export const castText=pick=>pick?'确认投票 · '+(pick==='yes'?'赞成':'反对'):'请选择一张牌';
export function strikeBubble(target,name){
  return `<div class="strikeBubble" role="group" aria-label="刺杀梅林">
    <div>${i('aim',19)}<strong>${target?name:'点击牌桌上标有准星的玩家'}</strong></div>
    ${target?`<div><button data-do="cancelStrike">取消</button><button data-do="commitStrike">确认刺杀</button></div>`:''}</div>`;
}
