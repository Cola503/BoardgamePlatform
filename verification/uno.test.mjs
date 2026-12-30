import {test} from 'node:test';
import assert from 'node:assert/strict';
import {mkdtemp,rm,copyFile,access} from 'node:fs/promises';
import {DatabaseSync} from 'node:sqlite';
import {join,resolve} from 'node:path';
import {listen,session,call,connect,streamFor,target} from './server.mjs';

const setup={game:'uno',name:'青山',size:4,practice:false};
const windowFor=n=>String(n).repeat(32);

function publicOnly(view) {
  assert.equal(view.game,'uno');
  assert.ok(!('self' in view));
  assert.doesNotMatch(JSON.stringify(view),/"(hand|hands|drawnId|draw|discard|hadColor|botAt|completedTurns|key|effect|redeals)":/);
  if(view.top) assert.deepEqual(Object.keys(view.top).sort(),['color','kind','value']);
}

function checkSeat(view,me) {
  assert.equal(view.me,me);
  const {self,...rest}=view;
  publicOnly(rest);
  assert.equal(self.hand.length,view.handCounts[me]);
  assert.deepEqual(Object.keys(self).sort(),['allowed','drawnId','hand','playableIds','risky4']);
  assert.ok(self.playableIds.every(id=>self.hand.some(c=>c.id===id)));
  for(const card of self.hand) {
    assert.deepEqual(Object.keys(card).sort(),['color','id','kind','value']);
    assert.ok(!JSON.stringify(rest).includes(card.id));
  }
}

function decision(view) {
  const {hand,allowed,playableIds}=view.self;
  const card=hand.find(c=>playableIds.includes(c.id));
  if(card) return {type:'play',cardId:card.id,callUno:hand.length===2,...(card.color?{}:{color:'blue'})};
  if(allowed.includes('chooseColor'))return {type:'chooseColor',color:'green'};
  if(allowed.includes('accept4'))return {type:'accept4'};
  assert.ok(allowed.includes('draw'));
  return {type:'draw'};
}

test('四个独立会话从好友房打到胜负，逐帧验证张数、可见范围和再开',async()=>{
  const app=await listen(':memory:');
  const {url}=app, clients=[];
  try {
    for(let n=1;n<=4;n++)clients.push({cookie:await session(url),window:windowFor(n),seat:n});
    let state=await call(url,clients[0].cookie,'create',setup);
    publicOnly(state);
    const code=state.code;
    for(const p of clients) {
      p.api=(route,data,status)=>call(url,p.cookie,route,{code,window:p.window,...data},status);
      if(p.seat!==1) state=await p.api('join',{name:'好友'+p.seat});
      publicOnly(state);
      p.stream=await streamFor(url,p.cookie,code,p.window);
    }
    for(const p of clients) state=await p.api('act',{type:'ready',ready:true,stage:state.stage});
    await clients[1].api('act',{type:'start',stage:state.stage},400);
    state=await clients[0].api('act',{type:'start',stage:state.stage});
    const id=state.gameId;
    let moves=0;
    for(;;) {
      const frames=await Promise.all(clients.map(p=>p.stream.readUntil(v=>v.rev>=state.rev)));
      const ids=new Set();
      for(const view of frames) {
        checkSeat(view,frames.indexOf(view)+1);
        assert.equal(view.stage,state.stage);
        assert.equal(view.gameId,id);
        assert.deepEqual(view.handCounts,state.handCounts);
        assert.equal(view.winnerSeat,state.winnerSeat);
        for(const c of view.self.hand){assert.ok(!ids.has(c.id));ids.add(c.id);}
      }
      if(state.phase==='end')break;
      assert.ok(++moves<350);
      const current=frames[state.decisionSeat-1];
      const p=clients[current.me-1];
      const command={stage:current.stage,...decision(current)};
      const after=await p.api('act',command);
      checkSeat(after,current.me);
      if(moves===1)await p.api('act',command,400);
      assert.notEqual(after.stage,current.stage);
      assert.equal(after.rev,current.rev+1);
      state=after;
    }
    assert.equal(state.deadlineAt,null);
    assert.ok(state.players.every(p=>p.role===null));
    assert.equal(state.handCounts[state.winnerSeat],0);
    for(const p of clients)publicOnly(await p.api('recover',{}));
    const again={type:'rematch',stage:state.stage};
    await clients[1].api('act',again,400);
    const lobby=await clients[0].api('act',again);
    assert.equal(lobby.gameId,null);
    assert.equal(lobby.phase,'lobby');
    assert.ok(lobby.players.every(p=>!p.ready));
    await clients[0].api('act',again,400);
    const log=app.logs();
    assert.match(log,/room\.committed/);
    assert.match(log,/ -> end /);
    assert.doesNotMatch(log,/hadColor|playableIds|handCounts|avalon_session|青山|cardId|drawnId/);
    assert.ok(!log.includes(code+' phase='));
  } finally {await Promise.all(clients.map(p=>p.stream?.close()));await app.close();}
});

