import {test} from 'node:test';
import assert from 'node:assert/strict';
import {join} from 'node:path';
import {withBrowser} from './browser.mjs';
import {target,listen,session,call,streamFor} from './server.mjs';
import {mkdtemp,rm} from 'node:fs/promises';
import {DatabaseSync} from 'node:sqlite';

const click = (p,action) => p.locator('[data-do="'+action+'"]:visible').first().click();
const screenshot = (p, name) => p.screenshot({path:join(target,'screens','ninja-'+name+'.png'), fullPage:true});
const fits = async p => assert.ok(await p.evaluate(()=>document.documentElement.scrollWidth <= innerWidth + 1));

test('忍者之夜 · 大厅、11 席、桌面与手机、轮抽、遮牌、规则与离桌', () => withBrowser(async({open,url})=>{
  const p = await open(1280,840);
  p.on('dialog',dialog=>dialog.accept());
  await p.goto(url);
  await p.click('[data-game=ninja][data-do=read]');
  await p.click('[data-game=ninja][data-part="1"]');
  await p.locator('dialog').getByText('殉道者',{exact:false}).first().waitFor();
  await click(p,'close');
  await screenshot(p,'hub');
  await p.click('[data-game=ninja][data-do=practice]');
  await p.fill('#nick','松墨');
  await p.click('[data-size="11"]');
  await p.click('#setup button[type=submit]');
  await p.waitForSelector('.nj-card');
  assert.equal(await p.locator('[data-chair]').count(),11);
  assert.equal(await p.locator('.nj-card').count(),3);
  await click(p,'njCard');
  await screenshot(p,'desktop');
  for (const [width,height] of [[1280,840],[768,1024],[360,740],[390,844]]) {
    await p.setViewportSize({width,height});
    await fits(p);
  }
  await screenshot(p,'mobile');
  await click(p,'njExpand');
  await fits(p);
  await click(p,'njExpand');
  await click(p,'njHide');
  assert.equal(await p.locator('.nj-card').count(),0);
  await click(p,'njHide');
  await click(p,'njPick');
  await p.getByText('第二选 · 留一弃一').waitFor();
  await click(p,'njCard');
  await click(p,'njPick');
  await p.locator('[data-do=njLock]').waitFor();
  await click(p,'njPanel');
  await p.fill('#text','桌谈草稿');
  await click(p,'njPanel');
  await click(p,'njPanel');
  assert.equal(await p.inputValue('#text'),'桌谈草稿');
  await click(p,'njPanel');
  await click(p,'njLock');
  await p.getByText(/已跳过|号 · 密探|隐士 · 秘密选牌/).first().waitFor();
  await click(p,'home');
  await p.waitForSelector('[data-game=ninja]');
  assert.equal(await p.locator('.nj-private').count(),0);
}));

test('忍者之夜 · 好友房设置、邀请入座、文字桌谈、连接接管和恢复',()=>withBrowser(async({open,url})=>{
  const host=await open(), guest=await open(390,844);
  await host.goto(url);
  await host.click('[data-game=ninja][data-do=create]');
  await host.fill('#nick','松墨');
  await host.click('#setup button[type=submit]');
  await click(host,'njSettings');
  await host.selectOption('#nj-size','4');
  await host.fill('#nj-sync','12');
  await host.check('#nj-voice');
  await click(host,'njSave');
  await host.getByText(/选牌 12 秒/).waitFor();
  await click(host,'invite');
  const invite=await host.inputValue('#inviteLink');
  await click(host,'close');
  await guest.goto(invite);
  await guest.fill('#nick','青禾');
  await guest.click('#join button[type=submit]');
  await guest.waitForSelector('#voiceBar');
  await click(host,'fill');
  await guest.waitForSelector('.member:has-text("电脑")');
  await click(guest,'ready');
  await click(host,'ready');
  await click(host,'start');
  await guest.waitForSelector('.nj-card');
  await click(guest,'njPanel');
  await guest.fill('#text','西边的灯亮了');
  await guest.press('#text','Enter');
  await click(host,'chat');
  await host.locator('#scroll').getByText(/西边的灯亮了/).waitFor();
  await click(host,'njCard');
  await click(host,'njPick');
  await host.getByText(/已留牌/).waitFor();
  const other=await open(1280,840,host.context());
  await other.goto(invite);
  await click(other,'claim');
  await other.getByText(/已留牌/).waitFor();
  await host.getByText('另一窗口已接管座位').waitFor();
  assert.equal(await host.locator('.nj-private').count(),0);
  await other.context().setOffline(true);
  await other.getByText(/已收起私密信息/).waitFor();
  assert.equal(await other.locator('.nj-card').count(),0);
  await other.context().setOffline(false);
  await other.getByText(/已留牌/).waitFor();
  await fits(other);
}));

