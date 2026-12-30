import {test} from 'node:test';
import assert from 'node:assert/strict';
import {withBrowser} from './browser.mjs';
import {join} from 'node:path';
import {target} from './server.mjs';

const out=process.env.BOARDGAME_SCREENSHOTS || join(target,'screens');
async function shot(page,name) {
  if (await page.locator('.panorama').count()) {
    await page.evaluate(async()=>{
      const art=new Image();
      art.src='/night.png';
      await art.decode();
    });
    await page.waitForLoadState('networkidle');
  }
  await page.screenshot({path:join(out,name+'.png')});
}
const visible=(p,s)=>p.locator(s).first().waitFor();
const sizes=[[360,740],[390,844],[768,1024],[1280,800],[1440,900],[844,390]];
async function noOverflow(p) {
  const extra=await p.evaluate(()=>document.documentElement.scrollWidth-innerWidth);
  assert.ok(extra<=1,'page overflows by '+extra);
}
async function launch(page,id,size,practice=true) {
  await page.click(`[data-game="${id}"][data-do="${practice?'practice':'create'}"]`);
  await page.fill('#nick','青山');
  await page.click('[data-size="'+size+'"]');
  await page.click('#setup button[type=submit]');
}

test('大厅、阿瓦隆六种人数、隐私面板与窗口生命周期',()=>withBrowser(async({open,url})=>{
  const p=await open(1280,800);
  p.on('dialog',d=>d.accept());
  await p.goto(url);
  await visible(p,'[data-game=uno]');
  assert.deepEqual(await p.locator('.gameCard').evaluateAll(nodes=>nodes.map(n=>n.dataset.id)),['avalon','ninja','uno']);
  await p.evaluate(()=>document.fonts.ready);
  await shot(p,'01-游戏大厅');
  await p.click('[data-do=read][data-game=avalon]');
  await p.click('[data-do=help]');
  await p.click('dialog [data-do=rules]');
  await p.click('[data-part="2"]');
  await p.click('dialog .close');
  for(const count of [5,6,7,8,9,10]){
    await launch(p,'avalon',count);
    await p.click('.identityButton');
    await visible(p,'#myCard .secret');
    assert.equal(await p.locator('[data-chair]').count(),count);
    await p.click('[data-do=closeCard]');
    await p.click('[data-do=guess][data-seat="2"]');
    await visible(p,'#guessPicker');
    await p.keyboard.press('Escape');
    await p.click('.brand');
    await visible(p,'#catalog');
    assert.equal(await p.locator('#myCard .secret').count(),0);
  }
  await launch(p,'avalon',7,false);
  await p.click('[data-do=deck]');
  await p.selectOption('#configSize','8');
  await p.click('[data-do=saveDeck]');
  await visible(p,'.vacant:has-text("8 号")');
  await p.click('[data-do=speech]');
  await p.click('[data-step="30"]');
  await p.click('#saveSpeech');
  await visible(p,'.welcome:has-text("90 秒")');
  await p.click('[data-do=leave]');
  await visible(p,'#catalog');
}));

