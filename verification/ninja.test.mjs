import {test} from 'node:test';
import assert from 'node:assert/strict';
import {mkdtemp,rm} from 'node:fs/promises';
import {join} from 'node:path';
import {listen,session,call,streamFor,target} from './server.mjs';

const setup = {game:'ninja',name:'一号',size:4,practice:false};
function checkBeforeReveal(view) {
  const {self,...pub} = view;
  assert.equal(pub.game,'ninja');
  assert.doesNotMatch(JSON.stringify(pub),/"(identity|known|hand|offer|locked|tokens|intel|score|discard|bag|done|grave|seen|target|signal|botAt)":/);
  for (const seat of Object.values(pub.seats)) assert.deepEqual(Object.keys(seat).sort(),['alive','count']);
  return self;
}

test('忍者之夜 · 语音权限、窗口私密范围、四人轮抽和关停新建后的存档恢复',async()=>{
  const dir=await mkdtemp(join(target,'ninja-snapshot-'));
  const file=join(dir,'isolated.sqlite');
  const people=[];
  let app;
  const shutdown=async()=>{
    await Promise.all(people.map(p=>p.stream?.close()));
    for(const p of people)p.stream=null;
    await app?.close();
    app=null;
  };
  try {
    app=await listen(file);
    for(let n=1;n<=4;n++) people.push({cookie:await session(app.url),window:String(n).repeat(32)});
    const [host,guest]=people;
    const create=(data,status=200)=>call(app.url,host.cookie,'create',{...setup,...data},status);
    await create({size:3},400);
    await create({size:12},400);
    let state=await create({});
    const {code}=state;
    assert.equal(state.settings.voice,false);
    const attach=async p=>p.stream=await streamFor(app.url,p.cookie,code,p.window);
    for (const [i,p] of people.entries()) {
      p.api=(route,args={},status)=>call(app.url,p.cookie,route,{code,window:p.window,...args},status);
      p.act=(type,args={},status)=>p.api('act',{stage:state.stage,type,...args},status);
      if (i) state=await p.api('join',{name:'客人'+i});
      await attach(p);
    }
    await guest.act('config',{voice:true},400);
    await host.act('config',{sync:7},400);
    await host.api('listen',{enabled:true},400);
    state=await host.act('config',{voice:true,sync:30});
    for(const p of [host,guest]) await p.api('listen',{enabled:true});
    const packet={stage:state.stage,seq:1,pcm:Buffer.alloc(2560,27).toString('base64')};
    await host.api('voice',packet);
    const audio=await guest.stream.readUntil(()=>false);
    assert.ok(audio.startsWith('event: voice') && audio.includes(packet.pcm));
    state=await host.act('config',{voice:false});
    assert.deepEqual(state.listeners,[]);
    await host.api('voice',{...packet,stage:state.stage},400);
    for(const p of people)state=await p.act('ready',{ready:true});
    state=await host.act('start');
    assert.equal(state.phase,'draft');
    assert.equal(state.until-state.since,30000);
    const frames=()=>Promise.all(people.map(p=>p.stream.readUntil(v=>v.rev>=state.rev)));
    const first=(await frames()).map(checkBeforeReveal);
    assert.equal(new Set(first.flatMap(s=>s.offer)).size,12);
    assert.equal(new Set(first.map(s=>s.identity)).size,4);
    assert.equal(checkBeforeReveal(await guest.api('recover')),undefined);
    await host.api('identity',{gameId:state.gameId},400);
    await host.act('pick',{card:first[1].offer[0]},400);
    await guest.act('pick',{card:first[1].offer[0],seat:1},400);
    const stage=state.stage;
    for(const [i,p] of people.entries())state=await p.act('pick',{card:first[i].offer[0]});
    assert.equal(state.draft,2);
    await host.act('pick',{stage,card:state.self.offer[0]},400);
    const second=(await frames()).map(checkBeforeReveal);
    for(const [i,p] of people.entries()) {
      assert.deepEqual(second[i].offer,first[(i+3)%4].offer.slice(1));
      state=await p.act('pick',{card:second[i].offer[0]});
    }
    const hands=(await frames()).map(checkBeforeReveal);
    assert.equal(state.discards,4);
    assert.equal(state.until-state.since,30000);
    for(const [i,me] of hands.entries())assert.deepEqual(me.hand,[first[i].offer[0],second[i].offer[0]]);
    state=await host.act('lock',{cards:[]});
    assert.equal(state.self.undo,true);
    assert.deepEqual(checkBeforeReveal((await frames())[1]),hands[1]);
    await host.act('lock',{cards:[]},400);
    await shutdown();
    app=await listen(file,['--platform.ninja-create-enabled=false']);
    assert.deepEqual((await (await fetch(app.url+'/api/games')).json()).map(g=>g.id),['avalon','uno']);
    await create({},400);
    assert.equal(checkBeforeReveal(await host.api('recover')),undefined);
    await attach(host);
    const restored=await host.stream.readUntil(()=>true);
    assert.equal(restored.gameId,state.gameId);
    assert.equal(restored.stage,state.stage);
    assert.deepEqual(restored.self,state.self);
    state=await host.act('undo');
    assert.equal(state.self.action,'lock');
    assert.equal(state.self.done,false);
  } finally {
    await shutdown();
    await rm(dir,{recursive:true,force:true});
  }
});

