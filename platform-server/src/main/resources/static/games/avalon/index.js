import {icon as i} from '../../art.js';
import {$,btn,esc,popup,say,message,modal,conceal} from '../../shared/ui.js';
import {comparison,guidePage} from '../../guide.js';
import {roles,options,recommended,deck,sizes,threshold,reasons,cardArt} from '../../rules.js';
import {privateNotes,record,ballotCards,castText,strikeBubble} from '../../table.js';
import {createEffects} from '../../effects.js';
import {createVoice} from '../../voice.js';

export function rules(size,part=0) {
  modal('reference',guidePage(size,part));
}

export function help(){
  modal('rules',`<h2>开始游戏</h2>
  <ol><li>点击「单人试玩」让电脑自动补齐，或「创建房间」邀请朋友。局域网联机请用 Play-LAN.cmd 启动。</li>
  <li>准备时会加入收听。轮到自己时点「开麦发言」授权麦克风。「音量设置」里可调整自己和其他人的音量，也可开启轮到自己时自动开麦。换阶段、切到后台或断线会自动关麦。局域网手机开麦请使用受信任的 HTTPS 地址。</li>
  <li>房主开局前设置每人发言时长，默认 60 秒，可按 30 秒增减。每次从队长起按座号轮流开麦，时间到或点「发言完毕」就换人。每个座位都有一次发言机会，电脑会播放简短语音。全部发言结束后队长组队，提交后全员表决。</li>
  <li>房主可调整人数和身份，或添加电脑。全员准备后开局，首任队长随机产生。</li>
  <li>认牌后，可随时点顶部「我的身份牌」或弹窗里的「查看我的身份牌」回看，收起后继续当前操作。请勿展示牌面。离开页面时会自动收起。</li>
  <li>名牌旁的问号表示身份未知，点击可以记录猜测。只有自己看得到，本局结束自动清除。</li>
  <li>队长点击座位组队。选中表决牌后点击确认投票。刺客点带准星的座位，再点气泡中的确认刺杀。提交后不可更改。点顶部已结束的任务可以复盘。</li>
  <li>请保留浏览器和房间链接。多人局某个阶段等待三分钟后可以发起中止表决，全体真人过半同意后中止。</li></ol>${btn('rules','查看规则','line full')}`);
}