test('真实双会话，邀请、加入、选牌与聊天、接管和掉线遮牌',()=>withBrowser(async({open,url})=>{
  const p=await open(1280,800), guest=await open(390,844);
  const pages=[p,guest];
  const voice=[];
  for(const page of pages) {
    page.on('request',r=>{if(/\/(voice\.js|api\/(listen|voice|identity))/.test(r.url()))voice.push(r.url());});
    await page.addInitScript(()=>{
      navigator.mediaDevices.getUserMedia=()=>{throw new Error('unexpected microphone request');};
      Object.defineProperty(navigator,'clipboard',{value:{writeText:()=>Promise.reject(Error('denied'))}});
    });
  }
  await p.goto(url);
  await p.click('[data-do=create][data-game=uno]');
  await p.fill('#nick','青山');
  await shot(p,'02-创建房间');
  await p.click('#setup button[type=submit]');
  await p.click('[data-do=settings]');
  await p.selectOption('#capacity','2');
  await p.click('[data-do=resize]');
  await visible(p,'.welcome:has-text("2 人")');
  await p.click('.welcome [data-do=invite]');
  const link=await p.inputValue('#inviteLink');
  assert.match(link,/\/r\/\d{6}$/);
  await visible(p,'#qrcode svg');
  await p.click('[data-do=copy]');
  await visible(p,'[data-do=copy]:has-text("选中")');
  await p.click('dialog .close');
  await guest.goto(link);
  await visible(guest,'#join');
  assert.equal(await guest.inputValue('#code'),link.slice(-6));
  await guest.fill('#nick','白露');
  await guest.click('#join button[type=submit]');
  await visible(p,'.member:has-text("白露")');
  await guest.click('[data-do=ready]');
  await p.route('**/api/act',route=>route.fulfill({status:400,json:{error:'发言太快了，稍等一下'}}),{times:1});
  await p.fill('#text','一起玩吧');
  await p.press('#text','Enter');
  await visible(p,'#toast.on');
  assert.equal(await p.inputValue('#text'),'一起玩吧');
  await p.press('#text','Enter');
  await visible(guest,'.talk');
  await p.waitForFunction(()=>document.querySelector('#text')?.value==='');
  await p.click('[data-do=ready]');
  await visible(p,'[data-do=start]:enabled');
  await shot(p,'03-好友等候室');
  await p.click('[data-do=start]');
  for(const page of pages)await visible(page,'#hand');
  assert.deepEqual(voice,[]);
  await noOverflow(guest);
  const acting=await p.locator('.decision button:not(.playingCard)').count()?p:guest;
  const other=acting===guest?p:guest;
  if(await acting.locator('[data-do=chooseColor]').count()){
    await acting.click('[data-do=chooseColor]');
    await acting.click('[data-color=blue]');await acting.click('[data-do=confirmColor]');
    await visible(acting,'[data-do=draw]');
  }
  const first=acting.locator('.playingCard.possible').first();
  if(await first.count()) {
    await first.click();
    await other.click('[data-do=chat]');await other.fill('#text','同阶段');await other.press('#text','Enter');
    await visible(acting,'[data-do=chat]:has-text("•")');
    assert.equal(await first.getAttribute('aria-pressed'),'true');
  }
  const another=await open(1280,800,acting.context());
  await another.goto(link);
  await visible(another,'[data-do=claim]');
  assert.equal(await another.locator('.playingCard').count(),0);
  assert.ok(await acting.locator('.playingCard').count()>=7);
  await another.click('[data-do=claim]');
  await visible(another,'#hand');
  await visible(acting,'[data-do=claim]');
  assert.equal(await acting.locator('.playingCard').count(),0);
  await another.context().setOffline(true);
  await visible(another,'.disconnected');
  assert.equal(await another.locator('.playingCard').count(),0);
  await another.context().setOffline(false);
  await visible(another,'#hand');
  assert.equal(await another.locator('.playingCard[aria-pressed=true]').count(),0);
  assert.ok(await another.evaluate(()=>!JSON.stringify([sessionStorage,localStorage]).includes('cardId')));
  assert.deepEqual(voice,[]);
}));

test('会话与目录可分别恢复，未知游戏不能创建，输码保留前导零',()=>withBrowser(async({open,url})=>{
  const p=await open(360,740);
  await p.route('**/api/session',route=>route.abort(),{times:1});
  await p.route('**/api/games',route=>route.abort(),{times:1});
  await p.goto(url);
  await visible(p,'[data-do=retry]');
  assert.ok(await p.locator('#quick button').isDisabled());
  await p.route('**/api/games',route=>route.fulfill({json:[{id:'mystery',title:'未知',summary:'不可用',minPlayers:2,maxPlayers:4}]}));
  await p.click('[data-do=retry]');
  await visible(p,'[data-id=mystery]');
  assert.ok(await p.locator('[data-do=create]').isDisabled());
  await visible(p,'#quick button:enabled');
  await p.fill('#code','012345');
  await p.press('#code','Enter');
  await visible(p,'#join');
  assert.equal(await p.inputValue('#code'),'012345');
  await noOverflow(p);
}));

