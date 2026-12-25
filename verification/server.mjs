import {join} from 'node:path';
import {spawn} from 'node:child_process';
import assert from 'node:assert/strict';
import {fileURLToPath} from 'node:url';

export const target=fileURLToPath(new URL('../platform-server/target/',import.meta.url));
const java=process.env.JAVA_HOME?join(process.env.JAVA_HOME,'bin','java'):'java';
export async function listen(file,options=[],jar=join(target,'boardgame-platform.jar')){
  const child=spawn(java,['-jar',jar,'--server.port=0',
    '--server.address=127.0.0.1','--platform.database='+file,...options],{windowsHide:true,stdio:['ignore','pipe','pipe']});
  const exited=new Promise(resolve=>child.once('exit',resolve));
  const close=async()=>{child.kill();await exited};
  let log='';
  const url=await new Promise((resolve,reject)=>{
    const timer=setTimeout(()=>{child.kill();reject(Error('启动超时\n'+log))},30000);
    child.on('error',err=>{clearTimeout(timer);reject(err)});
    child.on('exit',()=>{clearTimeout(timer);reject(Error('启动失败\n'+log))});
    function read(chunk) {
      log=(log+chunk).slice(-10000);
      const match=log.match(/Tomcat started on port (\d+)/);
      if(match){clearTimeout(timer);resolve('http://127.0.0.1:'+match[1])}
    }
    child.stdout.on('data',read);
    child.stderr.on('data',read);
  });
  return {url,close,logs:()=>log};
}
export async function session(url){
  const response=await fetch(url+'/api/session');
  return response.headers.get('set-cookie').split(';')[0];
}
export async function call(url,cookie,method,data,status=200){
  const response=await fetch(url+'/api/'+method,{method:'POST',
    headers:{origin:url,cookie,'content-type':'application/json'},body:JSON.stringify(data)});
  const body=await response.json();
  assert.equal(response.status,status,method+' '+(body?.error||''));
  return body;
}
export async function connect(url,cookie,code,id,replace=''){
  const res=await fetch(url+'/api/events?room='+code+'&window='+id+'&replace='+replace,
    {headers:{cookie},signal:AbortSignal.timeout(60000)});
  const reader=res.body.getReader(),decoder=new TextDecoder();
  let text='';
  while(!/data: [^\n]*\n\n/.test(text)){
    const {done,value}=await reader.read();
    if(done)break;
    text+=decoder.decode(value,{stream:true});
  }
  return {text,reader,decoder};
}

// Accumulate complete SSE records across arbitrary TCP chunk boundaries.
export async function streamFor(url,cookie,code,window,replace) {
  const {reader,text,decoder}=await connect(url,cookie,code,window,replace);
  let pending=text;
  return {
    close:()=>reader.cancel(),
    async readUntil(predicate) {
      for(;;) {
        while(pending.includes('\n\n')) {
          const n=pending.indexOf('\n\n');
          const frame=pending.slice(0,n);
          pending=pending.slice(n+2);
          const line=frame.split('\n').find(l=>l.startsWith('data: '));
          if(!line) continue;
          if(frame.startsWith('event: ')) return frame;
          const view=JSON.parse(line.slice(6));
          if(predicate(view)) return view;
        }
        const {done,value}=await reader.read();
        assert.ok(!done,'SSE closed before the expected frame');
        pending+=decoder.decode(value,{stream:true});
      }
    }
  };
}