test('忍者之夜 · 四人同步选牌、撤回、揭示、累计荣誉与再开',()=>withBrowser(async({open,url})=>{
  const pages = await Promise.all([open(),open(360,740),open(768,1024),open()]);
  const host=pages[0], all=fn=>Promise.all(pages.map(fn));
  const phase=title=>all(p=>p.locator('.nj-landscape').getByText(title,{exact:true}).waitFor());
  await host.goto(url);
  await host.click('[data-game=ninja][data-do=create]');
  await host.fill('#nick','青山');
  await host.click('[data-size="4"]');
  await host.click('#setup button[type=submit]');
  await click(host,'invite');
  const invite=await host.inputValue('#inviteLink');
  await click(host,'close');
  for (const [i,p] of pages.entries()) {
    if (i) {
      await p.goto(invite);
      await p.fill('#nick','旅人'+i);
      await p.click('#join button[type=submit]');
    }
  }
  await all(p=>click(p,'ready'));
  await click(host,'start');
  for (let round=1;round<=5;round++) {
    for (const title of ['第一选 · 留一传二','第二选 · 留一弃一']) {
      await phase(title);
      await all(async p=>{await click(p,'njCard');await click(p,'njPick')});
    }
    for (const name of ['密探','隐士','骗徒','盲眼刺客','上忍']) {
      await phase(name+' · 秘密选牌');
      if (name==='密探' && round===1) {
        await click(host,'njLock');
        await click(host,'njUndo');
        await host.waitForSelector('[data-do=njLock]');
      }
      await all(p=>click(p,'njLock'));
    }
    await phase('首脑申报');
    await all(p=>p.waitForSelector('.nj-result',{timeout:16000}));
    await all(fits);
    assert.match(await host.locator('.nj-result strong').innerText(),/完全并列/);
    assert.equal(await host.locator('.nj-award').count(),4);
    if (await host.locator('.nj-winner').count()) {
      await screenshot(host,'end');
      await screenshot(pages[1],'end-mobile');
      const result=await host.locator('.nj-result').innerText();
      for (const p of pages) assert.equal(await p.locator('.nj-result').innerText(),result);
      await click(host,'rematch');
      await all(p=>p.waitForSelector('[data-do=ready]'));
      assert.equal(await host.locator('.nj-private').count(),0);
      assert.equal(await host.locator('.member').count(),4);
      return;
    }
    await click(host,'continue');
  }
  assert.fail('全员连续五轮并列后应已有玩家达到 10 分');
}));

// Seed only this test's disposable snapshot. All moves run through live controls and the normal server.
async function dealFixture(file) {
  const app=await listen(file), users=[];
  try {
    let state;
    for(let n=1;n<=4;n++) {
      const cookie=await session(app.url);
      const window=String(n).repeat(32);
      state= n===1 ? await call(app.url,cookie,'create',{name:'旅人1',game:'ninja',size:4})
        : await call(app.url,cookie,'join',{code:state.code,name:'旅人'+n});
      const stream=await streamFor(app.url,cookie,state.code,window);
      const act=(type,body={})=>call(app.url,cookie,'act',{window,code:state.code,stage:state.stage,type,...body});
      users.push({cookie,stream,act});
    }
    for (const user of users)state=await user.act('ready',{ready:true});
    state=await users[0].act('start');
    return {code:state.code,cookies:users.map(u=>u.cookie)};
  } finally {
    await Promise.all(users.map(u=>u.stream.close()));
    await app.close();
  }
}