test('试玩后离桌，UNO 不保留手牌或发起语音请求',()=>withBrowser(async({open,url})=>{
  const p=await open(390,844);
  const audio=[];
  p.on('request',r=>{if(/(voice\.js|api\/(identity|listen|voice))/.test(r.url()))audio.push(r.url());});
  p.on('dialog',d=>d.accept());
  await p.goto(url);
  await launch(p,'uno',10);
  await visible(p,'.opponent');
  assert.equal(await p.locator('.opponent').count(),9);
  await p.click('#rules');
  await visible(p,'#popup summary');
  await p.click('dialog .close');
  await p.click('.brand');
  await visible(p,'#catalog');
  assert.equal(await p.locator('.face').count(),0);
  assert.deepEqual(audio,[]);
}));

// A synthetic stream drives fixed visual cases without exposing a production debug API.
function sample() {
  const names=['青山','白露','小满','松风'];
  const players=names.map((name,i)=>({seat:i+1,name,bot:i===3,online:true,ready:true}));
  const hand=[['red',3],['blue',7],['yellow',6],['green',null,'skip'],[null,null,'wild']]
    .map(([color,value,kind],i)=>({id:'id'+i,color,value,kind:kind||'number'}));
  return {game:'uno',gameId:'sample',code:'026481',me:1,host:1,size:4,stage:'a',phase:'turn',rev:10,
    messages:[],canSpeak:true,dealer:4,direction:1,turn:1,decisionSeat:1,activeColor:'red',players,
    handCounts:{1:5,2:2,3:5,4:4},drawCount:73,top:{kind:'number',color:'red',value:7},
    history:[{seat:2,text:'打出蓝色 2'},{seat:3,text:'打出红色 2'},{seat:4,text:'打出红色 7'}],
    self:{hand,playableIds:['id0','id1','id4'],allowed:['play','draw'],risky4:false}};
}
async function synthetic(p,url) {
  const {self,...publicTable}=sample();
  await p.route('**/api/recover',route=>route.fulfill({json:publicTable}));
  await p.addInitScript(()=>{
    window.EventSource=class extends EventTarget {
      constructor(){super();window.source=this;}
      close(){}
    };
    window.send=(state,seconds=24)=>{
      const now=Date.now();
      window.source.dispatchEvent(new MessageEvent('message',{data:JSON.stringify({
        ...state,now,deadlineAt:seconds===null?null:now+seconds*1000
      })}));
    };
  });
  await p.goto(url+'/r/026481');
  await p.waitForFunction(()=>window.source);
  await p.evaluate(view=>window.send(view),sample());
}

test('同时喊牌、选色、重复点击和迟到响应都由当前连接约束',()=>withBrowser(async({open,url})=>{
  const p=await open(390,844);
  await synthetic(p,url);
  const view=sample();
  view.stage='twoCards';
  view.rev++;
  view.handCounts[1]=2;
  view.self.hand=[view.self.hand[0],{id:'w',kind:'wild4',color:null,value:null}];
  view.self.risky4=true;
  view.self.playableIds=['id0','w'];
  await p.evaluate(v=>window.send(v),view);
  await p.check('#callUno');
  await p.click('[data-index="1"]');
  await p.click('[data-do=play]');
  assert.match(await p.innerText('dialog'),/质疑成功将由你摸四张/);
  await p.click('[data-color=green]');
  const calls=[];
  let finish;
  const delayed=new Promise(resolve=>{finish=resolve;});
  await p.route('**/api/act',async route=>{
    calls.push(route.request().postDataJSON());
    await delayed;
    await route.fulfill({json:{...view,rev:20}});
  });
  const request=p.waitForRequest('**/api/act');
  await p.dblclick('[data-do=confirmColor]');
  await request;
  await p.evaluate(()=>window.source.dispatchEvent(new MessageEvent('replaced',{data:'{}'})));
  await visible(p,'.disconnected');
  const settled=p.waitForResponse('**/api/act');
  finish();
  await settled;
  assert.equal(calls.length,1);
  const {window,...body}=calls[0];
  assert.match(window,/^[0-9a-f]{32}$/);
  assert.deepEqual(body,{code:view.code,stage:view.stage,type:'play',color:'green',cardId:'w',callUno:true});
  assert.equal(await p.locator('.playingCard').count(),0);
  assert.equal(await p.locator('dialog[open]').count(),0);
}));

