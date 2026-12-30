// One live connection per page. A response must still belong to the same connection
// and the same continuous online period before it can carry private data into the UI.
export class RoomClient {
  #window = Array.from(crypto.getRandomValues(new Uint8Array(16)), n => n.toString(16).padStart(2, '0')).join('');
  #feed;
  #generation = 0;
  #pending;
  online = false;

  get busy() { return !!this.#pending; }
  get windowId() { return this.#window; }

  api = async (route, data) => {
    if (['act','identity','listen','voice'].includes(route)) data = {...data, window:this.#window};
    const response = await fetch('/api/' + route, {
      method:data ? 'POST' : 'GET', headers:data ? {'Content-Type':'application/json'} : {},
      body:data ? JSON.stringify(data) : undefined, signal:AbortSignal.timeout(8000)
    });
    const body = await response.json();
    if (!response.ok) throw Object.assign(Error(body.error || '服务暂时不可用，请稍后重试'), {status:response.status});
    return body;
  };

  #invalidate() {
    this.online = false;
    this.#generation++;
    this.#pending = null;
  }

  close() {
    this.#feed?.close();
    this.#feed = null;
    this.#invalidate();
  }

  connect(code, events, replace = '') {
    this.close();
    const params = new URLSearchParams({room:code, window:this.#window});
    if (replace) params.set('replace',replace);
    const feed = this.#feed = new EventSource('/api/events?' + params);
    const on = (name, fn) => feed.addEventListener(name, e => {
      if (this.#feed === feed) fn(e);
    });
    on('message', e => {
      this.online = true;
      events.state(JSON.parse(e.data));
    });
    on('voice', e => { if (this.online) events.voice(e); });
    for (const name of ['occupied','gone','replaced']) on(name, e => {
      this.close();
      events.blocked(name, e.data);
    });
    on('error', () => {
      this.#invalidate();
      events.offline(feed.readyState === EventSource.CLOSED);
    });
  }

  async submit(room, type, fields, success, failure) {
    if (!this.online || this.busy) return;
    const epoch = this.#generation;
    const pending = this.#pending = this.api('act', {code:room.code, stage:room.stage, type, ...fields});
    let result;
    try {
      result = await pending;
    } catch (error) {
      if (epoch === this.#generation) failure(error);
      return;
    } finally {
      if (this.#pending === pending) this.#pending = null;
    }
    if (epoch === this.#generation) success(result);
  }
}
