import {$, btn, esc, modal, popup, say} from '../../shared/ui.js';
import {createVoice} from '../../voice.js';
import {card, phases, rules} from './cards.js';

export {rules, help} from './cards.js';

const playerName = (room, seat) => esc(room.players.find(p => p.seat === seat).name);
const playerLabel = (room, seat) => seat + ' 号 ' + playerName(room, seat);
const points = values => values.length ? values.join(' + ') : '暂无标记';

function chairs(room) {
  return room.players.map(p => {
    const state = room.seats[p.seat];
    const status = [p.seat === room.me && '我', !room.practice && room.host === p.seat && '房主', p.bot && '电脑', !p.online && '离线',
      !state.alive && '出局', state.identity].filter(Boolean).join(' · ');
    return `<div class="nj-seat ${p.seat === room.me ? 'nj-mine' : ''} ${state.alive ? '' : 'nj-out'}" data-chair="${p.seat}">
      <span>${p.seat}</span><div><b>${esc(p.name)}</b><small>${status || '在场'}</small></div>
      <div class="nj-count"><b>${state.count} 枚</b><small>荣誉</small></div></div>`;
  }).join('');
}

function tableTitle(r) {
  if (r.phase === 'draft') return r.draft === 1 ? '第一选 · 留一传二' : '第二选 · 留一弃一';
  if (r.outcome) return r.phase === 'end' ? '整局结束' : '本轮揭示';
  if (r.phase === 'signal') return '首脑申报';
  if (r.phase === 'lock') return phases[r.step] + ' · 秘密选牌';
  if (r.phase === 'respond') return r.attacked + ' 号受到攻击';
  const play = r.queue[r.cursor];
  return play.seat + ' 号 · ' + card(play.card).name + ' ' + card(play.card).order;
}

function tableHint(r) {
  switch (r.phase) {
    case 'draft': return r.draft === 1 ? `余下两张传给 ${r.me % r.size + 1} 号` :
      `收到来自 ${r.me === 1 ? r.size : r.me - 1} 号的两张牌`;
    case 'lock': return '一起亮牌后，再按顺位选择目标';
    case 'respond': return '等待回应，出局后仍可参与桌谈';
    case 'signal': return '揭晓申报结果，再比较两家位阶';
    case 'grave': return '正在查看弃牌';
    case 'choose': return '等待查验者决定';
    default: return '按亮牌顺位依次行动';
  }
}

function logbook(r) {
  let last = '';
  return r.log.toReversed().map(item => {
    const title = `第 ${item.round} 轮 · ${item.phase}`;
    const head = last !== title ? `<h4>${title}</h4>` : '';
    last = title;
    return head + `<p>${esc(item.text)}</p>`;
  }).join('');
}

function result(r) {
  const winners = r.winners || [];
  const players = r.players.slice().sort((a,b) => (r.seats[b.seat].score ?? 0) - (r.seats[a.seat].score ?? 0));
  const title = winners.length ? `<h2>${winners.map(seat => playerName(r,seat)).join('、')}${winners.length > 1 ? ' 共同获胜' : ' 获胜'}</h2>` : '';
  return `<div class="nj-result">${title}<strong>${esc(r.outcome)}</strong>
    ${players.map(p => {
      const info = r.seats[p.seat];
      return `<div class="nj-award ${winners.includes(p.seat) ? 'nj-winner' : ''}">
        <b>${p.seat} · ${esc(p.name)}</b><span>${info.identity || (info.alive ? '在场' : '出局')}${!info.alive && info.identity ? ' · 出局' : ''}</span>
        <span>${info.reasons.join('、') || '本轮未领赏'}　+${info.reasons.length} 枚</span>
        ${winners.length ? `<b>${points(info.tokens)} = ${info.score} 分</b>` : ''}</div>`;
    }).join('')}</div>`;
}

