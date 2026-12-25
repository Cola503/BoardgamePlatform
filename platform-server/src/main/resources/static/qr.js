// Byte mode, version 3-L, one 55+15 codeword block. The invite never leaves this device.
export function matrix(value){
  const bytes=[...new TextEncoder().encode(value)];
  if(bytes.length>53)throw new Error('链接过长');
  const data=[64|(bytes.length>>4)];
  let tail=bytes.length&15;
  for(const b of bytes){data.push((tail<<4)|(b>>4));tail=b&15}
  data.push(tail<<4);
  for(let i=0;data.length<55;i++)data.push(i%2?17:236);
  function mul(a,b){
    let r=0;
    while(b){if(b&1)r^=a;b>>=1;a<<=1;if(a&256)a^=285}
    return r;
  }
  let gen=[1],base=1;
  for(let i=0;i<15;i++){
    const g=[...gen,0];
    gen.forEach((x,j)=>g[j+1]^=mul(x,base));gen=g;base=mul(base,2);
  }
  const ecc=Array(15).fill(0);
  for(const byte of data){
    const k=byte^ecc.shift();ecc.push(0);
    for(let j=0;j<15;j++)ecc[j]^=mul(k,gen[j+1]);
  }
  const bits=[...data,...ecc].flatMap(v=>Array.from({length:8},(_,j)=>v>>(7-j)&1));
  const grid=Array.from({length:29},()=>Array(29).fill(null));
  for(let k=0;k<29;k++)grid[k][6]=grid[6][k]=1-k%2;
  for(const [x,y] of [[3,3],[3,25],[25,3],[22,22]]){
    const small=x===22,rad=small?2:4;
    for(let i=-rad;i<=rad;i++)for(let j=-rad;j<=rad;j++){
      const d=Math.max(Math.abs(i),Math.abs(j));
      if(grid[y+i]&&x+j>=0&&x+j<29)grid[y+i][x+j]=+(small?d!==1:d!==2&&d!==4);
    }
  }
  const fmt=i=>0x77c4>>i&1;
  for(let i=0;i<15;i++){
    if(i<8)grid[i<6?i:i+1][8]=fmt(i);
    else grid[8][i===8?7:14-i]=fmt(i);
    if(i<8)grid[8][28-i]=fmt(i);
    else grid[29-15+i][8]=fmt(i);
  }
  grid[21][8]=1;
  let bit=0,up=true;
  for(let x=28;x>0;x-=2){
    if(x===6)x--;
    for(let k=0;k<29;k++)for(let j=0;j<2;j++){
      const row=up?28-k:k,col=x-j;
      if(grid[row][col]===null)grid[row][col]=(bits[bit++]??0)^+((row+col)%2===0);
    }
    up=!up;
  }
  return grid;
}
export function qr(value){
  if(new TextEncoder().encode(value).length>53)return '';
  const d=matrix(value).map((row,y)=>row.map((b,x)=>b?'M'+x+' '+y+'h1v1h-1Z':'').join('')).join('');
  return `<svg viewBox="-4 -4 37 37" shape-rendering="crispEdges" width="185" height="185" aria-label="邀请二维码"><rect x="-4" y="-4" width="37" height="37" fill="white"/><path fill="#071d26" d="${d}"/></svg>`;
}
