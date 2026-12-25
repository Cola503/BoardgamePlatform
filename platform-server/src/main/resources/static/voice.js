// Audio is transient. Keep microphone tracks, playback and network traffic
// separate from the room renderer, which rerenders on game events.
const micIcon=`<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"><rect x="8.5" y="2" width="7" height="13" rx="3.5"/><path d="M5 11a7 7 0 0 0 14 0M12 18v4M8 22h8"/></svg>`;
const muted=micIcon.replace('</svg>','<path d="M3 3l18 18"/></svg>');
const wave='<span class="soundWave" aria-hidden="true"><i></i><i></i><i></i><i></i><i></i></span>';
const stopStream=stream=>stream?.getTracks().forEach(t=>t.stop());
const allowed=()=>window.isSecureContext&&navigator.mediaDevices?.getUserMedia&&window.AudioWorkletNode;
const button=(action,text,cls='',off=false)=>`<button type="button" data-do="${action}" class="voiceBtn ${cls}" ${off?'disabled':''}>${text}</button>`;

export function createVoice({get,api,notify,now,signal}){
  let ctx,loaded,stream,source,micGain,worklet,mixer,joining=false,opening=false;
  let autoMic=false,lastTurn=null,optedOut=false;
  const outputs=new Map();
  // One independent playback gain per remote seat, one input gain before encoding.
  // Keep these levels on the current device. They never become game state.
  function key(id){
    return id==='mic'?'avalon-input':'avalon-volume-'+get().code+'-'+id;
  }
  function level(id){
    const v=Number(sessionStorage.getItem(key(id))??100);
    return Number.isFinite(v)&&v>=0&&v<=200?v:100;
  }
  function setLevel(id,value){
    const v=Math.min(200,Math.max(0,Number(value)));
    sessionStorage.setItem(key(id),String(v));
    const node=id==='mic'?micGain:outputs.get(Number(id));
    if(node)node.gain.value=v/100;
    if(id==='mic')updateMeters();
  }
  function output(seat){
    if(!outputs.has(seat)){
      const gain=ctx.createGain();
      gain.gain.value=level(seat)/100;
      gain.connect(mixer);
      outputs.set(seat,gain);
    }
    return outputs.get(seat);
  }
  let listening=false,epoch=0,ticket=0,seq=0,pending=0,timer;
  let recording=null,playedStage=null;
  // Load only the bundled computer voices. Never capture or save a human voice here.
  function loadRemarks(){
    if(!recording){
      const device=ctx;
      recording=fetch('/bot-voice.wav').then(res=>{
        if(!res.ok)throw Error();
        return res.arrayBuffer();
      }).then(data=>device.decodeAudioData(data)).catch(()=>{
        if(ctx===device)recording=null;
        return null;
      });
    }
    return recording;
  }
  async function computerSpeech(r){
    if(!listening||!ctx||document.hidden||playedStage===r.stage)return;
    const id=epoch,{seat,clip}=r.floor;
    playedStage=r.stage;
    const buffer=await loadRemarks();
    if(id!==epoch||document.hidden||get()?.stage!==r.stage||!listening)return;
    if(!buffer){notify('未能加载电脑语音，可查看发言字幕');return}
    const remaining=(r.floor.passAt-now())/1000;
    if(remaining<=0)return;
    const duration=Math.min(remaining,clip.seconds);
    const node=ctx.createBufferSource();
    node.buffer=buffer;node.connect(output(seat));
    node.onended=()=>{
      active.delete(node);node.disconnect();
      talkers.delete(seat);updateMeters();
    };
    node.start(0,clip.offset+clip.seconds-duration,duration);
    active.add(node);
    talkers.set(seat,performance.now()+duration*1000);
    updateMeters();
  }
  const playout=new Map(),active=new Set(),talkers=new Map();
  function canSend(){
    const r=get();
    return r?.canTransmit&&(!r.floor||r.floor.until>now());
  }
  function silence(){
    for(const node of active){node.onended=null;node.stop();node.disconnect()}
    active.clear();playedStage=null;playout.clear();talkers.clear();clearTimeout(timer);
  }
  function mute(){
    ticket++;opening=false;
    if(worklet){worklet.port.onmessage=null;worklet.disconnect();worklet.port.close()}
    source?.disconnect();micGain?.disconnect();stopStream(stream);stream=source=micGain=worklet=null;
    if(get())talkers.delete(get().me);
    render();
  }
  function changeStage(){
    mute();silence();
  }
  function reset(){
    epoch++;joining=listening=autoMic=optedOut=false;lastTurn=null;
    for(const node of outputs.values())node.disconnect();
    outputs.clear();
    changeStage();
    ctx?.close().catch(()=>{});ctx=loaded=mixer=recording=null;
    render();
  }
  async function join(){
    if(joining||listening||!get())return;
    optedOut=false;
    const n=++epoch,code=get().code;
    joining=true;render();
    try{
      ctx=new AudioContext({latencyHint:'interactive'});
      mixer=ctx.createDynamicsCompressor();
      mixer.connect(ctx.destination);
      await ctx.resume();
      if(n!==epoch)return;
      if(!get()?.practice)await api('listen',{code,enabled:true});
      if(n!==epoch)return;
      listening=true;joining=false;render();onState();
    }catch{
      if(n===epoch){reset();notify('语音连接失败，请检查浏览器声音权限和网络')}
    }
  }
  function leave(){
    const code=get()?.code,practice=get()?.practice;
    reset();optedOut=true;
    if(code&&!practice)api('listen',{code,enabled:false}).catch(()=>{});
  }
  function updateMeters(){
    const t=performance.now();
    for(const [seat,until] of talkers)if(t>until)talkers.delete(seat);
    for(const bar of document.querySelectorAll('.signal i')){
      const seat=bar.id==='signal-mic'?get()?.me:Number(bar.id.slice(7));
      if(!talkers.has(seat))bar.style.transform='scaleX(0)';
    }
    const names=[...talkers.keys()].sort((a,b)=>a-b).map(s=>s+' 号');
    const readout=document.getElementById('talking');
    if(readout){
      const text=stream&&micGain?.gain.value===0?'麦克风音量为 0':names.length?names.join('、')+' 正在说话':stream?'麦克风已开启':get()?.practice?'麦克风已关闭':'正在收听';
      if(readout.textContent!==text)readout.textContent=text;
      readout.parentElement.classList.toggle('sounding',!!names.length);
    }
    for(const card of document.querySelectorAll('[data-chair]')){
      card.classList.toggle('talking',talkers.has(Number(card.dataset.chair)));
    }
    clearTimeout(timer);
    if(talkers.size)timer=setTimeout(updateMeters,310);
  }
  function meter(seat,samples){
    let sum=0;
    for(let j=0;j<samples.length;j+=4)sum+=samples[j]*samples[j];
    const levelBar=document.getElementById('signal-'+(seat===get()?.me?'mic':seat));
    if(levelBar){
      const gain=outputs.get(seat)?.gain.value??1;
      const power=Math.sqrt(sum*4/samples.length)*gain;
      levelBar.style.transform='scaleX('+Math.min(1,power/8500)+')';
    }
    if(sum>samples.length/4*160*160){
      const newSpeaker=!talkers.has(seat);
      talkers.set(seat,performance.now()+285);
      if(newSpeaker)updateMeters();
    }
  }
  function send(buffer,id){
    if(id!==ticket||!stream||!listening||!canSend())return;
    const r=get();
    meter(r.me,new Int16Array(buffer));
    if(r.practice||pending>=3)return;
    pending++;
    const pcm=btoa(String.fromCharCode(...new Uint8Array(buffer)));
    api('voice',{code:r.code,stage:r.stage,pcm,seq:++seq}).catch(()=>{
      if(id!==ticket)return;
      mute();notify('语音发送中断，已关闭麦克风');
    }).finally(()=>pending--);
  }
  async function open(){
    if(!listening||!canSend()||stream||opening||!allowed())return;
    const id=++ticket,device=ctx;
    let local;
    opening=true;render();
    try{
      await device.resume();
      if(id!==ticket)return;
      loaded??=device.audioWorklet.addModule('/capture.js');
      await loaded;
      if(id!==ticket||!canSend())return;
      local=await navigator.mediaDevices.getUserMedia({audio:{channelCount:1,echoCancellation:true,noiseSuppression:true,autoGainControl:false},video:false});
      // The permission prompt may outlive a turn, room or window takeover.
      if(id!==ticket||!canSend()||document.hidden){stopStream(local);return}
      stream=local;
      const track=stream.getAudioTracks()[0];
      track.onended=()=>{if(id===ticket){mute();notify('麦克风已断开')}};
      source=device.createMediaStreamSource(stream);
      worklet=new AudioWorkletNode(device,'avalon-capture',{numberOfInputs:1,numberOfOutputs:1,channelCount:1,channelCountMode:'explicit'});
      worklet.port.onmessage=event=>send(event.data,id);
      micGain=device.createGain();
      micGain.gain.value=level('mic')/100;
      source.connect(micGain).connect(worklet);
      worklet.connect(device.destination);
    }catch(err){
      stopStream(local);
      if(id!==ticket)return;
      loaded=null;autoMic=false;mute();
      notify(err.name==='NotAllowedError'?'未获麦克风权限，可在浏览器网站设置中允许后重试':err.name==='NotFoundError'?'未找到麦克风，仍可收听':'未能开启麦克风，请检查设备或换用新版浏览器');
    }finally{
      if(id===ticket){opening=false;render()}
    }
  }
  function receive(event){
    if(!listening||!ctx||ctx.state!=='running'||!get())return;
    const {stage,seat,pcm,seq}=JSON.parse(event.data),r=get();
    if(stage!==r.stage||seat===r.me||r.floor&&(seat!==r.floor.seat||now()>=r.floor.until))return;
    if(!r.players.some(p=>!p.bot&&p.seat===seat))return;
    const prev=playout.get(seat);
    const time=ctx.currentTime;
    if(prev&&prev.seq>=seq&&time<prev.end+.3)return;
    const samples=new Int16Array(Uint8Array.from(atob(pcm),x=>x.charCodeAt(0)).buffer);
    const buffer=ctx.createBuffer(1,samples.length,16000);
    const channel=buffer.getChannelData(0);
    for(let j=0;j<samples.length;j++)channel[j]=samples[j]/32768;
    let start=prev?.end??0;
    if(start-time>.32)return;
    if(start<time)start=time+.075;
    const out=ctx.createBufferSource();out.buffer=buffer;out.connect(output(seat));
    active.add(out);out.onended=()=>{active.delete(out);out.disconnect()};
    out.start(start);playout.set(seat,{seq,end:start+buffer.duration});meter(seat,samples);
  }
  function render(){
    const box=document.getElementById('voiceBar'),r=get();
    if(!box||!r)return;
    const joined=r.listeners?.length||0;
    const mine=r.floor?.seat===r.me,solo=r.practice;
    const info=!allowed()?'开麦需 HTTPS 或电脑语音入口':solo?'电脑语音 · 你的麦克风仅本地试音':autoMic?'轮到你时自动开麦':!listening?'加入后先收听，开麦时才采集声音':'';
    const micText=stream?micIcon+'关麦':opening?'取消开麦':!allowed()?'仅收听':muted+(mine?'开麦发言':'开麦');
    const micButton=button('mic',micText,stream?'live':'',joining||!allowed()||!canSend());
    const status=listening?wave+'<b id="talking">正在收听</b>':micIcon+'<b>'+(solo?'单人试麦':'房间语音')+'</b>';
    box.innerHTML=`<div class="voiceInfo"><span class="voiceStatus">${status}${solo?'':'<small>'+joined+' 人收听</small>'}</span>
      ${info?'<small>'+info+'</small>':''}</div>
      <div class="voiceControls">
      ${!listening?button('listen',joining?'连接中…':solo?'收听电脑':'加入语音','',joining):''}
      ${listening&&canSend()&&!mine?micButton:''}
      ${button('volume','音量设置')}
      ${listening?button('leaveVoice',solo?'停止收听':'退出语音','quiet'):''}</div>`;
    const slot=document.getElementById('turnMic');
    if(slot)slot.innerHTML=micButton;
    updateMeters();
  }
  function onState(){
    const r=get();
    if(listening&&r?.players.some(p=>p.bot))loadRemarks();
    if(r?.floor?.clip){computerSpeech(r);return}
    if(!r?.floor||r.floor.seat!==r.me||lastTurn===r.stage)return;
    lastTurn=r.stage;
    if(autoMic&&listening&&!document.hidden&&canSend())open();
  }
  async function toggleMic(){
    if(stream||opening){mute();return}
    if(!canSend()||joining||!allowed())return;
    const stage=get().stage;
    if(!listening)await join();
    if(get()?.stage===stage&&!document.hidden)await open();
  }
  function command(a){
    if(a==='listen')join();
    if(a==='leaveVoice')leave();
    if(a==='mic')toggleMic();
  }
  function setAuto(enabled){
    autoMic=enabled;
    if(enabled&&!listening)join();
    else render();
  }
  document.addEventListener('visibilitychange',()=>{
    if(document.hidden){mute();silence()}
    else if(listening)ctx?.resume().then(onState).catch(()=>{});
  },{signal});
  window.addEventListener('pagehide',reset,{signal});
  return {command,receive,reset,changeStage,render,mute,onState,level,setLevel,setAuto,
    get auto(){return autoMic},get available(){return !!allowed()},
    get joinOnReady(){return !optedOut&&!joining&&!listening}};
}
