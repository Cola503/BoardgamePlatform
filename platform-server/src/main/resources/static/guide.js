// Computed only from completed, named ballots. Never request the hidden choices.
export function compare(before,after){
  if(![before,after].every(item=>item?.mode==='named'&&item.votes))return null;
  const from=before.team??[],to=after.team??[];
  const changes=after.seats.filter(s=>before.seats.includes(s)&&before.votes[s]!==after.votes[s]);
  return {removed:from.filter(s=>!to.includes(s)),added:to.filter(s=>!from.includes(s)),changes};
}
function choice(v){
  return v===true?'赞成':v===false?'反对':'未参与';
}
export function comparison(before,after){
  const result=compare(before,after);
  if(!result)return '<p>仅能对比两次已结束的记名投票。</p>';
  const seatList=seats=>seats.map(s=>s+' 号').join('、');
  const group=(before.team?.length&&after.team?.length)?
    [result.removed.length?seatList(result.removed)+'离队':'',result.added.length?seatList(result.added)+'加入':''].filter(Boolean).join('，')||'队伍未变':'';
  const changed=result.changes.map(s=>s+' 号从'+choice(before.votes[s])+'改为'+choice(after.votes[s])).join('，')||'共同投票者中无人改票';
  const seats=[...new Set([...before.seats,...after.seats,...before.team??[],...after.team??[]])].sort((a,b)=>a-b);
  const td=(rec,s)=>'<td>'+choice(rec.votes[s])+(rec.team?.includes(s)?'<small>入队</small>':'')+'</td>';
  return `<div class="summary">${group?group+'。':''}${changed}。</div><table class="ledger">
  <thead><tr><th>座号</th><th>第 ${before.round} 次</th><th>第 ${after.round} 次</th></tr></thead>
  <tbody>${seats.map(s=>`<tr class="${result.changes.includes(s)?'focus':''}"><th>${s} 号</th>${td(before,s)}${td(after,s)}</tr>`).join('')}</tbody>
  <tfoot><tr><th>赞成 ∶ 反对</th><td>${before.yes} ∶ ${before.no}</td><td>${after.yes} ∶ ${after.no}</td></tr></tfoot></table>`;
}
import {sizes,redCount,roles,cardArt} from './rules.js';
export function guidePage(n,part){
  const labels=['流程','人数','身份','扩展'];
  const body=[
    `<div class="summary">蓝方完成三次任务并保住梅林即可获胜。红方可通过三次任务失败、同轮连续五次否决，或刺中梅林取胜。</div>
    <p><strong>查看身份</strong>　随时点顶部「我的身份牌」查看自己的牌和线索。请勿展示身份牌、描述卡面或截图。</p>
    <p><strong>轮流发言</strong>　确认身份后，每次组队前从本轮队长开始按座号顺序开麦。本局统一计时，默认每人 60 秒。发言人可以点「发言完毕」提前结束。所有座位依次发言，电脑会播放简短语音。</p>
    <p><strong>队长组队</strong>　所有人发言后，队长按任务人数选人，可以选自己。提交队伍后直接进入表决。</p>
    <p><strong>私人猜测</strong>　名牌旁的问号表示身份未知，点击可标注猜测身份，再点可修改或清除。仅自己可见，本局有效。</p>
    <p><strong>全员投票</strong>　点盾牌赞成或双剑反对，确认前可改选。赞成票严格过半才通过，平票也算否决。否决后顺延一位队长，留在同一轮。通过后清空连续否决数。</p>
    <p><strong>执行任务</strong>　仅队员投任务牌。蓝方只能成功，红方可选成功或失败。通常一张失败牌就会导致任务失败，7 人及以上的任务 4 需要至少两张。只公布成败。</p>
    <p><strong>刺杀</strong>　蓝方三次成功后暂不翻牌。红方公开讨论，蓝方禁言。刺客在牌桌上点有准星的蓝方玩家，可先改选，在气泡内确认后立即结算。</p>`,
    `<div class="hscroll"><table class="ledger sizesTable"><thead><tr><th>人数</th><th>蓝</th><th>红</th>${[1,2,3,4,5].map(k=>'<th>任务'+k+'</th>').join('')}</tr></thead>
    <tbody>${Object.entries(sizes).map(([count,row])=>`<tr class="${Number(count)===n?'focus':''}"><th>${count}</th><td>${count-redCount(count)}</td><td>${redCount(count)}</td>${row.map((k,j)=>'<td>'+k+(j===3&&count>=7?'*':'')+'</td>').join('')}</tr>`).join('')}</tbody></table></div>
    <p>* 至少两张失败牌才会使任务失败。表中的数字表示队伍人数。</p><p>默认配置含梅林、派西维尔、刺客、莫甘娜，7 人起增加莫德雷德，10 人增加奥伯伦。空位由忠臣和爪牙补齐。</p>`,
    Object.entries(roles).map(([role,[name,side,text]])=>`<div class="guideCard">${cardArt(role)}<p><strong class="${side==='蓝'?'blueInk':'redInk'}">${name} · ${side}方</strong><br>${text}</p></div>`).join(''),
    `<h3>湖中仙女</h3><p>首任队长的前一座获得标记。第 2、3、4 次任务结算后，若游戏仍未结束，持有者私下查验另一人的阵营，标记随即转给对方。不能查自己或之前用过标记的人。查验结果仅本人可在「我的身份」中回看。</p>
    <h3>自由任务顺序</h3><p>队长可选择未完成的任务，队伍人数和失败门槛跟随任务编号。任务 1 和 2 都成功后可提前选择任务 5。若比分为 2∶2 且只剩任务 5，自动开放决胜局。</p><p>两项扩展默认关闭，房主可以在等候室设置。</p>`
  ];
  return `<div class="eyebrow">AVALON</div><h2>阿瓦隆规则</h2><div class="choices">${labels.map((s,j)=>`<button data-do="read" data-part="${j}" aria-pressed="${part===j}">${s}</button>`).join('')}</div>${body[part]}
    <p class="source">依据《阿瓦隆规则书》 · 5–10 人</p><button class="subtle" data-do="help">房间与联机说明 →</button>`;
}
