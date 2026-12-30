import {$, page, btn, esc, header, modal, say, message} from '../shared/ui.js';

// Catalog metadata is data only. Never use a server-provided URL as a module or image.
export const games = new Map([
  ['avalon', {title:'阿瓦隆', size:7, genre:'身份推理', load:()=>import('../games/avalon/index.js')}],
  ['ninja', {title:'忍者之夜', size:7, genre:'阵营推理', load:()=>import('../games/ninja/index.js'),
    tips:'<p>每轮重新分配身份，选两张牌，入夜后依次行动。</p><p>查探流派，为家族争胜。个人荣誉满 10 分的轮末决胜。</p>',
    timing:'两次选留　·　五段夜间行动', settings:'房主可设置人数、夜间时限和房间语音。'}],
  ['uno', {title:'UNO', size:4, genre:'手牌管理', load:()=>import('../games/uno/index.js')}]
]);
const names = ['松风','白露','小满','青山','暖阳','明月','暮色','星辰','清河','春晓'];
const nickname = () => names[Math.floor(Math.random()*names.length)] + Math.floor(10+Math.random()*90);
const info = game => `${game.minPlayers} 至 ${game.maxPlayers} 人　/　${esc(game.duration)}　/　${game.voice?'支持语音':'文字聊天'}`;
function card(game) {
  const spec = games.get(game.id);
  const data = spec ? 'data-game="'+game.id+'"' : 'disabled';
  return `<article class="box gameCard" data-id="${esc(game.id)}">
    <div class="panorama ${spec?game.id:''}"></div>
    <div class="inset"><h2>${esc(game.title)} <span class="tag">${spec?.genre||'暂未适配'}</span></h2>
    <p class="muted">${info(game)}</p><p>${esc(game.summary)}</p>
    <div class="gameActions">${btn('create','创建房间','gold',data)}${btn('practice','单人试玩','line',data)}${btn('read','看规则','subtle',data)}</div></div></article>`;
}