function stage(r) {
  if (r.outcome) return result(r);
  return `<div class="nj-landscape">
    <h2>${tableTitle(r)}</h2><p>${tableHint(r)}</p>
    ${r.queue.length ? `<div class="nj-queue">${r.queue.map((play,i) =>
      `<span class="${i === r.cursor ? 'nj-active' : ''}">${play.seat} 号　${card(play.card).name} ${card(play.card).label.split(' · ')[1]}</span>`).join('')}</div>` : ''}
    </div>`;
}

export function mount({client, act, renderRoom, chat, signal}) {
  let room;
  let offset = 0;
  let hidden = false;
  let expanded = false;
  let panel = false;
  let selection = [];
  let target, second;
  let peek = 0, own = 1, other = 1;
  let sending = false;
  const voice = createVoice({get:() => room, api:client.api, notify:say, now:() => Date.now()+offset, signal});
  const voiceBar = () => room.settings.voice && !room.practice ?
    '<section id="voiceBar" class="panel voiceBar" aria-label="房间语音"></section>' : '';

  function offline() {
    const pending = sending;
    room = null;
    selection = [];
    target = second = null;
    sending = false;
    voice.reset();
    return pending ? '正在核对上一步' : '';
  }
  function update(next) {
    if (room?.stage !== next.stage) {
      selection = [];
      target = second = null;
      sending = false;
      peek = 0;
      own = other = 1;
      if (next.outcome) panel = false;
    }
    if (room?.gameId !== next.gameId) {
      expanded = false;
      panel = false;
    }
    if (room?.settings.voice && !next.settings.voice) voice.reset();
    if (room && room.host !== next.host && !next.practice)
      say(next.host + ' 号 ' + next.players.find(p=>p.seat===next.host).name + ' 已接任房主');
    room = next;
    offset = room.now - Date.now();
    if (sending === 'undo' ? !room.self?.done : room.self?.done) sending = false;
  }

  function countdown() {
    const clock = $('#nj-clock');
    if (!clock || !room?.until) return;
    const seconds = Math.max(0, Math.ceil((room.until-Date.now()-offset)/1000));
    clock.textContent = seconds + ' 秒';
    clock.classList.toggle('nj-urgent', seconds <= 5);
    const panelClock = $('#nj-panel-clock');
    if (panelClock) panelClock.textContent = clock.textContent;
  }
  const timer = setInterval(countdown,250);
  signal.addEventListener('abort',() => { clearInterval(timer); offline(); },{once:true});

  function settings() {
    const s = room.settings;
    const durations = [['sync','夜间选择'],['action','行动决定'],['reaction','受击回应']];
    modal('ninjaSettings',`<h2>房间设置</h2><div class="nj-settings">
      <label>房间人数<select id="nj-size">${Array.from({length:8},(_,i) =>
        `<option value="${i+4}" ${room.size === i+4 ? 'selected' : ''}>${i+4} 人</option>`).join('')}</select></label>
      ${durations.map(([field,label]) => `<label>${label}（秒）<input id="nj-${field}" type="number" min="8" max="30" value="${s[field]}"></label>`).join('')}
      <label>好友房语音<input id="nj-voice" type="checkbox" ${s.voice ? 'checked' : ''}></label></div>
      <p class="warn">时限可设为 8 至 30 秒。保存后所有真人需重新准备。</p>${btn('njSave','保存设置','gold full')}`);
  }

  function volume() {
    const items = [['mic','我的麦克风'],...room.players.filter(p=>!p.bot && p.seat !== room.me).map(p=>[p.seat,esc(p.name)])];
    modal('volume',`<h2>音量设置</h2>${items.map(([seat,title]) =>
      `<label class="nj-volume">${title}<input data-nj-level="${seat}" type="range" min="0" max="200" value="${voice.level(seat)}"></label>`).join('')}`);
    popup.querySelectorAll('[data-nj-level]').forEach(el =>
      el.addEventListener('input',() => voice.setLevel(el.dataset.njLevel,el.value)));
  }

  function hand(ids) {
    return `<div class="nj-hand">${ids.map(id => {
      const c = card(id);
      const selected = selection.includes(id) || room.self.locked?.includes(id);
      const playable = ['pick','grave'].includes(room.self.action) || (room.self.action === 'lock' && c.step === room.step);
      const content = `<span class="nj-art nj-art-${c.kind} nj-step-${c.step}"><i>${c.label}</i></span>
        <strong>${c.name}</strong><small>${c.text}</small>${selected ? '<em>已选</em>' : ''}`;
      return btn(playable ? 'njCard' : 'njDetail',content,'nj-card' + (playable ? ' nj-playable' : ''),
        `data-card="${id}" aria-pressed="${!!selected}"`);
    }).join('')}</div>`;
  }

  function tokenList(holder, key, selected, title, includeIdentity = false) {
    return `<div class="nj-targets"><span>${title}</span>
      ${includeIdentity ? tokenButton(0,'流派') : ''}
      ${Array.from({length:room.seats[holder].count},(_,i) => tokenButton(i+1,
        holder === room.me ? (i+1)+' 号 · '+room.self.tokens[i]+' 分' : '第 '+(i+1)+' 枚')).join('')}</div>`;

    function tokenButton(n,text) {
      return btn('njToken',text,'line',`data-key="${key}" data-token="${n}" aria-pressed="${n===selected}"`);
    }
  }

  function commands() {
    const self = room.self;
    if (sending) return '<span role="status">正在确认…</span>';
    const label = seat => playerLabel(room,seat);
    const id = room.queue[room.cursor]?.card;
    switch (self.action) {
      case 'pick':
        return btn('njPick','保留这张','gold',selection.length ? '' : 'disabled');
      case 'lock':
        return btn('njLock',selection.length ? '锁定本阶段 · ' + selection.length : '跳过并锁定','gold');
      case 'grave':
        return btn('njKeep','保留至后续时机','gold',selection.length ? '' : 'disabled') +
          btn('njPlay','立刻打出','line',selection.length && selection[0] < 31 ? '' : 'disabled');
      case 'target': {
        const ready = target && (id !== 13 || second);
        return `<div class="nj-targets">${self.targets.map(seat =>
          btn('njSeat',label(seat),'line',`data-seat="${seat}" aria-pressed="${seat===target || seat===second}"`)).join('')}</div>
          ${id === 16 && target ? tokenList(target,'peek',peek,'先查',true) : ''}
          ${btn('njTarget',ready ? '确认 · '+label(target)+(second?' 与 '+label(second):'') :
            id === 13 ? '请选择两个座位' : '请选择目标','gold',ready ? '' : 'disabled')}`;
      }
      case 'choose': {
        const name = label(self.recipient);
        const no = text => btn('njNo',text,'line');
        const yes = text => btn('njYes',text,'gold');
        if (id === 13) return yes('暗换 '+name+' 与 '+label(self.second))+no('保持原样');
        if (id === 15) return yes('公开 '+name+' 的流派')+no('保密');
        if (id === 16) {
          if (!self.tokens.length || !room.seats[self.recipient].count) return '没有可交换的标记'+no('知道了');
          return tokenList(room.me,'own',own,'我的标记') + tokenList(self.recipient,'other',other,name) +
            yes('确认交换') + no('不交换');
        }
        return self.recipient === room.me ? no('确认自查') : yes('击杀 '+name) + no('放过');
      }
      case 'respond':
        return self.reactions.map(n=>btn('njRespond','使用'+card(n).name,'gold',`data-card="${n}"`)).join('') +
          btn('njRespond','放弃','line','data-card="0"');
      case 'signal':
        return btn('njYes','申报首脑','gold') + btn('njNo','不申报','line');
    }
    if (room.phase === 'end') return (room.host === room.me ? btn('rematch','再来一局','gold') : '等待房主再开') + btn('home','返回大厅','line');
    if (room.phase === 'score') return room.host === room.me ? btn('continue','继续','gold') : '即将进入下一轮';
    if (!room.seats[room.me].alive) return '你本轮已出局，仍可参与桌谈';
    if (self.done) {
      if (room.phase === 'draft') return '已留牌，等待其他座位';
      if (room.phase === 'lock') return (self.locked.length ? '已锁定 · 等待亮牌' : '已跳过 · 等待亮牌') +
        (self.undo ? btn('njUndo','撤回','line') : '');
      return self.signal ? '已申报，等待揭示' : '已放弃，等待结果';
    }
    return '等待本步结束';
  }

  function privateArea() {
    const me = room.self;
    const toggle = btn('njHide',hidden ? '展开私密区' : '收起私密区','nj-link');
    const finished = room.phase === 'end';
    if (hidden) return `<section class="nj-private">${toggle}${room.outcome ? commands() : ''}</section>`;
    const intel = me.intel.slice(me.second ? -2 : -1);
    const current = room.queue[room.cursor];
    let clue = room.outcome ? '本轮奖励 · ' + points(me.rewards) :
      me.grave ? '盗墓者 · 从弃牌中选一张' : me.offer ? '选留一张' : me.action === 'target' ? card(current.card).text :
      me.action === 'lock' ? (me.hand.some(n => card(n).step===room.step) ? '选中要打出的牌，再次点选可取消' : '本阶段无可用牌，可以直接跳过') : '';
    if (me.offer && me.hand.length) clue += ' · 已保留 ' + card(me.hand[0]).name;
    const showHand = !room.outcome && !['target','choose'].includes(me.action);
    return `<section class="nj-private">
      <div class="nj-line"><b>${me.identity || '身份待确认'}</b>
        ${btn('njIntel',`${me.score} 分 · 情报 ${me.intel.length}`,'nj-link')}${toggle}</div>
      ${clue ? `<p class="nj-clue">${clue}</p>` : ''}
      ${intel.length && !room.outcome ? `<p class="nj-intel">${intel.map(esc).join('<br>')}</p>` : ''}
      ${showHand ? hand(me.grave || me.offer || me.hand) : ''}
      <div class="nj-actions" id="nj-action" tabindex="-1">${commands()}</div>
      ${finished ? '<p class="nj-clue">整局已结束，可以留在桌边继续聊天。</p>' : ''}
      </section>`;
  }

  function board() {
    const r = room;
    const step = r.phase === 'draft' ? 0 : r.step + 1;
    const track = ['轮抽', ...phases, '揭示'];
    return `<div class="nj-top">
      <strong>第 ${r.round} 轮</strong><div class="nj-track">${track.map((name,i) =>
        `<span class="${i === step ? 'nj-current' : ''}">${name}</span>`).join('')}</div>
      <b id="nj-clock">${r.until ? '' : '终局'}</b></div>
      ${voiceBar()}
      <div class="nj-grid">
        <section class="nj-roster ${expanded ? 'nj-expanded' : ''}"><div class="nj-line">
          <b>${r.size} 人 · ${r.discards} 弃牌</b>${btn('njExpand',expanded?'收起座位':'全部座位','nj-link nj-mobile')}
          ${panel ? '' : btn('njPanel','桌谈与记录','nj-link nj-mobile')}</div>
          <div class="nj-chairs">${chairs(r)}</div></section>
        <section class="nj-center">${stage(r)}${privateArea()}</section>
        <aside class="panel nj-discuss ${panel ? 'nj-open' : ''}">
          <div class="nj-mobile nj-panel-head"><strong>${track[step]}　<b id="nj-panel-clock">${r.until ? '' : '终局'}</b></strong>
          ${btn('njPanel',r.self.action ? '轮到你了 · 回到行动区' : '返回牌桌','nj-link')}</div>
          ${chat.render(r,logbook(r),'公开记录')}</aside>
      </div>`;
  }

  function send(type, fields) {
    if (sending || client.busy) return;
    sending = type;
    act(type,fields);
    renderRoom();
  }

  function click(action, el, seat) {
    if (action === 'rules' || action === 'help') return rules(room.size,Number(el.dataset.part || 0));
    if (action === 'volume') return volume();
    if (['listen','mic','leaveVoice'].includes(action)) return voice.command(action);
    if (action === 'njSettings') return settings();
    if (action === 'njSave') return act('config',{size:$('#nj-size').valueAsNumber,
      sync:$('#nj-sync').valueAsNumber,action:$('#nj-action').valueAsNumber,
      reaction:$('#nj-reaction').valueAsNumber,voice:$('#nj-voice').checked});
    if (action === 'continue') return act('continue');
    if (action === 'njExpand') expanded = !expanded;
    else if (action === 'njHide') hidden = !hidden;
    else if (action === 'njPanel') {
      panel = !panel;
      if (panel) chat.tab = 'chat';
    } else if (action === 'njIntel') {
      const self = room.self;
      return modal('intel',`<h2>我的情报</h2><p>${self.identity || '身份待确认'} · 荣誉 ${self.score} 分</p>
        <p>${points(self.tokens)}</p>${self.intel.map(text => `<p>${esc(text)}</p>`).join('') || '<p>本轮暂无情报</p>'}`);
    } else if (action === 'njCard') {
      const id = Number(el.dataset.card);
      if (selection.includes(id)) selection = selection.filter(value => value !== id);
      else if (['pick','grave'].includes(room.self.action)) selection = [id];
      else selection.push(id);
    } else if (action === 'njDetail') {
      const c = card(Number(el.dataset.card));
      return modal('detail',`<h2>${c.name}</h2><p>${c.label} · ${c.text}</p>`);
    } else if (action === 'njPick') return send('pick',{card:selection[0]});
    else if (action === 'njLock') return send('lock',{cards:selection});
    else if (action === 'njUndo') {
      selection = [];
      return send('undo',{});
    } else if (action === 'njSeat') {
      peek = 0;
      if (room.queue[room.cursor].card !== 13) target = seat;
      else if (target === seat) { target = second; second = null; }
      else if (second === seat) second = null;
      else if (!target) target = seat;
      else second = seat;
    } else if (action === 'njToken') {
      const n = Number(el.dataset.token);
      if (el.dataset.key === 'peek') peek = n;
      if (el.dataset.key === 'own') own = n;
      if (el.dataset.key === 'other') other = n;
    } else if (action === 'njTarget') {
      const id = room.queue[room.cursor].card;
      return send('target',id === 13 ? {target,second} : id === 16 ? {target,peek} : {target});
    } else if (action === 'njKeep' || action === 'njPlay')
      return send('grave',{card:selection[0],play:action === 'njPlay'});
    else if (action === 'njRespond') return send('respond',{card:Number(el.dataset.card)});
    else if (action === 'njYes' || action === 'njNo') {
      const accept = action === 'njYes';
      return send(room.self.action,accept && room.queue[room.cursor]?.card === 16 ? {accept,own,other} : {accept});
    }
    else return;
    renderRoom();
    if (action === 'njPanel' && !panel) ($('#nj-action') || $('[data-do=njHide]'))?.focus();
  }

  return {
    subtitle:'流派对决', tableClass:'ninja', board, update, offline, click, voiceBar, voice:voice.receive,
    settings:() => btn('njSettings','房间设置','line'),
    description:() => {
      const s = room.settings;
      return `忍者之夜 · ${room.size} 人　选牌 ${s.sync} 秒 · 行动 ${s.action} 秒 · 回应 ${s.reaction} 秒　${s.voice ? '语音已开启' : '文字聊天'}`;
    },
    beforeRender:() => $('.nj-chairs')?.scrollLeft,
    afterRender(left) {
      if (left && $('.nj-chairs')) $('.nj-chairs').scrollLeft = left;
      voice.render();
      countdown();
    },
    submitFailed(error) {
      if (sending && (error.name === 'TimeoutError' || error instanceof TypeError)) return true;
      sending = false;
      renderRoom();
      return false;
    }
  };
}

