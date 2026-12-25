// RoundTable/test/server.test.mjs. Run the supplied HTTP assertions against the packaged JVM server.
import {test} from 'node:test';
import assert from 'node:assert/strict';
import {mkdtemp,rm} from 'node:fs/promises';
import {join} from 'node:path';
import {request as httpRequest} from 'node:http';
import {target,listen,session,call,connect,streamFor} from './server.mjs';

test('关闭后重启服务保留座位、身份和认牌标记，聊天不写入存档',async()=>{
  const dir=await mkdtemp(join(target,'avalon-check-'));
  const file=join(dir,'reconnect.sqlite');
  let app;
  try{
    app=await listen(file);
    const cookie=await session(app.url),guest=await session(app.url);
    const room=await call(app.url,cookie,'create',{name:'测试',size:7,practice:true});
    const {code,stage}=room,window='a'.repeat(32),data={code,stage,window};
    assert.equal(await call(app.url,guest,'recover',{code}),null);
    await call(app.url,guest,'identity',data,400);
    await call(app.url,cookie,'identity',data,400);
    const stream=await connect(app.url,cookie,code,window);
    assert.doesNotMatch(stream.text,/"(hints|notes|role|key)":/);
    const card=await call(app.url,cookie,'identity',data);
    await call(app.url,cookie,'act',{...data,type:'chat',text:'临时消息'});
    await call(app.url,cookie,'act',{...data,type:'confirm'});
    const previous=await call(app.url,cookie,'recover',{code});
    assert.equal(previous.messages.length,1);
    await stream.reader.cancel();await app.close();app=null;
    app=await listen(file);
    const next=await call(app.url,cookie,'recover',{code});
    assert.equal(next.gameId,room.gameId);assert.equal(next.me,room.me);
    assert.equal(next.messages.length,0);
    assert.ok(next.submitted||next.phase==='discuss');
    const reconnected=await streamFor(app.url,cookie,code,window);
    // Reconnecting wakes the bots. Wait for their confirmations instead of racing the timer
    // with a pre-subscription stage. Identity belongs to the match, even after a phase change.
    const discussing=await reconnected.readUntil(view=>view.phase==='discuss');
    assert.equal(discussing.gameId,room.gameId);
    assert.notEqual(discussing.stage,stage);
    assert.deepEqual(await call(app.url,cookie,'identity',{code,window,gameId:next.gameId}),card);
    await call(app.url,cookie,'identity',data,400);
    await call(app.url,cookie,'act',{...data,type:'confirm'},400);
    await reconnected.close();
  }finally{
    await app?.close();
    await rm(dir,{recursive:true,force:true,maxRetries:3});
  }
});
test('同一浏览器必须确认接管，旧页面失去操作权',async()=>{
  const {url,close}=await listen(':memory:');
  try{
    const cookie=await session(url);
    const {code,stage}=await call(url,cookie,'create',{name:'测试',size:5});
    const w1='1'.repeat(32),w2='2'.repeat(32);
    const first=await connect(url,cookie,code,w1);
    const locked=await connect(url,cookie,code,w2);
    assert.match(locked.text,/event: occupied/);
    const second=await connect(url,cookie,code,w2,w1);
    const data={code,stage,type:'ready',ready:true};
    await call(url,cookie,'act',{...data,window:w1},400);
    const current=await call(url,cookie,'act',{...data,window:w2});
    assert.equal(current.players.length,1);assert.equal(current.players[0].ready,true);
    await Promise.all([first,locked,second].map(stream=>stream.reader.cancel()));
  }finally{await close()}
});
test('静态路由仅公开资源，拒绝跨来源写入',async()=>{
  const {url,close}=await listen(':memory:');
  try{
    for(const route of ['/data/avalon.sqlite','/engine.mjs','/server.mjs','/test/server.test.mjs']){
      assert.equal((await fetch(url+route)).status,404);
    }
    assert.equal((await fetch(url+'/api/create',{method:'POST',headers:{origin:'http://example.org'}})).status,403);
    assert.equal((await fetch(url+'/r/012345')).status,200);
  }finally{await close()}
});
test('语音仅转发给同房已加入的窗口，拒绝旧阶段、无效音频与未入座请求',async()=>{
  const {url,close}=await listen(':memory:');
  const readers=[];
  try{
    const group=await Promise.all([1,2,3,4].map(async i=>({cookie:await session(url),window:String(i).repeat(32)})));
    const create=async i=>call(url,group[i].cookie,'create',{name:'测试'+i,size:5});
    const {code}=await create(0);
    await call(url,group[1].cookie,'join',{code,name:'二号'});
    const {stage}=await call(url,group[2].cookie,'join',{code,name:'三号'});
    const other=await create(3);
    for(const [j,p] of group.entries()){
      p.code=j===3?other.code:code;
      p.call=(name,data,status=200)=>call(url,p.cookie,name,{window:p.window,code:p.code,...data},status);
      const {reader}=await connect(url,p.cookie,p.code,p.window);readers.push(reader);
      if(j!==2)await p.call('listen',{enabled:true});
    }
    const before=await group[0].call('recover',{});
    const frame={stage,seq:3,pcm:Buffer.alloc(2560,42).toString('base64')};
    await group[0].call('voice',{...frame,stage:'old'},400);
    await group[0].call('voice',{...frame,pcm:'invalid'},400);
    await group[2].call('voice',frame,400);
    await group[3].call('voice',{...frame,code},400);
    await group[0].call('voice',frame);
    const after=await group[0].call('recover',{});
    assert.equal(before.rev,after.rev);
    assert.ok(!JSON.stringify(after).includes(frame.pcm));
    // Place a marker after all packets so we can check exclusion without sleeps.
    await group[0].call('act',{stage,type:'chat',text:'完成标记'});
    await group[3].call('act',{stage:other.stage,type:'chat',text:'完成标记'});
    for(const [j,reader] of readers.entries()){
      let output='';const decode=new TextDecoder();
      while(!output.includes('完成标记')){
        const {value,done}=await reader.read();if(done)break;
        output+=decode.decode(value,{stream:true});
      }
      assert.match(output,/完成标记/);
      assert.equal(output.includes(frame.pcm),j===1);
    }
    await group[0].call('listen',{enabled:false});
    await group[0].call('voice',frame,400);
  }finally{await Promise.all(readers.map(r=>r.cancel()));await close()}
});

