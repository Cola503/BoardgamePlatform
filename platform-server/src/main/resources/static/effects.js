// Each phrase is a sequence of frequency, offset and decay in seconds.
// Selection and submission sounds never encode the private choice.
const phrases={
  enter:[[392,0,.18],[587,.09,.28]],
  ready:[[587,0,.12],[784,.06,.17]],
  reveal:[[294,0,.45],[440,.09,.4],[587,.19,.5],[880,.29,.5]],
  flip:[[660,0,.08],[880,.035,.12]],
  turn:[[392,0,.18],[523,.075,.24]],
  mine:[[523,0,.22],[659,.08,.24],[784,.16,.33]],
  warning:[[784,0,.12],[784,.15,.15]],
  propose:[[330,0,.24],[494,.11,.35]],
  select:[[740,0,.1],[988,.04,.13]],
  submit:[[330,0,.12],[494,.04,.13]],
  vote:[[440,0,.32],[554,.1,.32],[659,.2,.42]],
  denied:[[392,0,.23],[294,.14,.28],[220,.27,.32]],
  mission:[[523,0,.3],[659,.11,.28],[784,.21,.42]],
  success:[[392,0,.4],[494,.1,.4],[587,.2,.4],[784,.3,.55]],
  failure:[[330,0,.34],[311,.14,.32],[196,.29,.48]],
  inspect:[[880,0,.5],[1175,.14,.6],[988,.3,.5]],
  assassin:[[165,0,.55],[156,.23,.48],[110,.44,.65]],
  blue:[[392,0,.5],[494,.12,.46],[587,.24,.48],[784,.4,.72],[988,.48,.62]],
  red:[[196,0,.5],[233,.13,.6],[294,.26,.6],[392,.41,.68],[466,.48,.62]],
  aborted:[[330,0,.35],[247,.2,.42]],
  remind:[[784,0,.18],[659,.13,.25]]
};
export function transition(previous,next){
  if(!previous)return [];
  if(previous.stage===next.stage)return !previous.reminded&&next.reminded?['remind']:[];
  const list=[];
  if(next.results.length>previous.results.length)list.push(next.results.at(-1).success?'success':'failure');
  if(next.history.length>previous.history.length&&!next.history[0].pass)list.push('denied');
  const cue=next.floor?next.floor.seat===next.me?'mine':'turn':
    next.phase==='end'?next.outcome.winner==='蓝'?'blue':'red':
    ({lobby:'enter',discuss:'turn'})[next.phase]||next.phase;
  if(phrases[cue])list.push(cue);
  return list;
}
export function createEffects(){
  let enabled=localStorage.getItem('avalon-effects')!=='off',ctx,master,warned;
  // Resume only inside a gesture, independent of voice chat and its mic gain.
  function unlock(){
    if(!enabled)return;
    try{
      if(!ctx){
        ctx=new AudioContext();
        master=ctx.createGain();
        master.gain.value=.062;
        master.connect(ctx.destination);
      }
      if(ctx.state!=='running')ctx.resume().catch(()=>{});
    }catch{/* A browser without audio still supports all table actions. */}
  }
  function play(id,delay=0){
    if(!enabled||!master||document.hidden||!phrases[id])return;
    const t=ctx.currentTime+delay;
    for(const [hz,offset,length] of phrases[id]){
      const start=t+offset;
      const osc=ctx.createOscillator(),amp=ctx.createGain();
      osc.type=hz<340?'triangle':'sine';
      osc.frequency.value=hz;
      amp.gain.setValueAtTime(0,start);
      amp.gain.linearRampToValueAtTime(.86,start+.009);
      amp.gain.exponentialRampToValueAtTime(.0001,start+length);
      osc.connect(amp).connect(master);
      osc.onended=()=>{osc.disconnect();amp.disconnect()};
      osc.start(start);osc.stop(start+length+.02);
    }
  }
  function toggle(){
    enabled=!enabled;
    localStorage.setItem('avalon-effects',enabled?'on':'off');
    if(!enabled){if(master)master.gain.value=0;ctx?.close().catch(()=>{});ctx=master=null}
    else {unlock();play('enter')}
  }
  return {play,unlock,toggle,get enabled(){return enabled},
    dispose(){ctx?.close().catch(()=>{});ctx=master=null},
    change(prev,next){transition(prev,next).forEach((id,j)=>play(id,j*.62))},
    time(r,sec){
      if(r.floor?.seat===r.me&&sec>0&&sec<=5&&r.stage!==warned){warned=r.stage;play('warning')}
    }
  };
}
