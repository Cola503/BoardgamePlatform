import {sky} from './art.js';
import {RoomClient} from './shared/room-client.js';
import {Chat} from './shared/chat.js';
import {lobby} from './shared/lobby.js';
import {invite} from './shared/invite.js';
import {$,btn,header,page,popup,conceal,say,message} from './shared/ui.js';
import {createHub,games} from './hub/hub.js';

const client = new RoomClient();
const hub = createHub(client, enter);
let room, game, chat, lifecycle, generation = 0, blockedSeat;
$('#sky').innerHTML = sky();

function dispose() {
  ++generation;
  client.close();
  conceal();
  lifecycle?.abort();
  lifecycle = room = game = chat = blockedSeat = null;
  delete document.body.dataset.table;
  $('#roomCode').hidden = true;
  page.replaceChildren();
}

function home() {
  if (room && !['end','aborted'].includes(room.phase)) {
    const warn = room.phase==='lobby' ? '返回大厅会保留座位。要释放座位请点「离开房间」。' :
      '返回大厅会保留座位。仍有人在线时计时继续，全员离线 30 分钟后房间关闭。';
    if (!confirm(warn+' 确定返回？')) return;
  }
  dispose();
  hub.home();
}

async function enter(state, replace='') {
  dispose();
  const token = generation;
  const spec = games.get(state.game);
  if (!spec) { home(); say('当前页面尚未适配该游戏，请更新后重试'); return; }
  // A reload may arrive before the previous SSE socket closes. Only replace this
  // history entry's own stream. A separate tab must still claim the seat.
  const restore = state.game==='ninja';
  if (restore && !replace && history.state?.room===state.code &&
      performance.getEntriesByType('navigation')[0]?.type==='reload') {
    replace = history.state.windowId || '';
  }
  history.replaceState(restore ? {room:state.code,windowId:client.windowId} : {},'', '/r/'+state.code);
  page.innerHTML = '<p class="blank">正在连接牌桌…</p>';
  let module;
  try { module = await spec.load(); }
  catch {
    if (token===generation) page.innerHTML = '<p class="blank">牌桌加载失败，请刷新页面重试。</p>';
    return;
  }
  if (token!==generation) return;
  lifecycle = new AbortController();
  chat = new Chat();
  game = module.mount({client,act,renderRoom,chat,signal:lifecycle.signal});
  room = state;
  client.connect(room.code, events, replace);
}

const events = {
  state: update,
  voice: e => game.voice?.(e),
  offline(closed) {
    if (!room) return;
    delete room.self;
    conceal();
    const notice = game.offline();
    page.className = 'disconnected panel';
    page.innerHTML = '<h2>连接中断，已收起私密信息</h2><p>'+(notice ? esc(notice)+'　' : '')+(closed?'请重新连接':'正在重连…')+'</p>'+btn('retryRoom','重新连接','gold');
  },
  blocked(kind,replace) {
    const code = room.code;
    dispose();
    if (kind==='gone') { home(); say('座位已释放或房间已关闭'); return; }
    const other = kind==='occupied';
    blockedSeat = {code, replace:other?replace:''};
    header('座位已占用','',true);
    page.className = 'disconnected panel';
    page.innerHTML = '<h2>'+(other?'此座位已在另一个窗口打开':'另一窗口已接管座位')+'</h2><p>同一座位只能在一个窗口操作。</p><div class="row actions">'+
      btn('home','返回大厅','line')+btn('claim',other?'接管此座位':'重新连接','gold')+'</div>';
  }
};

function update(state) {
  if (!room || room.code!==state.code || state.rev<room.rev) return;
  if (room.stage!==state.stage) {
    if (!['rules','reference'].includes(popup.dataset.kind)) conceal();
    if (state.phase==='lobby' || room.gameId!==state.gameId) {
      chat.tab = 'log'; chat.draft = ''; chat.readId = null;
    }
  }
  room = state;
  game.update(state);
  renderRoom();
}