test('握手、跨游戏和窗口接管的隐私边界',async()=>{
  const app=await listen(':memory:',['--logging.level.io.boardgame.server=DEBUG']);
  const {url}=app,streams=[];
  try {
    const cookie=await session(url);
    const avalon=await call(url,cookie,'create',{name:'原房',size:5});
    assert.equal(avalon.game,'avalon');
    const first=await call(url,cookie,'create',{...setup,practice:true});
    const {code,gameId}=first, old=windowFor(1), next=windowFor(2);
    publicOnly(first);
    const subscribe=async(win,replace)=>{
      const stream=await streamFor(url,cookie,code,win,replace);streams.push(stream);return stream;
    };
    const one=await subscribe(old);
    const view=await one.readUntil(()=>true);
    checkSeat(view,1);
    publicOnly(await call(url,cookie,'recover',{code}));
    publicOnly(await call(url,cookie,'join',{code,name:'同人'}));
    const occupied=await subscribe(next);
    assert.match(await occupied.readUntil(()=>true),/event: occupied/);
    const two=await subscribe(next,old);
    assert.match(await one.readUntil(()=>false),/event: replaced/);
    const active=await two.readUntil(()=>true);
    checkSeat(active,1);
    assert.deepEqual(active.self.hand,view.self.hand);
    const bad=(route,data)=>call(url,cookie,route,{code,window:next,stage:active.stage,...data},400);
    await bad('identity',{gameId});
    await bad('voice',{});
    await bad('listen',{enabled:true});
    await bad('act',{type:'chat',text:'旧窗口',window:old});
    await bad('act',{type:'confirm'});
    await bad('act',{type:'draw',seat:1});
    await bad('act',{type:'draw',game:'avalon'});
    await bad('join',{game:'avalon'});
    await bad('recover',{game:'avalon'});
    await bad('recover',{code:avalon.code,game:'uno'});
    for (const secret of [cookie.split('=')[1],old,next,active.self.hand[0].id,'青山','hadColor','cardId','drawnId'])
      assert.ok(!app.logs().includes(secret));
  } finally {await Promise.all(streams.map(s=>s.close()));await app.close();}
});

test('严格字段、来源、房间码、昵称、请求体和限流',async()=>{
  const {url,close}=await listen(':memory:');
  try{
    const cookie=await session(url);
    for(const fields of [{game:'absent'},{size:'4'},{size:1},{size:11},{size:4.5},{practice:1},
      {config:{}},{name:'1234567890123'},{name:' '},{name:'x'.repeat(4097)}])
      await call(url,cookie,'create',{...setup,...fields},400);
    for(const code of ['０００１２３','12345',123456,'01234a'])await call(url,cookie,'join',{code,name:'a'},400);
    const res=await fetch(url+'/api/act',{method:'POST',headers:{cookie,origin:'https://example.test'}});
    assert.equal(res.status,403);
    for(let i=0;i<5;i++)await call(url,cookie,'create',{...setup,size:2});
    await call(url,cookie,'create',setup,429);
  } finally{await close();}
});

async function finishedAvalon(url,cookie) {
  const seats=[cookie,...await Promise.all(Array.from({length:4},()=>session(url)))];
  let view=await call(url,cookie,'create',{size:5,name:'旧终局'});
  const {code}=view,readers=[];
  const act=async(n,type,data={})=>{
    view=await call(url,seats[n-1],'act',{code,window:windowFor(n),stage:view.stage,type,...data});
  };
  try {
    for(let i=1;i<=5;i++){
      if(i>1)view=await call(url,seats[i-1],'join',{code,name:'旧友'+i});
      readers.push((await connect(url,seats[i-1],code,windowFor(i))).reader);
    }
    for(let n=1;n<=5;n++)await act(n,'ready',{ready:true});
    await act(1,'start');
    for(let n=1;n<=5;n++)await act(n,'confirm');
    for(let round=1;round<=5;round++){
      for(let n=1;n<=5;n++)await act(view.floor.seat,'passMic');
      await act(view.leader,'propose',{quest:1,team:[1,2]});
      for(let n=1;n<=5;n++)await act(n,'vote',{yes:false});
    }
    assert.equal(view.phase,'end');
    return view;
  } finally {await Promise.all(readers.map(r=>r.cancel()));}
}

