import {btn,esc} from '../../shared/ui.js';

export const colors = {
  red:['红','✦'], yellow:['黄','●'], green:['绿','▲'], blue:['蓝','♦']
};
const actions = {skip:'跳过',reverse:'反转',draw2:'+2',wild:'万能变色',wild4:'万能 +4'};
const symbols = {skip:'⊘',reverse:'⇄',draw2:'+2',wild4:'+4',wild:'<span class="rosette"></span>'};

export const colorName = color => color ? colors[color][0]+'色' : '待选色';
export const name = card => (card.color ? colorName(card.color)+' ' : '') + (card.value ?? actions[card.kind]);

export function face(card) {
  const [label, shape] = colors[card.color] || ['万','<span class="rosette"></span>'];
  const under = card.value===6||card.value===9;
  return `<span class="face ${card.color || 'wild'}" role="img" aria-label="${name(card)}">
    <span class="pip">${shape}</span><b class="${under?'under':''}">${card.value ?? symbols[card.kind]}</b>
    <small>${label}${['skip','reverse'].includes(card.kind)?actions[card.kind]:''}</small></span>`;
}

export function handView(self, selected) {
  return self.hand.map((card,index)=>{
    const allowed = self.playableIds.includes(card.id);
    const drawn = card.id === self.drawnId;
    const description = name(card)+(drawn?'，刚摸到':'')+(allowed?'，可以出':'，当前不能出');
    return btn('card',face(card)+(drawn?'<em>刚摸到</em>':''),'playingCard '+(allowed?'possible':'locked'),
      `data-index="${index}" aria-label="${esc(description)}" aria-pressed="${selected===card.id}"`);
  }).join('');
}

export function colorOptions() {
  return Object.entries(colors).map(([key,[label,shape]])=>btn('color',
    `<b class="ink-${key}">${shape}</b>${label}色`,'line',`data-color="${key}" aria-pressed="false"`)).join('');
}