function renderRoom() {
  if (!room || !client.online) return;
  const text = $('#text'), typing = text && text===document.activeElement;
  const scroll = $('#scroll'), oldTop = scroll?.scrollTop || 0;
  const bottom = !scroll || oldTop+scroll.clientHeight>=scroll.scrollHeight-42;
  const waiting = room.phase==='lobby', finished = ['end','aborted'].includes(room.phase);
  const title = games.get(room.game).title;
  const me = room.players.find(p=>p.seat===room.me);
  document.body.dataset.table = waiting?'lobby':room.game;
  header(title+'　/　'+(waiting?'等候室':finished?'本局结束':room.practice?'单人试玩':game.subtitle ?? (room.game==='uno'?'单局速玩':'圆桌夜议')), me.name);
  $('#roomCode').hidden = room.practice;
  $('#roomCode').textContent = '房间 '+room.code;
  const saved = game.beforeRender?.();
  page.className = waiting?'hall':game.tableClass ?? (room.game==='avalon'?'room':'uno');
  page.innerHTML = waiting ? lobby(room,game,chat.render(room)) : game.board();
  if (typing && $('#text')) {
    $('#text').focus({preventScroll:true});
    $('#text').setSelectionRange(text.selectionStart,text.selectionEnd);
  }
  const next = $('#scroll');
  if (next) next.scrollTop = (waiting||chat.tab==='chat')&&bottom ? next.scrollHeight : oldTop;
  game.afterRender?.(saved);
}

function act(type, fields={}) {
  if (!client.online || !room) return say('正在重连，请稍候');
  const stage = room.stage;
  client.submit(room,type,fields, result => {
    if (!result) { dispose(); home(); return; }
    if (type==='chat' && chat.draft===fields.text) chat.draft='';
    if (stage===room.stage) {
      game.submitted?.(type);
      if (type!=='chat' && !['reference','rules'].includes(popup.dataset.kind)) conceal();
    }
    // Presence changes can share rev. Don't roll back a newer SSE frame with an HTTP reply.
    if (result.rev>room.rev) update(result);
    else if (type==='chat') renderRoom();
  }, error => {
    if (game.submitFailed?.(error)) return reconnect();
    if (error.status===400 && /过期|更新|接管|未连接/.test(error.message)) {
      say('牌桌已更新，请重新选择');
      reconnect();
    } else if (popup.open && $('.warn')) $('.warn').textContent = error.message;
    else message(error);
  });
}

function reconnect() {
  if (!room) return;
  client.close();
  events.offline(false);
  client.connect(room.code,events);
}

document.addEventListener('click',async e=>{
  const el = e.target.closest('[data-do]');
  if (!el || el.disabled) return;
  const a = el.dataset.do, seat = Number(el.dataset.seat);
  if (a==='close') return conceal();
  if (a==='home') return home();
  if (a==='retryRoom') return reconnect();
  if (a==='claim' && blockedSeat) {
    const claim = blockedSeat;
    el.disabled = true;
    try {
      const latest = await client.api('recover',{code:claim.code});
      if (claim!==blockedSeat) return;
      if (latest) await enter(latest,claim.replace);
      else { home(); say('座位已释放'); }
    } catch (error) { message(error); el.disabled=false; }
    return;
  }
  if (!room) return hub.click(a,el).catch(message);
  if (!client.online) return;
  if (a==='invite') return invite(hub.session,room);
  if (a==='chat'||a==='log') {
    game.togglePanel?.(a);
    chat.tab=a;
    renderRoom();
    const scroll=$('#scroll');
    if (scroll) scroll.scrollTop=a==='log'?0:scroll.scrollHeight;
    page.querySelector('[data-do="'+a+'"]')?.focus({preventScroll:true});
    return;
  }
  if (a==='ready') {
    const ready = !room.players.find(p=>p.seat===room.me).ready;
    if (ready) game.ready?.();
    return act('ready',{ready});
  }
  if (a==='kick' && confirm('移除 '+seat+' 号玩家？')) return act('kick',{seat});
  if (a==='leave' && confirm('离开房间并释放座位？')) return act('leave');
  if (['fill','start','rematch'].includes(a)) return act(a);
  game.click(a,el,seat);
});
document.addEventListener('input',e=>{
  if (!room) hub.input(e.target);
  else if (e.target.id==='text') chat.draft=e.target.value;
});
document.addEventListener('submit',e=>{
  e.preventDefault();
  if (!room) hub.submit(e.target);
  else if (e.target.id==='chat' && chat.draft.trim()) act('chat',{text:chat.draft});
});
popup.addEventListener('cancel',conceal);
window.addEventListener('offline',()=>{if(room){client.close();events.offline(true);}});
window.addEventListener('online',()=>{if(room&&!client.online)reconnect();});
window.addEventListener('pagehide',dispose);
window.addEventListener('pageshow',e=>{if(e.persisted)hub.start();});
hub.start();