export function createHub(client, enter) {
  const sizes = new Map();
  let session, catalog, selected, practice, code = '', view, working = false, epoch = 0;
  let name = localStorage.getItem('round-nick') || '';
  let sessionError = false, catalogError = false;
  const submit = label => `<button class="gold full" type="submit" ${session?'':'disabled'}>${label}</button>`;
  const nick = () => `<label for="nick">你的昵称</label><div class="field">
    <input id="nick" autocomplete="nickname" placeholder="输入昵称" value="${esc(name)}">${btn('roll','随机昵称','subtle')}</div>`;
  const input = () => `<input id="code" aria-label="房间码" inputmode="numeric" pattern="[0-9]{6}" required maxlength="6" placeholder="输入 6 位房间码" value="${esc(code)}">`;
  const setupLabel = () => practice ? '开始 '+sizes.get(selected)+' 人试玩' : '创建 '+sizes.get(selected)+' 人房间';

  function render() {
    page.className = 'hall';
    const spec = games.get(selected);
    header(view==='hall'?'游戏大厅':view==='join'?'加入房间':spec.title+'　/　'+(practice?'单人试玩':'创建房间'),name,!spec);
    let content;
    if (view === 'hall') {
      content = `<div class="welcome"><div><h1>今晚，玩点什么？</h1><p>选一款游戏开桌，或用好友发来的房间码入座。</p></div>
        <form id="quick">${input()}${submit('加入房间')}</form></div><div class="catalog" id="catalog"></div>`;
    } else if (view === 'join') {
      content = `<form class="box inset joining" id="join">
        <div class="spread"><h2>加入房间</h2>${btn('home','返回大厅','subtle')}</div>
        <label for="code">房间码</label>${input()}${nick()}${submit('确认入座')}</form>`;
    } else {
      const game = catalog.find(g=>g.id===selected);
      const size = sizes.get(selected), uno = selected === 'uno';
      const options = Array.from({length:game.maxPlayers-game.minPlayers+1},(_,i)=>game.minPlayers+i);
      content = `<div class="setup"><section class="box"><div class="panorama ${selected}"></div><div class="inset">
        <h2>${spec.title} <span class="tag">${uno?'经典 108 张':spec.genre}</span></h2><p class="muted">${info(game)}</p>
        ${spec.tips ?? (uno?'<p>✦　每人 7 张，先出完手牌者胜。</p><p>✦　剩 1 张时记得喊 UNO。</p><p>✦　罚抽不能叠加，可以质疑 +4。</p>':'<p>✦　分辨阵营，组队完成三次任务。</p><p>✦　保护梅林，躲过刺客的指认。</p>')}
        </div></section><form class="box inset" id="setup">
        <div class="spread"><h2>${practice?'设置试玩':'设置好友房'}</h2>${btn('home','返回大厅','subtle')}</div>
        ${nick()}<div class="label">房间人数</div><div class="capacity">${options.map(n=>btn('size',n,'','data-size="'+n+'" aria-pressed="'+(n===size)+'"')).join('')}</div>
        <div class="summary"><b>${spec.timing ?? (uno?'单局速玩　·　每回合 30 秒':'推荐身份　·　每人发言 60 秒')}</b>
        <p>${practice?'其余座位由电脑补齐，开始后直接发牌。':spec.settings ?? (uno?'先出完手牌的人获胜。开局前房主可以调整人数。':'开局前房主可以调整人数、身份、任务顺序和发言时间。')}</p></div>
        ${submit(setupLabel())}</form></div>`;
    }
    page.innerHTML = '<div id="sessionTip" role="status"></div>' + content;
    status();
    if (view==='join') $('#nick').focus();
  }

  function status() {
    const tip = $('#sessionTip');
    if (!tip) return;
    tip.innerHTML = sessionError ? '会话连接失败，暂时无法入座。'+btn('retry','重新连接','line') : '';
    for (const b of page.querySelectorAll('button[type=submit]')) b.disabled = !session || working;
    if ($('#catalog')) $('#catalog').innerHTML = catalog?.length ? catalog.map(card).join('') :
      catalogError||catalog ? '<p>游戏目录暂时不可用。已有房间码仍可加入。 '+btn('reload','重试','line')+'</p>' : '正在加载游戏…';
  }

  async function directory() {
    catalogError = false;
    try { catalog = await client.api('games'); }
    catch { catalogError = true; }
    status();
  }
  function home() {
    ++epoch;
    selected = null;
    working = false;
    view = 'hall';
    history.replaceState({},'', '/');
    render();
  }
  async function start() {
    const id = ++epoch;
    code = location.pathname.split('/')[2] || '';
    view = code ? 'join' : 'hall';
    sessionError = false;
    if (code) page.innerHTML = '<p class="blank">正在核对座位…</p>';
    else render();
    if (!catalog) directory();
    try {
      session = await client.api('session');
      if (id !== epoch) return status();
      if (code && view === 'join') return await launch(true);
      status();
    } catch {
      sessionError = true;
      if (id !== epoch) return status();
      render();
    }
  }

  async function launch(recoverOnly) {
    if (!session || working) return;
    const id = ++epoch;
    const creating = view === 'setup';
    working = true;
    status();
    try {
      let result;
      if (!creating) {
        result = await client.api('recover',{code});
        if (id !== epoch) return;
        if (!result && recoverOnly) {
          view = 'join';
          render();
          return;
        }
      }
      if (!result) {
        name = name.trim() || nickname();
        $('#nick').value = name;
        result = creating ? await client.api('create',{game:selected,name,size:sizes.get(selected),practice}) :
          await client.api('join',{name,code});
      }
      if (id !== epoch) return;
      name = result.players.find(p=>p.seat===result.me).name;
      localStorage.setItem('round-nick',name);
      await enter(result);
    } catch (e) {
      if (id !== epoch) return;
      if (recoverOnly) { view = 'join'; render(); }
      if (creating && (e.name==='TimeoutError'||e instanceof TypeError)) say('未收到房间码，可能已创建。请确认后再建。');
      else if (e.message==='房间已满') say('最后一个座位已被占用，请修改房间码或返回大厅');
      else message(e);
    } finally {
      if (id === epoch) { working = false; status(); }
    }
  }

  return {
    home, start, get session(){return session;},
    input(el) {
      if (el.id==='nick') name = el.value;
      if (el.id==='code') code = el.value = el.value.replace(/\D/g,'');
    },
    submit(form) { launch(form.id==='quick'); },
    async click(a, el) {
      if (working) return;
      if (a==='retry') return start();
      if (a==='reload') return directory();
      if (a==='roll') $('#nick').value = name = nickname();
      if (a==='size') {
        sizes.set(selected,Number(el.dataset.size));
        for (const b of page.querySelectorAll('[data-size]')) b.setAttribute('aria-pressed',String(el===b));
        $('#setup [type=submit]').textContent = setupLabel();
      }
      if (a==='practice'||a==='create') {
        selected = el.dataset.game;
        if (!sizes.has(selected)) sizes.set(selected,games.get(selected).size);
        view = 'setup';
        practice = a==='practice';
        render();
      }
      if (a==='rules'||a==='read'||a==='help') {
        const game = el.dataset.game || popup.dataset.game || selected;
        if (!game) return modal('help','<h2>如何加入</h2><p>输入好友发来的六位数字，或打开邀请链接。已有座位会自动恢复。首次入座请填写昵称，等全员在线并准备后由房主开始。</p>');
        const id = epoch;
        const module = await games.get(game).load();
        if (epoch!==id) return;
        if (a==='help') module.help();
        else module.rules(sizes.get(game)||games.get(game).size,Number(el.dataset.part)||0);
        popup.dataset.game = game;
      }
    }
  };
}