export function mount({client, act, renderRoom, chat, signal}) {
  const api = client.api, myCard = $('#myCard');
  let r = null, online = false, peek = 0;
  let draft=[],selectedQuest=1,choice=null,serverOffset=0,config=null,configSize=0;
  let cardRequest=0,ballot='',target=0,guessSeat=0;
  const notes=privateNotes(sessionStorage),picker=$('#guessPicker'),effects=createEffects();
  const voice=createVoice({signal,get:()=>online?r:null,notify:say,api,now:()=>Date.now()+serverOffset});
  const seats=t=>t.map(s=>s+' 号').join('、');
  const isHost=()=>r.me===r.host;
  function showSound(){
    const el=$('#sound');
    el.innerHTML=i(effects.enabled?'sound':'mute',22);
    el.setAttribute('aria-pressed',String(effects.enabled));
    el.title=effects.enabled?'关闭游戏音效':'开启游戏音效';
  }
  $('#sound').hidden = false;
  showSound();
  const listen=(target,event,fn,opts={})=>target.addEventListener(event,fn,{...opts,signal});
  listen(document,'click',effects.unlock,{capture:true});
  listen(document,'keydown',effects.unlock,{capture:true});
  function update(state) {
    online=client.online;
    serverOffset=state.now-Date.now();
    if(r?.gameId!==state.gameId||r?.code!==state.code||r?.me!==state.me)closeCard();
    const advance=r?.stage!==state.stage;
    effects.change(r,state);
    notes.sync(state);
    if(advance){
      if(r)voice.changeStage();
      ballot='';target=0;
      if(r?.gameId!==state.gameId||['assassin','end','aborted','lobby'].includes(state.phase))closeGuess();
      if(state.floor)chat.tab='log';
      if(state.phase==='reveal'){
        // Fetch both public sheets regardless of the assigned card.
        for(const side of ['blue','red'])new Image().src='/cards-'+side+'.png';
      }
      draft=[];selectedQuest=state.quest;
      if(popup.dataset.kind&&(!['reference','rules'].includes(popup.dataset.kind)||state.floor?.seat===state.me||state.phase==='assassin'))conceal();
      if(state.phase==='assassin'){chat.tab='chat';chat.draft=''}
      if(state.floor)chat.draft='';
      if(state.phase==='reveal'||state.phase==='end')chat.tab='log';
      if((state.floor||state.phase==='propose')&&r?.phase==='inspect'&&r.holder===state.me){
        if(myCard.hidden)say('查验完成，请打开「我的身份牌」查看结果');
        else showCard();
      }
      if(state.phase==='mission'&&r?.phase==='vote'&&!chat.draft)chat.tab='log';
      if(state.phase==='lobby'&&r?.phase!=='lobby'){chat.tab='chat';chat.draft='';chat.readId=null}
    }
    if(!state.canAct){target=0;ballot=''}
    if(state.reminded&&!r?.reminded)say('请尚未操作的玩家查看当前阶段');
    r=state;
  }

  function click(a,el,s) {
    if(a==='guess')return openGuess(s);
    if(a==='closeGuess')return closeGuess(true);
    if(a==='mark'&&guessSeat){
      const n=guessSeat;
      notes.set(r,n,el.dataset.id);closeGuess();
      const b=guessButton(n);
      if(b){b.outerHTML=notes.button(n);guessButton(n).focus({preventScroll:true})}
      return;
    }
    if(a==='closeCard'){closeCard();return}
    if(a==='sound'){
      effects.toggle();showSound();
      say(effects.enabled?'音效已开启':'音效已关闭');
    }
    if(a==='rules'||a==='read')rules(r.size,Number(el.dataset.part)||0);
    if(a==='help')help();
    if(['listen','mic','leaveVoice'].includes(a))voice.command(a);
    if(a==='volume')volumeForm();
    if(a==='resetVolume'){
      for(const el of popup.querySelectorAll('[data-level]')){el.value='100';adjustVolume(el)}
    }
    if(a==='adjustTime')adjustTime(Number(el.dataset.step));
    roomClick(a,el,s);
  }
  listen(document,'input',e=>{
    if(e.target.matches('[data-level]')&&online)adjustVolume(e.target);
  });
  listen(document,'change',e=>{
    if(e.target.id==='autoMic')voice.setAuto(e.target.checked);
    if(e.target.id==='configSize'){configSize=Number(e.target.value);config=recommended(configSize);configForm()}
  });
  listen(document,'submit',e=>{ if(e.target.id==='speechForm')saveSpeech(); });

  const guessButton=n=>$('[data-do="guess"][data-seat="'+n+'"]');
  function closeGuess(focus=false){
    const el=guessButton(guessSeat);
    if(el){
      el.setAttribute('aria-expanded','false');
      if(focus)el.focus({preventScroll:true});
    }
    guessSeat=0;picker.hidden=true;picker.replaceChildren();
  }
  function placeGuess(){
    if(!guessSeat)return;
    const el=guessButton(guessSeat);
    if(!el)return closeGuess();
    el.setAttribute('aria-expanded','true');
    const a=el.getBoundingClientRect(),w=picker.offsetWidth,h=picker.offsetHeight;
    if(a.bottom<0||a.top>innerHeight)return closeGuess();
    picker.style.left=Math.max(8,Math.min(innerWidth-w-8,a.left+a.width/2-w/2))+'px';
    const y=a.bottom+h+12<innerHeight?a.bottom+6:a.top-h-6;
    picker.style.top=Math.max(8,Math.min(innerHeight-h-8,y))+'px';
  }
  function openGuess(s){
    if(!r||!inGame()||s===r.me||guessSeat===s)return closeGuess(true);
    closeGuess();guessSeat=s;
    picker.innerHTML=notes.menu(r,s);picker.hidden=false;placeGuess();
    picker.querySelector('[aria-pressed=true],.roleList button')?.focus({preventScroll:true});
  }
  listen(document,'pointerdown',e=>{
    if(guessSeat&&!picker.contains(e.target)&&!e.target.closest('[data-do=guess]'))closeGuess();
  });
  listen(document,'focusin',e=>{
    if(guessSeat&&!picker.contains(e.target)&&!e.target.closest('[data-do=guess]'))closeGuess();
  });
  listen(document,'keydown',e=>{
    if(e.key!=='Escape')return;
    if(guessSeat){e.preventDefault();closeGuess(true)}
    else if(!myCard.hidden){
      e.preventDefault();
      if(popup.open)conceal();
      else closeCard();
    }
  });
  listen(window,'resize',placeGuess);
  listen(window,'scroll',placeGuess,{passive:true});
  function hideSecrets(){
    closeGuess();
    if(ballot||target){ballot='';target=0;if(r)renderRoom()}
    peek++;
    if(['action','decision'].includes(popup.dataset.kind))conceal();
    closeCard();
  }
  listen(document,'visibilitychange',()=>{if(document.hidden)hideSecrets()});
  listen(window,'blur',hideSecrets);
  const inGame=()=>!['lobby','end','aborted'].includes(r.phase);
  const person=s=>s+' 号 · '+esc(r.players.find(p=>p.seat===s)?.name||'');
  const resultWord=t=>t.success?'成功':'失败';
  const paint=side=>side==='红'?'redInk':'blueInk';
  const toggleList={percival:'派西维尔',morgana:'莫甘娜',mordred:'莫德雷德',oberon:'奥伯伦',lady:'湖中仙女',free:'自由任务顺序'};
  function mix(n,configuration){
    const cards=deck(n,configuration);
    return ['蓝','红'].map(side=>{
      const parts=cards.filter(k=>roles[k][1]===side);
      const names=[...new Set(parts)].map(k=>{
        const count=parts.filter(x=>x===k).length;
        return (k==='loyal'?'忠臣':roles[k][0])+(count>1?' × '+count:'');
      });
      return `<div class="composition"><b class="${paint(side)}">${side}方 ${parts.length}</b><span>${names.join(' · ')}</span></div>`;
    }).join('');
  }
  function configForm(){
    modal('deck',`<h2>本局配置</h2>
      <label for="configSize">座位数</label><select id="configSize">${Object.keys(sizes).map(s=>`<option value="${s}" ${Number(s)===configSize?'selected':''}>${s} 人</option>`).join('')}</select>
      <div class="label">特殊身份 · 梅林与刺客固定在场</div>
      <div class="pick">${options.map(k=>`<label><input type="checkbox" name="setting" value="${k}" ${config[k]?'checked':''}> ${toggleList[k]}</label>`).join('')}</div>
      <div id="preview"></div><div class="warn" role="alert"></div>
      <div class="row actions">${btn('default','推荐配置','line')}${btn('saveDeck','保存并重新准备','gold')}</div>`);
    refreshConfig();
  }
  function refreshConfig(){
    try{
      $('#preview').innerHTML=mix(configSize,config);
      $('.warn').textContent='';$('[data-do=saveDeck]').disabled=false;
    }catch(e){
      $('#preview').innerHTML='';$('.warn').textContent=e.message;$('[data-do=saveDeck]').disabled=true;
    }
  }
  listen(document,'change',e=>{
    if(e.target.name==='setting'){config[e.target.value]=e.target.checked;refreshConfig()}
  });
  function roster(){
    const striking=r.phase==='assassin'&&r.canAct;
    const voting=r.phase==='vote'&&r.canAct;
    const center=voting?ballotCards(ballot):striking?strikeBubble(target,person(target)):'';
    const choosing=r.phase==='propose'&&r.canAct;
    const waiting=r.phase==='lobby';
    const final=r.phase==='end';
    const selected=final||r.phase==='assassin'?[]:choosing?draft:r.team;
    const good=r.results.filter(t=>t.success).length;
    const score=inGame()&&r.results.length?`<div class="score"><span class="blueInk">成功 <b>${good}</b></span><span class="redInk"><b>${r.results.length-good}</b> 失败</span></div>`:'';
    return `<div class="seats ${inGame()?'ring':''} ${center?'withCenter':''}">${center}${score}${Array.from({length:r.size},(_,j)=>{
      const p=r.players.find(x=>x.seat===j+1);
      if(!p)return btn('invite',i('plus')+' 邀请入座','seat empty');
      const mine=p.seat===r.me,isSelected=selected.includes(p.seat),leader=!final&&p.seat===r.leader;
      const eligible=striking&&r.targets.includes(p.seat);
      const action=eligible?`data-do="aim" data-seat="${p.seat}" aria-pressed="${target===p.seat}" aria-label="选择刺杀目标 ${p.seat} 号 · ${esc(p.name)}"`:
        choosing?`data-do="seat" data-seat="${p.seat}" aria-pressed="${isSelected}"`:mine&&r.gameId?'data-do="role" aria-label="查看我的身份牌"':'disabled';
      const position=r.floor?.queue.indexOf(p.seat);
      const speechStatus=r.floor?(position<r.floor.index?'已发言':position===r.floor.index?'发言中':'待发言'):'';
      const label=final?roles[p.role][0]:!p.online?'离线':waiting?p.ready?'已准备':'等待中':speechStatus||(isSelected?'入队':'');
      const angle=2*Math.PI*j/r.size;
      return `<div data-chair="${p.seat}" style="--sx:${50+38.5*Math.sin(angle)}%;--sy:${50-40*Math.cos(angle)}%" class="seat ${eligible?'eligible':''} ${target===p.seat?'aimed':''} ${isSelected?'selected':''} ${mine?'mine':''} ${leader?'leader':''} ${r.floor?.seat===p.seat?'hasFloor':''}">
       <button ${action} title="${leader?'队长 · ':''}${esc(p.name)}">${leader?`<span class="leaderBadge">${i('crown',17)}队长</span>`:''}<b>${p.seat}${eligible?i('aim',14):''}</b>
       <span><strong>${esc(p.name)}${mine?'（我）':''}</strong>
       <small class="${p.online?'':'off'}">${p.bot?i('bot',13):''}${waiting&&p.seat===r.host?'房主':''}${r.holder===p.seat&&!final?`<span class="lady" title="湖中仙女" aria-label="湖中仙女">${i('moon',12)}<span>仙女</span></span>`:''}<em class="${final?paint(roles[p.role][1]):''}">${label}</em></small></span>
       ${!final&&isSelected?i('check',15):''}</button>
       ${inGame()&&!mine?notes.button(p.seat):''}
       ${isHost()&&waiting&&!mine?btn('kick',i('close',15),'icon',`aria-label="移除${p.seat}号" data-seat="${p.seat}"`):''}</div>`;
    }).join('')}</div>`;
  }
  function progress(){
    const picking=r.canAct&&r.phase==='propose';
    const focus=picking?selectedQuest:r.quest;
    return `<div class="quests">${sizes[r.size].map((n,j)=>{
      const q=j+1,t=r.results.find(x=>x.quest===q);
      const enabled=picking&&r.choices.includes(q)&&r.config.free;
      const star=threshold(r.size,q)>1?'＊':'';
      const cls=t?t.success?'won':'lost':q===focus?'current':enabled?'pickable':'';
      return `<button class="quest ${cls}" ${enabled||t?'data-do="quest"':'disabled'} data-quest="${q}"><small>任务 ${q}${star}</small><strong>${t?(t.success?i('check',16):i('close',16))+resultWord(t):n+' 人'}</strong></button>`;
    }).join('')}</div>`;
  }
  function headline(){
    const {phase,canAct,denied,leader,team}=r;
    const own=phase==='propose'&&canAct;
    const q=own?selectedQuest:r.quest,n=sizes[r.size][q-1];
    const clue=threshold(r.size,q)>1?' · 两张失败牌才失败':'';
    const player=person(leader);
    const pace=r.botDeadline?'<span id="pace"></span>':'';
    if(phase==='reveal')return [canAct?'确认你的身份':'等待全员确认',`已确认 ${r.count}/${r.size} · 请勿向其他人展示牌面`,btn('role',i('card')+(canAct?'翻开身份牌':'查看身份'),'gold')];
    if(phase==='propose')return [canAct?'你是队长，请选 '+n+' 人':'等待 '+player+' 组队',
      `任务 ${q} · 第 ${denied+1} 次提案${clue}${own&&r.config.free&&r.choices.length>1?' · 可点上方任务切换':''}`,
      canAct?btn('propose',`提交队伍　${draft.length}/${n}`,'gold',draft.length===n?'':'disabled'):''];
    if(phase==='discuss'&&r.floor){
      const f=r.floor,mine=f.seat===r.me;
      return [mine?'轮到你发言':person(f.seat)+' 发言中',
        team.length?leader+' 号提名　'+seats(team):`第 ${r.results.length+1} 轮 · 全员发言 · 队长 ${leader} 号先发言`,
        mine?'<span id="turnMic"></span>'+btn('passMic','发言完毕','gold'):''];
    }
    if(phase==='discuss')return ['讨论本次提案',`${leader} 号提名　${seats(team)}${clue}${pace}`,
      canAct?btn('callVote','开始全员表决','gold'):'等待队长开始表决'];
    if(phase==='vote')return [canAct?'同意这支队伍吗？':'已投票，等待揭晓',
      `${seats(team)} · 已收 ${r.count}/${r.size} 票`,
      ''];
    if(phase==='mission')return [canAct?'请秘密执行任务':r.submitted?'任务牌已提交':'等待队员执行任务',
      `${seats(team)} · 已收 ${r.count}/${team.length} 票${clue}`,canAct?btn('mission',i('card')+' 选择任务牌','gold'):''];
    if(phase==='inspect')return ['湖中仙女查验',`由 ${person(r.holder)} 查验一人的阵营，结果仅持有者可见`,canAct?btn('inspect','选择查验对象','gold'):''];
    if(phase==='assassin')return [canAct?'你是刺客，请指认梅林':'刺杀梅林','蓝方完成三次任务 · 红方公开讨论，蓝方禁言'+pace,
      canAct?'':'等待刺客作出最终指认'];
    if(phase==='aborted')return ['本局已中止','不计胜负，身份保持保密。',isHost()?btn('rematch','返回等候室','gold'):btn('home','返回首页','line')];
    const o=r.outcome,merlin=r.players.find(x=>x.role==='merlin');
    return [`<span class="${paint(o.winner)}">${o.winner}方获胜</span>`,reasons[o.reason]+(o.target?' · 指认 '+o.target+' 号，梅林是 '+merlin.seat+' 号':''),
      isHost()?btn('rematch','再来一局','gold'):'等待房主再开'];
  }
  function board(){
    const [title,note,buttons]=headline();
    const last=r.history[0],t=r.results.at(-1);
    const recent=last&&inGame()?`第 ${last.round} 次表决　${last.yes}∶${last.no} ${last.pass?'通过':'否决'}`:'';
    const warn=r.denied===4&&inGame();
    return `${r.phase==='aborted'?'':progress()}
      <div class="prompt"><h2>${title}</h2><p>${note}</p>
       ${warn?'<b class="redInk">再否决一次，红方将立即获胜</b>':''}
      </div>
      ${r.floor?turnPanel():''}
      ${r.floor?'<div class="row actions turnActions">'+buttons+'</div>':''}
      ${roster()}${!r.floor?'<div class="row actions">'+buttons+'</div>':''}
      ${t&&inGame()?`<div class="latest ${t.success?'blueInk':'redInk'}">任务 ${t.quest} ${resultWord(t)}</div>`:''}
      <p class="last">${recent}${inGame()?'　连续否决 '+r.denied+'/5':''}</p>
      <div id="support"></div>`;
  }
  function logs(){
    const entries=r.history.map((h,j)=>record(r,h,r.history[j+1]?.step===h.step)).join('');
    return entries||`<div class="blank">${i('log',28)}<p>全员表决后在这里查看票型</p><small>任务只公布成败</small></div>`;
  }
  function boardView(){
    return `<div class="toolbar inPlay"><div class="row">
      <span class="status">${r.practice?'单人试玩':'已连接'}</span></div>
      <div class="row">${btn('role',i('card')+' 我的身份牌','line identityButton','aria-controls="myCard"')}
      ${btn('home',r.practice?'退出试玩':'返回大厅','subtle')}</div></div>
      ${voiceBar()}<section class="panel table">${board()}</section><aside class="panel">${chat.render(r,logs())}</aside>`;
  }
  function voiceBar(){
    return r.practice&&!r.floor?'':'<section id="voiceBar" class="panel voiceBar" aria-label="房间语音">连接中…</section>';
  }
  function countdown(){
    if(!myCard.hidden&&$('#cardTurn')){
      const status=r?.floor?(r.me===r.floor.seat?'轮到你发言':r.floor.seat+' 号发言中')+' · 剩余 '+Math.max(0,Math.ceil((r.floor.until-Date.now()-serverOffset)/1000))+' 秒':'';
      if($('#cardTurn').textContent!==status)$('#cardTurn').textContent=status;
    }
    if(!r||!inGame())return;
    const now=Date.now()+serverOffset;
    if(r.floor&&$('#speechTime')){
      const f=r.floor,left=Math.max(0,f.until-now),s=Math.ceil(left/1000);
      $('#speechTime').textContent=String(Math.floor(s/60)).padStart(2,'0')+'∶'+String(s%60).padStart(2,'0');
      $('.clockBar').style.width=Math.min(100,left/(f.duration*10))+'%';
      $('.turnPanel').classList.toggle('urgent',s<=5);
      if(online)effects.time(r,s);
      if(!left&&r.canTransmit){r.canTransmit=false;voice.mute()}
      if(!left)for(const el of document.querySelectorAll('.turnActions button'))el.disabled=true;
    }
    if($('#pace'))$('#pace').textContent=' · 电脑约 '+Math.max(0,Math.ceil((r.botDeadline-now)/1000))+' 秒后行动';
    const box=$('#support');
    if(!box||r.practice)return;
    const elapsed=now-r.since;
    const poll=r.abort&&r.abort.until>now?r.abort:null;
    const support=(elapsed>=60000&&!r.reminded?btn('remind','提醒全员','subtle'):'')+
      (elapsed>=180000?btn('abort',poll?'中止表决 · 已同意 '+poll.count+' 人':'发起中止表决','subtle',poll?.agreed?'disabled':''):'');
    if(box.innerHTML!==support)box.innerHTML=support;
  }
  function syncCardButton(){
    const button=$('.identityButton');
    if(!button)return;
    button.setAttribute('aria-expanded',String(!myCard.hidden));
    button.title=myCard.hidden?'查看我的身份牌':'收起身份牌';
  }
  function closeCard(){
    cardRequest++;
    if(myCard.hidden)return;
    const returnFocus=myCard.contains(document.activeElement);
    myCard.hidden=true;
    myCard.replaceChildren();
    syncCardButton();
    if(popup.open){
      popup.close();
      popup.showModal();
    }else if(returnFocus)$('.identityButton')?.focus({preventScroll:true});
  }
  // Keep the private panel outside the frequently redrawn table. A pending
  // decision moves into the page while the card is visible, retaining its state.
  async function showCard(){
    if(!r?.gameId||!online)return say('正在重连，请稍后再试');
    const id=++cardRequest,{gameId,code}=r;
    try{
      const d=await api('identity',{code,gameId});
      if(id!==cardRequest||document.hidden||!online||r?.gameId!==gameId)return;
      const [name,side,rule]=roles[d.role];
      const head=d.role==='percival'?'梅林候选':d.role==='merlin'?'你看到的红方':'红方同伴';
      myCard.innerHTML=`<div class="privateHead">${i('lock',15)}仅自己可见
        ${btn('closeCard',i('close',18),'icon','aria-label="关闭身份牌"')}</div>
        <div class="secret">
        ${cardArt(d.role)}
        <div class="cardInfo">
        <h2 class="${paint(side)}">${r.me} 号 · ${name} · ${side}方</h2>
        <div id="cardTurn"></div>
        <p>${rule}</p>
        ${d.hints.length?`<div class="summary">${head}　<b>${seats(d.hints)}</b></div>`:''}
        ${d.notes.map(n=>`<div class="summary">仙女查验　${person(n.seat)}　<b class="${paint(n.side)}">${n.side}方</b></div>`).join('')}
        ${r.phase==='reveal'&&r.canAct?btn('confirm','收起并确认','gold full'):btn('closeCard','收起身份牌','line full')}</div></div>`;
      if(myCard.hidden){
        myCard.hidden=false;
        if(popup.open){popup.close();popup.show()}
        effects.play('flip');syncCardButton();
        if(matchMedia('(max-width: 679px)').matches)myCard.scrollIntoView({block:'start'});
      }
      myCard.scrollTop=0;countdown();
    }catch(e){if(id===cardRequest)message(e)}
  }
  async function missionCard(){
    if(!r||!online)return;
    const id=++peek,stage=r.stage;
    try{
      const d=await api('identity',{code:r.code,stage});
      if(id!==peek||document.hidden||r?.stage!==stage)return;
      const side=roles[d.role][1];
      modal('action',`<div class="eyebrow">PRIVATE</div><h2>秘密执行任务 ${r.quest}</h2>
        <div class="summary">${side==='蓝'?'你是蓝方，只能出成功牌。':'你是红方，可选择出成功牌或失败牌。'}只公开最终成败。</div>
        <div class="row actions">${btn('success','成功','blueBtn line')+(side==='红'?btn('failure','失败','redBtn line'):'')}</div>`);
    }catch(e){message(e)}
  }
  function decision(type,data,title,text,button){
    choice={type,data,stage:r.stage};
    modal('decision',`<div class="eyebrow">CONFIRM</div><h2>${title}</h2><p class="confirmText">${text}</p>
    <div class="row actions">${btn('close','取消','line')}${btn('commit',button,'gold')}</div>`);
  }
  function selectTarget(){
    modal('decision',`<h2>湖中仙女查验</h2>
    <p>选择未使用过标记的玩家。你会私下看到对方阵营，标记自动转交。</p>
    <div class="targets">${r.targets.map(s=>btn('target',person(s),'line','data-seat="'+s+'"')).join('')}</div>`);
  }
  function roomClick(a,el,s){
    if(a==='speech')speechForm();
    if(a==='passMic'){voice.mute();act('passMic')}
    if(a==='deck'){config={...r.config};configSize=r.size;configForm()}
    if(a==='default'){config=recommended(configSize);configForm()}
    if(a==='saveDeck')act('config',{size:configSize,config});
    if(a==='confirm'){
      closeCard();
      if(r.practice&&voice.joinOnReady)voice.command('listen');
      act('confirm');
    }
    if(['callVote','remind'].includes(a))act(a);
    if(a==='role'){
      closeGuess();
      if(!myCard.hidden&&el.classList.contains('identityButton'))closeCard();
      else showCard();
    }
    if(a==='mission')missionCard();
    if(a==='compare'){
      const idx=r.history.findIndex(h=>h.round===Number(el.dataset.round));
      if(idx>=0&&r.history[idx+1]?.step===r.history[idx].step)
        modal('compare','<h2>对比上次提案</h2>'+comparison(r.history[idx+1],r.history[idx]));
    }
    if(a==='quest'){
      const q=Number(el.dataset.quest),t=r.results.find(x=>x.quest===q);
      if(t){
        const past=r.history.filter(h=>h.step===r.results.indexOf(t)+1);
        modal('rules',`<h2>任务 ${q} · ${resultWord(t)}</h2>
        <p>队长 ${person(t.leader)}</p><p>执行队伍　${seats(t.team)}</p>
        ${past.map(h=>record(r,h)).join('')}`);
      }else if(r.choices.includes(q)&&selectedQuest!==q){draft=[];selectedQuest=q;renderRoom()}
    }
    if(a==='seat'){
      if(draft.includes(s))draft=draft.filter(v=>v!==s);
      else if(draft.length<sizes[r.size][selectedQuest-1])draft.push(s);
      else return say('队伍已满，请先取消一名队员');
      effects.play('select');renderRoom();
    }
    if(a==='propose')act(a,{team:draft,quest:selectedQuest});
    if((a==='yes'||a==='no')&&r.phase==='vote'&&r.canAct&&!client.busy){
      if(ballot!==a){
        effects.play('select');
        for(const card of document.querySelectorAll('.ballot'))card.classList.toggle('shimmer',card===el);
      }
      ballot=a;
      for(const card of document.querySelectorAll('.ballot'))card.setAttribute('aria-pressed',String(card===el));
      const cast=$('[data-do=cast]');cast.disabled=false;cast.textContent=castText(a);
    }
    if(a==='cast'&&r.phase==='vote'&&r.canAct&&ballot)act('vote',{yes:ballot==='yes'});
    if(a==='success'||a==='failure')decision('mission',{success:a==='success'},'提交'+(a==='success'?'成功':'失败')+'牌？',
      '只公布任务成败，提交后不可更改。','确认提交');
    if(r.phase==='assassin'&&r.canAct&&!client.busy){
      if((a==='aim'&&r.targets.includes(s))||a==='cancelStrike'){
        const keyboard=el.matches(':focus-visible');
        target=a==='aim'&&s!==target?s:0;
        effects.play('select');
        renderRoom();
        if(target){
          const bubble=$('.strikeBubble');
          if(bubble.getBoundingClientRect().top<54||bubble.getBoundingClientRect().bottom>innerHeight)
            bubble.scrollIntoView({block:'center'});
          if(keyboard)$('[data-do=commitStrike]')?.focus({preventScroll:true});
        }
      }
      if(a==='commitStrike'&&r.targets.includes(target))act('strike',{target});
    }
    if(a==='inspect')selectTarget();
    if(a==='target'&&r.phase==='inspect')decision('inspect',{target:s},'查验 '+person(s)+'？',
      '标记将交给对方。查验结果保存在你的身份面板。','确认查验');
    if(a==='abort'){
      const pollId=r.abort&&r.abort.until> Date.now()+serverOffset?r.abort.id:null;
      decision('abort',{pollId},'同意中止本局？','超过半数真人同意后立即中止，不公开身份、不计胜负。','同意中止');
    }
    if(a==='commit'&&choice){
      if(choice.stage!==r.stage){conceal();return say('阶段已切换')}
      act(choice.type,choice.data);
    }
  }
  function speechLabel(){
    return '统一 '+r.speech.seconds+' 秒 / 人';
  }
  function speechForm(){
    modal('speech',`<h2>统一发言时间</h2>
    <form id="speechForm">
      <p>从队长开始，按座号依次发言。每人每轮的发言时长相同，整局生效。</p>
      <div class="timeItem">
        <div class="timeName"><b>每人时长</b><small>每次调整 30 秒</small></div>
        ${btn('adjustTime','−','step','data-step="-30" aria-label="全员减少 30 秒"')}
        <output id="defaultTime" aria-live="polite"></output>
        ${btn('adjustTime','+','step','data-step="30" aria-label="全员增加 30 秒"')}
      </div>
      <p class="fine">默认 60 秒，可设 30 至 300 秒。发言人可以提前结束，时间到自动轮换。</p>
      <div class="warn" role="alert"></div><button class="gold full" id="saveSpeech">保存并重新准备</button>
    </form>`);
    showTime(r.speech.seconds);
  }
  function showTime(n){
    $('#defaultTime').textContent=n+' 秒';
    $('#defaultTime').dataset.value=n;
    $('[data-step="-30"]').disabled=n<=30;
    $('[data-step="30"]').disabled=n>=300;
  }
  function adjustTime(delta){
    showTime(Math.min(300,Math.max(30,Number($('#defaultTime').dataset.value)+delta)));
  }
  function saveSpeech(){
    if(!r||!isHost()||r.phase!=='lobby')return;
    act('speech',{seconds:Number($('#defaultTime').dataset.value)});
  }
  function volumeForm(){
    if(!online)return;
    function slider(id,label){
      const n=voice.level(id);
      return `<label class="mixLevel"><span>${label}</span><output>${n}%</output>
        <span class="signal" aria-hidden="true"><i id="signal-${id}"></i></span>
        <input type="range" min="0" max="200" step="5" value="${n}" data-level="${id}" aria-label="${label}">
      </label>`;
    }
    const others=r.players.filter(p=>p.seat!==r.me);
    modal('volume',`<h2>音量设置</h2>
      ${slider('mic','我的麦克风')}
      <label class="autoMic"><input type="checkbox" id="autoMic" ${voice.auto?'checked':''} ${voice.available?'':'disabled'}>轮到我时自动开麦</label>
      <p>${voice.available?'自动开麦只在本次连接且页面在前台时生效。切换发言人会关麦。':'当前页面无法开麦，请用受信任的 HTTPS 或电脑语音入口。'}</p>
      <div class="splitTitle"><b>其他玩家</b>${btn('resetVolume','全部恢复 100%','subtle')}</div>
      ${others.map(p=>slider(p.seat,person(p.seat)+(p.bot?'（电脑）':''))).join('')||'<p>玩家入座后，可在这里分别调节音量。</p>'}}
      <p>拖动立即生效，0% 为静音。麦克风控制你发出的声音，其他玩家的音量只影响你听到的声音。</p>
      ${btn('close','完成','gold full')}`);
  }
  function adjustVolume(el){
    voice.setLevel(el.dataset.level,el.value);
    el.closest('label').querySelector('output').textContent=el.value+'%';
  }
  function turnPanel(){
    const f=r.floor,next=f.queue[f.index+1],current=r.players.find(p=>p.seat===f.seat);
    const queue=f.queue.map((seat,index)=>{
      const label=index<f.index?'已发言':index===f.index?'发言中':'待发言';
      return `<li class="${index<f.index?'done':index===f.index?'now':'waiting'} ${seat===r.me?'myTurn':''}"
        ${index===f.index?'aria-current="step"':''} aria-label="${seat} 号${seat===r.leader?'队长':''}${seat===r.me?'（我）':''}${label}">${seat===r.leader?i('crown',16):''}${seat}</li>`;
    }).join('');
    const note=f.clip?`<p class="botQuote">${i('bot',16)}<span>${esc(f.clip.text)}</span></p>`:
      !current.online?'<p class="turnHint">当前玩家离线，倒计时结束后轮换</p>':'';
    return `<div class="turnPanel"><div><span>第 ${f.index+1} / ${f.queue.length} 位</span>
      <strong id="speechTime" role="timer"></strong><span>${next?'下一位　'+next+' 号':r.team.length?'结束后投票':'随后队长组队'}</span></div>
      <div class="clockTrack"><div class="clockBar"></div></div>
      <ol class="speechQueue" aria-label="本轮发言顺序">${queue}</ol>${note}</div>`;
  }

  function offline(){
    online=false;
    ++peek;
    closeCard();
    closeGuess();
    voice.reset();
    draft=[]; target=0; ballot=''; choice=null;
  }
  const timer = setInterval(countdown,250);
  signal.addEventListener('abort',()=>{
    clearInterval(timer);
    offline();
    notes.sync(null);
    effects.dispose();
    $('#sound').hidden=true;
    r=null;
  });
  return {
    update, click, offline, voice:voice.receive, voiceBar,
    description:()=>`身份推理　/　${r.size} 人　/　${speechLabel()}`,
    settings:()=>btn('deck','人数与角色','line')+btn('speech','发言设置','line'),
    details:()=>'<div class="deckline">'+mix(r.size,r.config)+[r.config.lady?'湖中仙女':'',r.config.free?'自由任务顺序':''].filter(Boolean).join(' · ')+'</div>',
    get readyLabel(){return voice.joinOnReady?'准备并收听':'准备';},
    ready(){if(voice.joinOnReady)voice.command('listen');},
    board:boardView,
    afterRender(){syncCardButton(); voice.render(); placeGuess(); countdown(); voice.onState();},
    submitted(type){
      if(type==='ready')effects.play('ready');
      if(['vote','confirm','mission','inspect','strike','propose'].includes(type))effects.play('submit');
    }
  };
}
