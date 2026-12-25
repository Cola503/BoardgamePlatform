import {icon} from '../art.js';
export const $ = s => document.querySelector(s);
export const page = $('#page'), popup = $('#popup');
export const esc = s => String(s).replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;').replaceAll('"','&quot;').replaceAll("'","&#39;");
export const btn = (action,label,cls='',attrs='') =>
  `<button type="button" data-do="${action}" class="${cls}" ${attrs}>${label}</button>`;
export const avatar = p => `<span class="portrait tint${(p.seat-1)%5}" aria-hidden="true">${esc([...p.name][0])}</span>`;
let timer;
export function say(text) {
  $('#toast').textContent = text;
  $('#toast').classList.add('on');
  clearTimeout(timer);
  timer = setTimeout(() => $('#toast').classList.remove('on'), 3500);
}
export function message(error) {
  say(error.name === 'TimeoutError' || error instanceof TypeError ? '连接中断，请检查网络后重试' : error.message);
}
export function conceal() {
  if (popup.open) popup.close();
  popup.replaceChildren();
  delete popup.dataset.kind;
  delete popup.dataset.game;
}
export function modal(kind,html) {
  const cardOpen = !$('#myCard').hidden;
  const role = document.body.dataset.table === 'avalon' ? btn('role',icon('card',16)+' 查看我的身份牌','subtle modalCardLink') : '';
  popup.dataset.kind = kind;
  popup.innerHTML = btn('close',icon('close'),'icon close','aria-label="关闭"') + html + role;
  if (!popup.open) cardOpen ? popup.show() : popup.showModal();
  if (cardOpen) popup.scrollIntoView({block:'nearest'});
  popup.scrollTop = 0;
}
export function header(title, name, help = false) {
  $('#crumb').textContent = title;
  $('#crumb').dataset.label = title.split('　')[0];
  $('#rules').textContent = help ? '如何加入' : '规则速查';
  $('#who').innerHTML = name ? avatar({name,seat:1}) + esc(name) : '';
  document.title = title + ' · 圆桌游馆';
}