test('手机与桌面、长手牌、键盘选牌、颜色草稿、质疑和尾牌结果',()=>withBrowser(async({open,url})=>{
  const p=await open(1280,800);
  await synthetic(p,url);
  await p.focus('[data-index="1"]');
  await p.keyboard.press('Space');
  assert.ok(await p.locator('[data-index="1"]').evaluate(el=>document.activeElement===el));
  await shot(p,'04-桌面牌桌');
  await p.setViewportSize({width:390,height:844});
  await shot(p,'05-手机出牌');
  await p.click('[data-index="4"]');await p.click('[data-do=play]');
  await p.click('[data-color=blue]');
  await shot(p,'06-手机选色');
  await p.evaluate(v=>window.send({...v,rev:9,stage:'stale'}),sample());
  assert.ok(await p.locator('#popup').isVisible());
  await p.evaluate(v=>window.send({...v,stage:'b',rev:11,phase:'respond4',turn:null,
    activeColor:'blue',pending:{actor:4,target:1,before:'red',chosen:'blue'},top:{kind:'wild4',value:null,color:null},
    self:{...v.self,allowed:['accept4','challenge4'],playableIds:[]}},8),sample());
  assert.ok(!await p.locator('#popup').isVisible());
  await visible(p,'[data-do=challenge4]');
  await shot(p,'07-手机质疑');
  await p.setViewportSize({width:1280,height:800});
  await p.evaluate(v=>window.send({...v,stage:'c',rev:12,phase:'end',turn:null,decisionSeat:null,
    winnerSeat:1,top:{kind:'draw2',color:'red',value:null},lastPenalty:{seat:2,count:2},
    handCounts:{1:0,2:4,3:5,4:3},self:{...v.self,hand:[],allowed:[],playableIds:[]}},null),sample());
  await visible(p,'[data-do=rematch]');
  await shot(p,'08-比赛结算');
  const large=sample();
  for(let i=5;i<=10;i++){
    large.players.push({seat:i,name:'长昵称玩家'+i,bot:true,online:true});
    large.handCounts[i]=6;
  }
  large.size=10;
  large.self.hand=Array.from({length:30},(_,i)=>({...large.self.hand[0],id:'id'+i}));
  large.self.playableIds=large.self.hand.map(c=>c.id);
  large.handCounts[1]=30;
  await p.evaluate(v=>window.send({...v,stage:'d',rev:13}),large);
  for(const [width,height] of sizes){
    await p.setViewportSize({width,height});
    await noOverflow(p);
    await p.click('[data-index="29"]');
    const rect=await p.locator('[data-index="29"]').boundingBox();
    assert.ok(rect.x>=0 && rect.x+rect.width<=width);
    await p.locator('[data-do=draw]').scrollIntoViewIfNeeded();
    const draw=await p.locator('[data-do=draw]').boundingBox();
    assert.ok(draw.y>=0 && draw.y+draw.height<=height+1 && draw.height>=44,'draw unreachable at '+width);
    assert.equal(await p.locator('[data-opponent]').count(),9);
  }
}));
