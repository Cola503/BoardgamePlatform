import {$,btn,avatar,esc,modal,conceal,popup,say} from '../../shared/ui.js';
import {colorName,face,name,handView,colorOptions} from './cards.js';
import {rules} from './rules.js';
export {rules};

export function mount({act,renderRoom,client,chat,signal}) {
  let r, selected, color, callUno, offset = 0, announced = false, expired = false;
  let expanded = false;
  const player = seat => r.players.find(p=>p.seat===seat);
  const who = seat => seat===r.me ? '你' : esc(player(seat)?.name || '牌桌');
  const allowed = type => r.self?.allowed.includes(type);
  const chosen = () => r.self?.hand.find(c=>c.id===selected);
  const left = () => Math.max(0, Math.ceil((r.deadlineAt-Date.now()-offset)/1000));
  const active = () => r?.deadlineAt && left()>0 && client.online;

  function reset() {
    selected = color = null;
    callUno = announced = expired = false;
    if (popup.dataset.kind==='color') conceal();
  }
  function update(next) {
    if (r?.gameId!==next.gameId) expanded = false;
    if (r?.stage!==next.stage || r?.gameId!==next.gameId) reset();
    r = next;
    offset = r.now-Date.now();
  }
  function clock() {
    if (!client.online || !r?.deadlineAt) return;
    const seconds = left();
    for (const timer of document.querySelectorAll('.seconds')) {
      timer.textContent = '还剩 '+seconds+' 秒';
      timer.classList.toggle('urgent',seconds<=5);
    }
    if (!announced && seconds<=5 && r.self?.allowed.length && $('#deadlineAlert')) {
      $('#deadlineAlert').textContent = '还剩 '+seconds+' 秒';
      announced = true;
    }
    if (!seconds && !expired) {
      reset();
      expired = true;
      for (const el of document.querySelectorAll('.decision button,.decision input')) el.disabled=true;
    }
  }
  const timer = setInterval(clock,250);
  signal.addEventListener('abort',()=>{clearInterval(timer);reset();r=null;});
  document.addEventListener('visibilitychange',()=>{
    if (document.hidden) reset();
    if (r && client.online && r.phase!=='lobby') renderRoom();
  },{signal});

  function opponents() {
    const others = r.players.filter(p=>p.seat!==r.me);
    return `<div class="opponents seats${others.length}" aria-label="其他玩家">${others.map(p=>
      `<div data-opponent="${p.seat}" class="opponent ${p.seat===r.decisionSeat?'acting':''}">
      ${avatar(p)}<div><b>${esc(p.name)}</b><small>${r.handCounts[p.seat]} 张${p.bot?' · 电脑':p.online?'':' · 离线'}</small></div></div>`).join('')}</div>`;
  }

  function center() {
    const responding = r.phase==='respond4';
    return `<div class="felt">
      <div class="direction">${r.direction===1?'顺时针 →':'← 逆时针'}　${r.dealer} 号发牌</div>
      ${opponents()}
      <div class="piles">
        ${responding?'':`<div><span class="face back"><img src="/mark.svg" alt=""></span>摸牌堆 · ${r.drawCount}</div>`}
        <div>${face(r.top)}<strong>${responding?who(r.pending.actor)+'指定了':'当前颜色 · '}${colorName(r.activeColor)}</strong></div>
      </div>
      ${responding?'<p class="muted">出牌前的颜色为'+colorName(r.pending.before)+'</p>':''}
    </div>`;
  }

  function turnText() {
    const actor = who(r.decisionSeat);
    switch (r.phase) {
      case 'openingColor': return actor+'选择首翻颜色';
      case 'turn': return r.me===r.turn?'轮到你了':'轮到'+actor+'出牌';
      case 'afterDraw': return r.me===r.turn?'出新牌或保留':'等待'+actor+'决定';
      case 'unoWindow': return actor+'漏喊了 UNO';
      case 'respond4': return r.me===r.decisionSeat?'接受还是质疑？':'等待'+actor+'回应';
      case 'redealPending': return '本局流局，稍后换庄重发';
    }
  }

  function decision() {
    const heading = `<div class="spread"><h2 role="status">${turnText()}</h2><strong class="seconds"></strong></div><span id="deadlineAlert" class="srOnly" role="status"></span>`;
    if (r.phase==='redealPending') return heading+'<p>'+esc(r.reason)+'</p>';
    if (!r.self || document.hidden) return heading+'<p>手牌已收起</p>';
    if (allowed('accept4')) {
      const actor = who(r.pending.actor);
      return `${heading}<p>若${actor}当时有${colorName(r.pending.before)}牌，质疑成功，${actor}摸 4 张，你接着出牌。</p>
        <p>质疑失败，你摸 6 张并跳过本回合。超时默认接受。</p>
        <div class="reply">${btn('accept4','接受并摸 4 张，跳过本回合','gold')}${btn('challenge4','质疑 +4','line')}</div>`;
    }
    const card = chosen();
    const playing = allowed('play') || allowed('draw');
    const hint = card ? '已选'+name(card) : allowed('pass')?'仅可打出刚摸到的牌':playing?'选择一张牌，或主动摸牌':'';
    let actions = '';
    if (playing) {
      const allowCall = r.self.hand.length===2 && allowed('play');
      actions = (allowCall?`<label class="call"><input id="callUno" type="checkbox" ${callUno?'checked':''}> 同时喊 UNO</label>`:'') +
        (allowed('draw')?btn('draw','摸 1 张','line'):btn('pass','保留并过牌','line')) +
        btn('play',card ? card.color?'打出'+name(card):'选择颜色':'请选择手牌','gold',card?'':'disabled');
    } else if (allowed('chooseColor')) actions=btn('chooseColor','选择颜色','gold');
    else if (allowed('declare')) actions=btn('declare','补喊 UNO','gold');
    else if (allowed('catch')) actions=btn('catch','抓漏喊 · 对方摸 2 张','gold');
    return `${heading}<div class="playRow"><div class="myHand">
      <div class="handStatus">${r.self.hand.length} 张手牌　${hint}</div>
      <div id="hand" aria-label="我的手牌">${handView(r.self,selected)}</div></div>
      ${actions?'<div class="controls">'+actions+'</div>':''}</div>`;
  }

  function result() {
    const winner = player(r.winnerSeat), penalty = r.lastPenalty;
    const reason = winner ? (penalty?who(penalty.seat)+'已摸 '+penalty.count+' 张，':'')+'本局结束。' : esc(r.reason);
    const admin = r.host===r.me;
    return `<div class="setup"><section class="box"><div class="panorama uno"></div><div class="inset">
      <strong class="mint">${winner?'本局赢家':'连续两次流局'}</strong>
      <h1>${winner?esc(winner.name):'本局中止'}</h1><div class="lastPlay">${face(r.top)}<div>
      <b>${winner?'最后一张是':'当前牌顶为'}${name(r.top)}</b><p>${reason}</p></div></div></div></section>
      <section class="box inset"><div class="spread"><h2>本局结果</h2>单局速玩</div>
      <table><thead><tr><th>玩家</th><th>剩余手牌</th><th>最后一手</th></tr></thead><tbody>
      ${r.players.map(p=>`<tr class="${p===winner?'goldInk':''}"><td>${esc(p.name)}${p.seat===r.me?' · 你':p.bot?' · 电脑':''}</td>
      <td>${r.handCounts[p.seat]} 张</td><td>${p===winner?'出完手牌，获胜':penalty?.seat===p.seat?'摸 '+penalty.count+' 张':'未行动'}</td></tr>`).join('')}</tbody></table>
      <p class="muted">${!admin?'等待房主再开。':r.practice?'再来一局会直接重新发牌。':'再来一局会回到等候室，大家准备好后再开局。'}</p>
      <div class="reply">${btn('home','返回大厅','line')}${admin?btn('rematch','再来一局','gold'):''}</div></section></div>`;
  }

  function board() {
    const log = [...r.history].reverse().map(e=>`<p class="talk"><b>${e.seat?who(e.seat):'牌桌'}</b>${esc(e.text)}</p>`).join('');
    const finished = ['end','aborted'].includes(r.phase);
    return `<div class="${finished?'result':'match'}">
      ${finished?result():`<section class="gameTable">${center()}<div class="decision">${decision()}</div></section>`}
      <aside class="panel ${expanded?'expanded':''}">${chat.render(r,log,'牌局记录')}<p class="muted modeLine">经典 108 张 · 罚抽不可叠加</p></aside>
      </div>`;
  }

  function selectColor() {
    color = null;
    const opening = allowed('chooseColor');
    const risk = chosen()?.kind==='wild4' && r.self.risky4;
    modal('color',`<h2>选择接下来的颜色</h2><p class="seconds"></p>
      <p>${risk?'你有原色牌。质疑成功将由你摸四张。':opening?'选色后仍由你出牌。':'万能牌可以保留当前颜色。'}</p>
      <div class="colorOptions">${colorOptions()}</div>
      ${btn('confirmColor','请先选色','gold full','disabled')}${btn('close','取消','subtle full')}`);
    clock();
  }

  function click(a,el) {
    if (a==='rules') return rules();
    if (a==='settings') {
      modal('settings',`<h2>修改设置</h2><label for="capacity">房间人数</label><select id="capacity">
        ${Array.from({length:9},(_,i)=>`<option value="${i+2}" ${r.size===i+2?'selected':''}>${i+2} 人</option>`).join('')}</select>
        <p>缩小房间前请先清空上限外的座位。修改后所有真人需重新准备。</p>
        <div class="warn" role="alert"></div>${btn('resize','保存并重新准备','gold full')}`);
      return;
    }
    if (a==='resize') return act('config',{size:Number($('#capacity').value)});
    if (!active() || client.busy) return;
    if (a==='card') {
      const card = r.self.hand[Number(el.dataset.index)];
      if (!r.self.playableIds.includes(card.id)) {
        return say(allowed('pass')?'只能打刚摸到的牌':allowed('draw')?'请匹配颜色、数字或功能符号，也可以摸 1 张':'当前不能出牌');
      }
      selected = selected===card.id ? null : card.id;
      renderRoom();
      if (selected) $('[aria-pressed=true].playingCard')?.scrollIntoView({block:'nearest',inline:'nearest'});
    } else if (a==='play' && chosen()) {
      if (chosen().color===null) return selectColor();
      act('play',{cardId:selected,callUno});
    } else if (a==='chooseColor') selectColor();
    else if (a==='color') {
      color = el.dataset.color;
      for (const b of popup.querySelectorAll('[data-color]')) b.setAttribute('aria-pressed',String(b===el));
      const confirm = $('[data-do=confirmColor]');
      confirm.textContent = (allowed('chooseColor')?'指定':'打出并指定')+colorName(color);
      confirm.disabled = false;
    } else if (a==='confirmColor' && color) {
      if (allowed('chooseColor')) act('chooseColor',{color});
      else if (chosen()) act('play',{cardId:selected,callUno,color});
    } else if (['draw','pass','declare','catch','accept4','challenge4'].includes(a)) act(a);
  }

  document.addEventListener('change',e=>{if(e.target.id==='callUno') callUno=e.target.checked;},{signal});
  return {
    description:()=>`单局速玩　/　${r.size} 人　/　经典 108 张　/　不可叠加`,
    settings:()=>btn('settings','修改设置','line'),
    board,click,update,offline:reset,
    togglePanel(tab){ expanded = !expanded || tab!==chat.tab; },
    beforeRender(){
      return {scroll:$('#hand')?.scrollLeft,focus:document.activeElement?.dataset.index,stage:$('#hand')?.dataset.stage};
    },
    afterRender(saved){
      clock();
      if (matchMedia('(max-width:1023px)').matches) {
        for (const button of document.querySelectorAll('.match aside .tabs button')) {
          button.setAttribute('aria-expanded',String(expanded && button.dataset.do===chat.tab));
        }
      }
      const hand = $('#hand');
      if (hand) {
        hand.dataset.stage = r.stage;
        if (hand.scrollWidth>hand.clientWidth) $('.handStatus').insertAdjacentText('beforeend','　可横向滚动');
        if (saved.stage===r.stage) {
          hand.scrollLeft=saved.scroll||0;
          if (saved.focus!=null) hand.children[Number(saved.focus)]?.focus({preventScroll:true});
        } else if (r.self.drawnId) hand.scrollLeft=hand.scrollWidth;
      }
      const actor = $('.opponent.acting');
      if (actor && actor.parentNode.scrollWidth>actor.parentNode.clientWidth)
        actor.parentNode.scrollLeft=actor.offsetLeft-actor.parentNode.offsetLeft;
    }
  };
}
