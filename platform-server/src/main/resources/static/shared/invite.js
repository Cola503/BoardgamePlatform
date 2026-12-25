import {qr} from '../qr.js';
import {$,btn,esc,modal} from './ui.js';

export function invite(session, room) {
  const origins = session.lan && session.local?.length ? session.local : [location.origin];
  const useLocal = session.public || ['localhost','127.0.0.1'].includes(location.hostname);
  const address = useLocal ? origins[0] : location.origin;
  const hint = session.public ? '打开邀请链接或扫码入座。' : !session.lan
    ? '本机模式只供本机其他浏览器加入。手机联机请用 Play-LAN.cmd 开房。'
    : '同一局域网内打开链接或扫码入座。';
  const voice = room.game === 'avalon' && session.lan && location.protocol === 'http:';
  modal('invite',`<h2>邀请好友</h2><strong class="bigCode">${room.code}</strong>
    <p>${hint}${voice?' 局域网 HTTP 可收听，手机开麦需要受信任的 HTTPS。':''}</p>
    ${origins.length>1?`<select id="origin" aria-label="邀请地址">${origins.map(x=>`<option ${x===address?'selected':''}>${esc(x)}</option>`).join('')}</select>`:''}
    <div id="qrcode"></div><input id="inviteLink" aria-label="邀请链接" readonly>
    ${btn('copy','复制邀请链接','gold full')}`);
  function refresh(base) {
    const link = base + '/r/' + room.code;
    $('#inviteLink').value = link;
    $('#qrcode').innerHTML = qr(link) || '地址过长，请复制邀请链接';
  }
  refresh(address);
  $('#origin')?.addEventListener('change',e => refresh(e.target.value));
  $('[data-do=copy]').onclick = async e => {
    const button = e.currentTarget, input = $('#inviteLink');
    input.select();
    try {
      await navigator.clipboard.writeText(input.value);
      button.textContent = '邀请链接已复制';
    } catch {
      input.focus();
      input.select();
      button.textContent = '链接已选中，请手动复制';
    }
  };
}