test('忍者之夜 · 暗换、掘牌即用、公开、换标记、反杀和首脑逐步联调',async()=>{
  const dir=await mkdtemp(join(target,'ninja-ui-fixture-'));
  const file=join(dir,'table.sqlite');
  try {
    const {code,cookies}=await dealFixture(file);
    const db=new DatabaseSync(file);
    try {
      const row=db.prepare('SELECT snapshot FROM platform_rooms WHERE code=?').get(code);
      const saved=JSON.parse(Buffer.from(row.snapshot));
      const s=saved.state;
      const offers=[[13,25,1],[14,19,2],[16,31,3],[15,33,4]];
      for(let n=1;n<=4;n++) {
        const seat=s.seats[n];
        seat.offer=offers[n-1];
        seat.tokens.push(s.bag.pop());
      }
      s.until=Date.now()+30000;
      db.prepare('UPDATE platform_rooms SET snapshot=? WHERE code=?').run(Buffer.from(JSON.stringify(saved)),code);
    } finally { db.close(); }
    await withBrowser(async({open,url})=>{
      const pages=await Promise.all(cookies.map(async (cookie,i)=>{
        const p=i===2?await open(360,740):await open();
        const key=cookie.indexOf('=');
        await p.context().addCookies([{name:cookie.slice(0,key),value:cookie.slice(key+1),url}]);
        await p.goto(url+'/r/'+code);
        return p;
      }));
      const [a,b,c,d]=pages;
      const all=fn=>Promise.all(pages.map(fn));
      const phase=title=>all(p=>p.locator('.nj-landscape').getByText(title,{exact:true}).waitFor());
      const lock=async(name,play=false)=>{
        await phase(name+' · 秘密选牌');
        await all(async p=>{
          if(play && await p.locator('[data-do=njCard]').count())await click(p,'njCard');
          await click(p,'njLock');
        });
      };
      const seat=(p,n)=>p.locator('[data-do=njSeat][data-seat="'+n+'"]').click();
      for (const title of ['第一选 · 留一传二','第二选 · 留一弃一']) {
        await phase(title);
        await all(async p=>{await click(p,'njCard');await click(p,'njPick')});
      }
      await lock('密探');
      await lock('隐士');
      await lock('骗徒',true);
      await seat(a,2);
      assert.ok(await a.isDisabled('[data-do=njTarget]'));
      await seat(a,4);
      await click(a,'njTarget');
      await a.waitForSelector('[data-do=njYes]');
      assert.match(await a.locator('.nj-intel').innerText(),/2 号当时.*\s+.*4 号当时/);
      assert.equal(await c.locator('.nj-intel').count(),0);
      await screenshot(a,'swap');
      await click(a,'njYes');
      await b.getByText('身份待确认',{exact:true}).waitFor();
      await click(b,'njCard');
      await click(b,'njPlay');
      await seat(b,2);
      await click(b,'njTarget');
      await seat(d,1);
      await click(d,'njTarget');
      await click(d,'njYes');
      await seat(c,1);
      await c.click('[data-do=njToken][data-token="1"]');
      await click(c,'njTarget');
      await c.waitForSelector('[data-do=njYes]');
      await fits(c);
      await screenshot(c,'merchant');
      await click(c,'njYes');
      await lock('盲眼刺客',true);
      await seat(c,4);
      await click(c,'njTarget');
      await d.click('[data-do=njRespond][data-card="31"]');
      await phase('上忍 · 秘密选牌');
      assert.equal(await c.locator('[data-do=njLock]').count(),0);
      await click(b,'njCard');
      await Promise.all([a,b,d].map(p=>click(p,'njLock')));
      await seat(b,2);
      await click(b,'njTarget');
      await click(b,'njNo');
      await phase('首脑申报');
      await click(a,'njYes');
      await a.waitForSelector('.nj-result',{timeout:15000});
      assert.match(await a.locator('.nj-result strong').innerText(),/1 号申报首脑/);
      assert.equal(await a.locator('.nj-award').count(),4);
      const rewards=await a.locator('.nj-private').innerText();
      await a.reload();
      await a.waitForSelector('.nj-result, [data-do=claim], #join');
      assert.ok(await a.locator('.nj-result').count(),await a.locator('main').innerText());
      assert.equal(await a.locator('.nj-private').innerText(),rewards);
    },[],file);
  } finally {
    await rm(dir,{recursive:true,force:true});
  }
});

