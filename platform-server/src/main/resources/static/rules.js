// Shared public constants. No assigned roles, observations or ballots live here.
export const sizes={
  5:[2,3,2,3,3],6:[2,3,4,3,4],7:[2,3,3,4,4],
  8:[3,4,4,5,5],9:[3,4,4,5,5],10:[3,4,4,5,5]
};
export const redCount=n=>n<=6?2:n<=9?3:4;
export const threshold=(n,q)=>n>=7&&q===4?2:1;
export const roles={
  merlin:   ['梅林','蓝','看到除莫德雷德、奥伯伦以外的红方。请引导队伍，并隐藏自己。','MERLIN'],
  percival: ['派西维尔','蓝','看到梅林与在场的莫甘娜，不知道谁是真梅林。保护梅林免遭刺杀。','PERCIVAL'],
  loyal:    ['亚瑟的忠臣','蓝','没有初始线索。结合提名、表决和任务结果寻找可信的队友。','LOYAL SERVANT'],
  assassin: ['刺客','红','与除奥伯伦以外的红方互认。蓝方成功三次后，你有一次刺杀梅林的机会。','ASSASSIN'],
  morgana:  ['莫甘娜','红','与除奥伯伦以外的红方互认。你也会出现在派西维尔的梅林候选中。','MORGANA'],
  mordred:  ['莫德雷德','红','与除奥伯伦以外的红方互认。梅林看不到你。','MORDRED'],
  oberon:   ['奥伯伦','红','你不认识其他红方。其他红方和梅林在开局时也看不到你。','OBERON'],
  minion:   ['爪牙','红','与除奥伯伦以外的红方互认。你可以出成功牌掩护队友。','MINION']
};
export const isRed=role=>roles[role]?.[1]==='红';
// Original left-to-right order on pages 2 and 3 of the supplied rulebook.
const sheets=[['merlin','percival','loyal'],['assassin','morgana','mordred','oberon','minion']];
export function cardArt(role){
  if(!Object.hasOwn(roles,role))return '';
  const red=isRed(role),sheet=sheets[+red];
  const x=sheet.indexOf(role)*100/(sheet.length-1);
  return `<span role="img" aria-label="${roles[role][0]}身份牌" class="cardArt ${red?'redCard':'blueCard'}" style="background-position:${x}% center"></span>`;
}
export const recommended=n=>({
  percival:true,morgana:true,mordred:n>=7,oberon:n===10,lady:false,free:false
});
export const options=['percival','morgana','mordred','oberon','lady','free'];
export function deck(n,opts){
  const blue=['merlin'],red=['assassin'];
  for(const id of options.slice(0,4))if(opts[id])(isRed(id)?red:blue).push(id);
  if(red.length>redCount(n))throw Error('红方席位不足，请减少特殊角色');
  if(n===5&&opts.percival&&!opts.morgana&&!opts.mordred)throw Error('5 人局启用派西维尔时须包含莫甘娜或莫德雷德');
  while(red.length<redCount(n))red.push('minion');
  while(blue.length<n-red.length)blue.push('loyal');
  return [...blue,...red];
}
export const reasons={
  denied:'同一轮连续五次组队未通过',fail:'三次任务失败',
  hit:'刺客找到了梅林',safe:'梅林躲过了刺杀'
};
