import {btn,esc} from './ui.js';
import {icon} from '../art.js';

export class Chat {
  tab = 'log';
  draft = '';
  readId = null;
  render(r, log, label='对局记录') {
    const lobby = r.phase==='lobby', chat = lobby || this.tab==='chat';
    const last = r.messages.at(-1)?.id;
    if (chat) this.readId = last;
    const tabs = lobby ? '' : `<div class="tabs">${btn('log',label,chat?'':'active')}${btn('chat','房间聊天'+(last&&last!==this.readId?' •':''),chat?'active':'')}</div>`;
    if (!chat) return tabs+'<div id="scroll">'+log+'</div>';
    const lines = r.messages.map(m=>`<p class="talk"><b>${m.seat} · ${esc(m.name)}${m.final?' · 刺杀讨论':''}</b>${esc(m.text)}</p>`).join('');
    const form = r.canSpeak ? `<form id="chat" class="field"><input id="text" aria-label="发给房间内所有人" maxlength="300" placeholder="${r.phase==='assassin'?'红方公开讨论…':'发给房间内所有人'}" value="${esc(this.draft)}" autocomplete="off"><button class="icon" aria-label="发送">${icon('send')}</button></form>` :
      '<p class="last">'+(r.floor?'轮流发言期间仅使用语音，文字聊天暂时关闭':'刺杀期间仅红方可发言')+'</p>';
    return tabs+'<div id="scroll">'+(lines||'<div class="blank">房间内所有人可见</div>')+'</div>'+form;
  }
}