test('每次换人后，服务器只转发本时段当前发言人的音频',async()=>{
  const {url,close}=await listen(':memory:');
  const readers=[];
  try{
    const people=await Promise.all([1,2,3,4,5].map(async seat=>({
      cookie:await session(url),window:String(seat).repeat(32),name:'玩家'+seat
    })));
    const {code}=await call(url,people[0].cookie,'create',{name:people[0].name,size:5});
    for(const [i,p] of people.entries()){
      p.call=(method,data,status=200)=>call(url,p.cookie,method,{code,window:p.window,...data},status);
      if(i)await p.call('join',{name:p.name});
      readers.push((await connect(url,p.cookie,code,p.window)).reader);
      await p.call('listen',{enabled:true});
    }
    const host=people[0];
    let room=await host.call('recover',{});
    const act=async(p,type,data={})=>{room=await p.call('act',{stage:room.stage,type,...data})};
    for(const p of people)await act(p,'ready',{ready:true});
    await act(host,'start');
    const request={gameId:room.gameId},original=await host.call('identity',request);
    await host.call('identity',{gameId:'previous-game'},400);
    for(const p of people)await act(p,'confirm');
    assert.equal(room.floor.seat,room.leader);
    const speaker=people[room.leader-1],next=people[room.leader%5];
    const packet={stage:room.stage,seq:1,pcm:Buffer.alloc(2560,27).toString('base64')};
    await next.call('voice',packet,400);
    await speaker.call('voice',packet);
    assert.deepEqual(await host.call('identity',request),original);
    await act(speaker,'passMic');
    assert.deepEqual(await host.call('identity',{...request,seat:2}),original);
    await speaker.call('voice',packet,400);
    await speaker.call('voice',{...packet,stage:room.stage},400);
    await next.call('voice',{...packet,stage:room.stage});
    assert.deepEqual(room.team,[]);
  }finally{await Promise.all(readers.map(reader=>reader.cancel()));await close()}
});

test('身份牌原图能从本机和加入入口共用的静态资源路由读取',async()=>{
  const {url,close}=await listen(':memory:');
  try{
    for(const [side,height] of [['blue',853],['red',720]]){
      const res=await fetch(url+'/cards-'+side+'.png');
      assert.equal(res.status,200);assert.equal(res.headers.get('content-type'),'image/png');
      const png=Buffer.from(await res.arrayBuffer());
      assert.equal(png.readUInt32BE(16),1280);
      assert.equal(png.readUInt32BE(20),height);
    }
  }finally{await close()}
});

test('云端入口 · 只接受配置好的 HTTPS 来源，邀请地址和 Cookie 与反代一致',async()=>{
  const origin='https://game.example.test';
  const {url,close}=await listen(':memory:',['--spring.profiles.active=cloud','--PUBLIC_ORIGIN='+origin]);
  const proxy=(path,headers={},body)=>new Promise((resolve,reject)=>{
    const req=httpRequest(url+path,{method:body?'POST':'GET',headers:{
      host:'game.example.test','x-forwarded-proto':'https','x-forwarded-port':443,
      'x-forwarded-for':'192.0.2.1','content-type':'application/json',...headers}},res=>{
      let data='';
      res.on('data',c=>data+=c);
      res.on('end',()=>resolve({status:res.statusCode,headers:res.headers,body:JSON.parse(data)}));
    });
    req.on('error',reject);
    req.end(body && JSON.stringify(body));
  });
  try{
    assert.equal((await fetch(url+'/health')).status,200);
    assert.equal((await fetch(url+'/api/session')).status,403);
    assert.equal((await proxy('/api/session',{host:'wrong.example.test'})).status,403);
    assert.deepEqual((await proxy('/api/games')).body.map(game=>game.id),['avalon']);
    const session=await proxy('/api/session');
    assert.deepEqual(session.body,{public:true,lan:true,local:[origin]});
    const set=session.headers['set-cookie'][0];
    assert.match(set,/Secure/);
    const cookie=set.split(';')[0];
    const data={name:'云端测试',size:5};
    assert.equal((await proxy('/api/create',{cookie,origin:'https://wrong.example.test'},data)).status,403);
    assert.equal((await proxy('/api/create',{cookie,origin},data)).body.phase,'lobby');
  }finally{await close()}
});

