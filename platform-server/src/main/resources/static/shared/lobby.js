import {avatar,btn,esc} from './ui.js';

export function lobby(room, game, chat) {
  const {players, size, me, host, canStart} = room;
  const admin = me === host;
  const missing = size - players.length;
  const absent = players.find(p=>!p.online);
  const waiting = players.filter(p=>!p.ready);
  const reason = missing ? '还差 '+missing+' 人' : absent ? '等待'+esc(absent.name)+'上线' :
    waiting.length===1 ? '等待'+esc(waiting[0].name)+'准备' : waiting.length ? '还有 '+waiting.length+' 人未准备' : '开始游戏';
  function seat(n) {
    const p = players.find(p=>p.seat===n);
    if (!p) return btn('invite',n+' 号　＋ 邀请入座','vacant');
    const mine = n === me;
    return `<div class="member">${avatar(p)}<b>${esc(p.name)}</b><span>${n} 号${n===host?' · 房主':''}${mine?' · 你':p.bot?' · 电脑':''}</span>
      <strong class="${p.online && p.ready?'mint':'goldInk'}">${!p.online?'离线':p.ready?'已准备':'未准备'}</strong>
      ${mine?btn('ready',p.ready?'取消准备':game.readyLabel || '准备','subtle'):admin?btn('kick','移除','subtle',`data-seat="${n}" aria-label="移除${n}号"`):''}</div>`;
  }
  return `<div class="welcome"><div><h1>等大家准备好</h1><p>${game.description()}</p></div>
    <div class="row">${admin?game.settings():''}${btn('invite','邀请好友','gold')}</div></div>
    ${game.voiceBar?.()||''}
    <div class="waiting"><section class="box inset"><div class="spread"><h2>房间成员</h2>${players.length} / ${size} 人</div>
    ${Array.from({length:size},(_,i)=>seat(i+1)).join('')}
    ${game.details?.()||''}</section>
    <div class="waitingSide"><aside class="panel"><h2>房间聊天</h2>${chat}</aside>
      ${admin&&missing?btn('fill','用电脑补齐空位','line full'):''}
      ${admin?btn('start',reason,'gold full',canStart?'':'disabled'):'<p class="muted">'+(canStart?'等待房主开始':reason)+'</p>'}
    </div></div>${btn('leave','离开房间','subtle')}`;
}