test('混合存档副本在新建关闭、重启和兼容版本回切后保持可读',async()=>{
  const dir=await mkdtemp(join(target,'mixed-check-'));
  const original=join(dir,'before.sqlite'),file=join(dir,'switch.sqlite');
  let app;
  try {
    // Pass the unmodified JAR explicitly to rehearse migration from the original release.
    const legacy=process.env.AVALON_BASELINE_JAR && resolve(process.env.AVALON_BASELINE_JAR);
    if(legacy)await access(legacy);
    app=await listen(original,[],legacy);
    const cookie=await session(app.url);
    const ended=await finishedAvalon(app.url,cookie);
    const avalon=await call(app.url,cookie,'create',{name:'旧桌',size:5,practice:true});
    const lobby=await call(app.url,cookie,'create',{name:'旧等候室',size:7});
    await app.close();
    app=null;
    const db=new DatabaseSync(original);
    try {
      assert.equal(db.prepare('PRAGMA quick_check').get().quick_check,'ok');
      // Use a synthetic room with a leading zero. Never touch the developer's live data.
      const row=db.prepare('SELECT snapshot FROM platform_rooms WHERE code=?').get(lobby.code);
      const data=JSON.parse(Buffer.from(row.snapshot));
      if(![avalon.code,ended.code].includes('012345')){
        data.code='012345';
        db.prepare('UPDATE platform_rooms SET code=?,snapshot=? WHERE code=?').run(data.code,Buffer.from(JSON.stringify(data)),lobby.code);
        lobby.code=data.code;
      }
      db.exec('PRAGMA wal_checkpoint(TRUNCATE)');
    } finally{db.close();}
    await copyFile(original,file);
    app=await listen(file);
    const recover=code=>call(app.url,cookie,'recover',{code});
    assert.equal((await recover(lobby.code)).phase,'lobby');
    assert.equal((await recover(avalon.code)).gameId,avalon.gameId);
    assert.deepEqual((await recover(ended.code)).outcome,ended.outcome);
    const waiting=await call(app.url,cookie,'create',setup);
    const uno=await call(app.url,cookie,'create',{...setup,practice:true});
    await app.close();
    app=null;
    const mixed=new DatabaseSync(file);
    try {
      const rows=mixed.prepare('SELECT game,version FROM platform_rooms').all();
      assert.equal(rows.length,5);
      assert.ok(rows.every(row=>row.version===1));
      const row=mixed.prepare('SELECT snapshot FROM platform_rooms WHERE code=?').get(uno.code);
      const saved=JSON.parse(Buffer.from(row.snapshot)),s=saved.state;
      // Fixed pending +4 against the human, with a known private flag and a full deck.
      const pile=[...s.draw,...s.discard,...s.hands['4']];
      const index=pile.findIndex(c=>c.kind==='wild4');
      if(index<0) {
        const other=Object.values(s.hands).find(h=>h.some(c=>c.kind==='wild4'));
        const i=other.findIndex(c=>c.kind==='wild4');
        pile.push(other[i]);other[i]=pile.shift();
      }
      s.discard=pile.splice(pile.findIndex(c=>c.kind==='wild4'),1);
      const red=pile.findIndex(c=>c.color==='red');
      assert.ok(red>=0);
      s.hands['4']=[...pile.splice(red,1),...pile.splice(0,5)];
      s.draw=pile;
      saved.phase='respond4';
      Object.assign(s,{decisionSeat:1,direction:1,activeColor:'blue',botAt:null,
        deadlineAt:Date.now()+60_000,effect:{actor:4,target:1,before:'red',hadColor:true}});
      mixed.prepare('UPDATE platform_rooms SET snapshot=? WHERE code=?').run(Buffer.from(JSON.stringify(saved)),uno.code);
      assert.equal(mixed.prepare('PRAGMA quick_check').get().quick_check,'ok');
    } finally{mixed.close();}
    app=await listen(file,['--platform.uno-create-enabled=false']);
    assert.deepEqual((await (await fetch(app.url+'/api/games')).json()).map(g=>g.id),['avalon','ninja']);
    for(const practice of [true,false])await call(app.url,cookie,'create',{...setup,practice},400);
    const guest=await session(app.url);
    assert.equal((await call(app.url,guest,'join',{code:waiting.code,name:'来客'})).me,2);
    const saved=await recover(uno.code);
    publicOnly(saved);
    assert.equal(saved.phase,'respond4');
    const window=windowFor(3);
    const stream=await streamFor(app.url,cookie,uno.code,window);
    const frame=await stream.readUntil(()=>true);
    checkSeat(frame,1);
    const result=await call(app.url,cookie,'act',{code:uno.code,window,stage:saved.stage,type:'challenge4'});
    assert.equal(result.turn,1);
    assert.equal(result.handCounts[4],10);
    assert.deepEqual(result.self.hand,frame.self.hand);
    await stream.close();
    await app.close();
    app=await listen(file);
    const resumed=await recover(uno.code);
    assert.equal(resumed.gameId,uno.gameId);
    assert.equal(resumed.stage,result.stage);
    assert.equal((await recover(avalon.code)).gameId,avalon.gameId);
    assert.equal((await recover(ended.code)).phase,'end');
    assert.equal((await recover(lobby.code)).me,1);
    assert.equal((await recover(waiting.code)).players.length,2);
    assert.ok((await (await fetch(app.url+'/api/games')).json()).some(g=>g.id==='uno'));
  } finally {await app?.close();await rm(dir,{recursive:true,force:true,maxRetries:3});}
});