test('Java 平台 · 抢最后一座、并发交票、完整对局、刺杀和再开',async()=>{
  const {url,close}=await listen(':memory:');
  const readers=[];
  try{
    const catalog=await (await fetch(url+'/api/games')).json();
    const ids=catalog.map(g=>g.id);
    assert.equal(new Set(ids).size,ids.length);
    for (const id of ['avalon','uno']) assert.ok(ids.includes(id));
    assert.match(await (await fetch(url+'/')).text(),/<main [^>]*data-hub/);
    const people=await Promise.all([1,2,3,4,5,6].map(async n=>({
      cookie:await session(url),window:String(n).repeat(32),name:'骑士'+n
    })));
    const host=people[0];
    await call(url,host.cookie,'create',{game:'missing',name:'错误',size:5},400);
    const {code}=await call(url,host.cookie,'create',{game:'avalon',name:host.name,size:5});
    assert.match(code,/^[0-9]{6}$/);
    const post=(p,method,data={},status=200)=>call(url,p.cookie,method,{code,window:p.window,...data},status);
    for(const p of people.slice(1,4))await post(p,'join',{name:p.name});
    const race=await Promise.all(people.slice(4).map(async p=>{
      const response=await fetch(url+'/api/join',{method:'POST',headers:{
        origin:url,cookie:p.cookie,'content-type':'application/json'},body:JSON.stringify({code,name:p.name})});
      return {p,body:await response.json(),status:response.status};
    }));
    assert.deepEqual(race.map(x=>x.status).sort(),[200,400]);
    const seated=race.find(x=>x.status===200);
    assert.equal(seated.body.me,5);
    assert.equal((await post(seated.p,'join',{name:'换名'})).me,5);
    const users=[...people.slice(0,4),seated.p];
    for(const p of users)readers.push((await connect(url,p.cookie,code,p.window)).reader);
    let r=await post(host,'recover');
    async function act(seat,type,data={}){
      r=await post(users[seat-1],'act',{stage:r.stage,type,...data});
      if(r.phase!=='end')assert.doesNotMatch(JSON.stringify(r),/"(role|hints|notes|cards|key|failures|marks)":/);
    }
    await Promise.all(users.map(p=>post(p,'act',{stage:r.stage,type:'ready',ready:true})));
    await act(1,'start');
    const gameId=r.gameId;
    const cards=await Promise.all(users.map(p=>post(p,'identity',{gameId})));
    const killer=cards.findIndex(x=>x.role==='assassin')+1;
    const merlin=cards.findIndex(x=>x.role==='merlin')+1;
    for(let n=1;n<=5;n++)await act(n,'confirm');
    for(const team of [[1,2],[1,2,3],[1,2]]){
      for(let n=0;n<5;n++)await act(r.floor.seat,'passMic');
      await act(r.leader,'propose',{quest:r.quest,team});
      const stage=r.stage;
      const duplicate=await Promise.all([true,false].map(async yes=>{
        const res=await fetch(url+'/api/act',{method:'POST',headers:{
          origin:url,cookie:host.cookie,'content-type':'application/json'},
          body:JSON.stringify({code,stage,window:host.window,type:'vote',yes})});
        return res.status;
      }));
      assert.deepEqual(duplicate.sort(),[200,400]);
      r=await post(host,'recover');
      assert.equal(r.count,1);
      await Promise.all(users.slice(1).map(p=>post(p,'act',{stage,type:'vote',yes:true})));
      r=await post(host,'recover');
      assert.equal(r.phase,'mission');
      const before=r.rev;
      await post(host,'act',{stage,type:'vote',yes:true},400);
      assert.equal((await post(host,'recover')).rev,before);
      for(const seat of team)await act(seat,'mission',{success:true});
    }
    assert.equal(r.phase,'assassin');
    await act(killer,'strike',{target:merlin});
    assert.equal(r.outcome.reason,'hit');
    assert.deepEqual(r.players.map(p=>p.role),cards.map(c=>c.role));
    await act(1,'rematch');
    assert.equal(r.phase,'lobby');
    assert.deepEqual(r.history,[]);
    await post(host,'identity',{gameId},400);
  }finally{await Promise.all(readers.map(r=>r.cancel()));await close()}
});
