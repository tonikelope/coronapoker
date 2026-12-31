import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';

const html = fs.readFileSync(new URL('../../modules/coronapoker-gdx/src/main/resources/poker-video-player.html', import.meta.url), 'utf8');
const inline = html.match(/<script>([\s\S]*?)<\/script>/)[1];
const ids = ['ABCDEFGHIJK', 'LMNOPQRSTUV', 'WXYZ0123456'];
const playerCopy = (locale = 'es') => {
  const bundle = fs.readFileSync(new URL('../../src/main/resources/i18n/messages_'
    + locale.replace('-', '_') + '.properties', import.meta.url), 'utf8');
  const labels = Object.fromEntries([...bundle.matchAll(/^gdx\.web\.video_(\w+)=(.*)$/gm)]
    .map(([, key, value]) => [key.replace(/_([a-z])/g, (_, ch) => ch.toUpperCase()), value]));
  return JSON.stringify({locale, labels});
};

/** Executes the shipped player script, with a deterministic clock and YouTube transport. */
function playerPage(options = {}) {
  let now = 0, serial = 0, reloads = 0;
  const timers = new Map(), messages = [], loads = [];
  const budget = options.budget || { attempts: 0 };
  const loadEvents = new Map();
  let primeDocument = Boolean(options.primeDocument);
  const status = { className: '', children: [], _text: '',
    get textContent() { return this._text; },
    set textContent(value) { this._text = value; this.children = []; },
    appendChild(child) { this.children.push(child); } };
  const schedule = (callback, delay, interval = false) => {
    const id = ++serial;
    timers.set(id, { callback, due: now + delay, interval: interval ? delay : 0 });
    return id;
  };
  let native;
  const context = {
    console, document: { readyState: options.readyState || 'complete', getElementById: () => status,
      createElement: tag => ({ tag }), body: { appendChild() {} }, head: { appendChild: script => { context.apiScript = script; } } },
    location: { reload: () => { reloads++; } },
    addEventListener: (type, callback, { once } = {}) => loadEvents.set(callback, { type, once }),
    removeEventListener: (type, callback) => {
      if (loadEvents.get(callback)?.type === type) loadEvents.delete(callback);
    },
    setTimeout: (callback, delay) => schedule(callback, delay),
    clearTimeout: id => timers.delete(id),
    setInterval: (callback, delay) => schedule(callback, delay, true),
    clearInterval: id => timers.delete(id),
    cefQuery: query => {
      messages.push(query.request);
      if (options.bridgeThrows) throw new Error('bridge unavailable');
      if (query.request.startsWith('READY|')) {
        if (options.dropReadyAck) return;
        if (primeDocument) {
          primeDocument = false;
          query.onSuccess('reload');
          return;
        }
      }
      if (query.request.startsWith('RETRY_API|') && options.dropRecoveryAck) return;
      if (query.request.startsWith('DISCOVER|') && options.discovery) {
        query.onSuccess('wait');
        return;
      }
      if (query.request.startsWith('RETRY_API_MANUAL|')) { budget.attempts = 0; query.onSuccess('reload'); }
      else if (query.request.startsWith('RETRY_API|')) query.onSuccess(budget.attempts++ < 1 ? 'reload' : 'stop');
      else query.onSuccess('ok');
    },
    YT: { Player: function(ignored, setup) {
      if (options.constructorThrows) throw new Error('YT construction failed');
      const replacing = !!native;
      native = {
        destroy() { this.destroyed = true; },
        getIframe() { return { contentWindow: this }; },
        setup, state: -1, muted: true, volume: 100, seconds: 17, id: ids[0], plays: 0,
        throwLoad: false, getPlayerState() { return this.state; },
        getCurrentTime() { return this.seconds; }, getVolume() { return this.volume; },
        isMuted() { return this.muted; }, mute() { this.muted = true; },
        unMute() { this.muted = false; }, setVolume(value) { this.volume = value; },
        playVideo() { this.plays++; },
        pauseVideo() { this.emit(2); },
        loadVideoById(value) {
          if (this.throwLoad) throw new Error('load failed');
          this.id = typeof value === 'string' ? value : value.videoId;
          const startSeconds = typeof value === 'string' ? 0 : value.startSeconds;
          if (!options.stalePlaying) {
            this.seconds = startSeconds;
            this.state = -1;
          }
          loads.push({ id: this.id, seconds: startSeconds });
        },
        emit(state) { this.state = state; this.setup.events.onStateChange({ data: state, target: this }); }
      };
      if (replacing) {
        native.id = setup.videoId;
        native.seconds = setup.playerVars.start;
        loads.push({ id: native.id, seconds: native.seconds });
        const target = native;
        schedule(() => setup.events.onReady({ target }), 0);
      }
      return native;
    } }
  };
  context.window = context;
  vm.createContext(context);
  let script = inline;
  const replacements = { VIDEO_IDS: ids.map(id => `'${id}'`).join(','), ORIGIN: 'http://127.0.0.1:10000',
    PLAYER_COPY: playerCopy(options.locale), INITIAL_INDEX: '0', START_SECONDS: String(options.startSeconds ?? 17),
    INITIAL_MUTED: 'true', INITIAL_VOLUME: '100',
    ORDERED_PLAYLIST: String(Boolean(options.ordered)), PLAYLIST_REVISION: '0' };
  for (const [key, value] of Object.entries(replacements)) script = script.replaceAll(`@@${key}@@`, value);
  vm.runInContext(script, context);
  return {
    context, status, messages, loads, budget,
    get native() { return native; }, get reloads() { return reloads; },
    ready() { context.onYouTubeIframeAPIReady(); if (native) native.setup.events.onReady({ target: native }); },
    seek(seconds, source = native, origin = 'https://www.youtube.com') {
      for (const [callback, event] of loadEvents) {
        if (event.type === 'message') callback({ source, origin, data: { coronaSeek: seconds } });
      }
    },
    completeDocument() {
      context.document.readyState = 'complete';
      for (const [callback, event] of loadEvents) {
        if (event.type !== 'load') continue;
        if (event.once) loadEvents.delete(callback);
        callback();
      }
    },
    retry() { assert.equal(status.children.length, 1); status.children[0].onclick(); },
    tick(milliseconds) {
      const until = now + milliseconds;
      while (true) {
        let nextId, next;
        for (const [id, timer] of timers) {
          if (timer.due <= until && (!next || timer.due < next.due)) { nextId = id; next = timer; }
        }
        if (!next) break;
        now = next.due;
        if (next.interval) next.due += next.interval; else timers.delete(nextId);
        next.callback();
      }
      now = until;
    }
  };
}

test('embedded loading messages use the game overlay and clear on playback', () => {
  const page = playerPage();
  const phase = () => page.messages.filter(message => message.startsWith('LOADING|')).at(-1);
  assert.equal(phase(), 'LOADING|connecting');
  assert.equal(page.status.textContent, '');
  page.ready();
  assert.equal(phase(), 'LOADING|video');
  assert.equal(page.status.textContent, '');
  page.native.emit(1);
  assert.equal(phase(), 'LOADING|');
  page.native.emit(3);
  assert.equal(phase(), 'LOADING|');
  assert.equal(page.status.className, 'hidden');
  page.native.state = 1;
  page.tick(750);
  assert.equal(phase(), 'LOADING|');
  assert.equal(page.status.className, 'hidden');
  page.context.coronaSelectRelative(1);
  assert.equal(phase(), 'LOADING|video');
});

test('favorite navigation keeps the saved order across wrap and reports the new playlist revision', () => {
  const page = playerPage({ ordered: true });
  page.ready();
  assert.ok(page.messages.includes('READY|0'));
  page.context.coronaSelectRelative(-1);
  assert.equal(page.loads.at(-1).id, ids[2]);
  page.context.coronaSelectRelative(1);
  assert.equal(page.loads.at(-1).id, ids[0]);
  page.context.coronaReplaceVideos([ids[2], ids[1]], true, 7, 1);
  assert.equal(page.loads.at(-1).id, ids[1]);
  assert.ok(page.messages.includes('INDEX|1:1:7'));
  page.context.coronaSelectRelative(1);
  assert.equal(page.loads.at(-1).id, ids[2]);
  assert.ok(page.messages.includes('INDEX|0:0:7'));
  page.context.coronaReportPosition();
  assert.ok(page.messages.includes('POSITION|0:0:7'));
});

test('discovery extends a playing queue without reloading and keeps previous navigation', () => {
  const qa = playerPage({ discovery: true });
  qa.ready();
  qa.native.emit(1);
  qa.native.unMute();
  qa.native.setVolume(63);
  qa.native.seconds = 42;
  const loads = qa.loads.length;
  const fresh = 'abcdefghijk';
  qa.context.coronaExtendVideos([...ids, fresh], 1, 0);
  assert.equal(qa.loads.length, loads);
  assert.equal(qa.native.seconds, 42);
  qa.context.coronaSelectRelative(1);
  qa.context.coronaSelectRelative(1);
  qa.context.coronaSelectRelative(1);
  assert.equal(qa.native.id, fresh);
  assert.equal(qa.native.muted, false);
  assert.equal(qa.native.volume, 63);
  qa.context.coronaSelectRelative(-1);
  assert.equal(qa.native.id, ids[2]);
});

test('the end waits for more discovery results and advances without replaying an old video', () => {
  const qa = playerPage({ discovery: true });
  qa.ready();
  qa.context.coronaSelectVideo(2);
  qa.native.emit(1); qa.native.emit(0);
  assert.equal(qa.native.id, ids[2]);
  assert.ok(qa.messages.includes('DISCOVER|0'));
  qa.context.coronaExtendVideos([ids[1], ids[2], 'abcdefghijk'], 1, 1);
  assert.equal(qa.native.id, 'abcdefghijk');
  assert.ok(qa.messages.includes('INDEX|2:2:1'));
  qa.context.coronaSelectRelative(1);
  qa.context.coronaDiscoveryUnavailable(1);
  assert.equal(qa.native.id, ids[1]);
});

test('previous can wrap as before, while forward at the end asks for new videos', () => {
  const qa = playerPage({ discovery: true });
  qa.ready();
  qa.context.coronaSelectRelative(-1);
  assert.equal(qa.native.id, ids[2]);
  assert.ok(!qa.messages.some(message => message.startsWith('DISCOVER|')));
  qa.context.coronaSelectRelative(1);
  assert.ok(qa.messages.includes('DISCOVER|0'));
});

test('a hidden player resumes its pending advance without replaying the last video', () => {
  const qa = playerPage({ discovery: true });
  qa.ready();
  qa.context.coronaSelectVideo(2);
  qa.native.emit(1); qa.native.emit(0);
  qa.context.coronaSetActive(false);
  qa.tick(17000);
  const loads = qa.loads.length;
  qa.context.coronaExtendVideos([...ids, 'abcdefghijk'], 1, 2);
  assert.equal(qa.loads.length, loads);
  qa.context.coronaSetActive(true);
  assert.equal(qa.native.id, 'abcdefghijk');
  assert.equal(qa.loads.length, loads + 1);
});

test('an advance still waiting for results requests them again when the player is shown', () => {
  const qa = playerPage({ discovery: true });
  qa.ready();
  qa.context.coronaSelectVideo(2);
  qa.native.emit(1); qa.native.emit(0);
  qa.context.coronaSetActive(false);
  qa.tick(17000);
  qa.context.coronaSetActive(true);
  assert.equal(qa.messages.filter(message => message === 'DISCOVER|0').length, 2);
  qa.context.coronaExtendVideos([...ids, 'abcdefghijk'], 1, 2);
  assert.equal(qa.native.id, 'abcdefghijk');
});

test('a timed-out search can wrap and an obsolete discovery response cannot replace favorites', () => {
  const qa = playerPage({ discovery: true });
  qa.ready();
  qa.context.coronaSelectVideo(2);
  qa.context.coronaSelectRelative(1);
  qa.tick(16000);
  assert.equal(qa.native.id, ids[0]);
  qa.context.coronaReplaceVideos([ids[1], ids[0]], true, 2, 0);
  qa.context.coronaExtendVideos([...ids, 'abcdefghijk'], 1, 0);
  qa.context.coronaSelectRelative(1);
  assert.equal(qa.native.id, ids[0]);
  qa.context.coronaSelectRelative(1);
  assert.equal(qa.native.id, ids[1]);
});

test('a restored position that cannot start retries once without blacklisting the video', () => {
  const page = playerPage(); page.ready(); page.tick(20000);
  assert.deepEqual(page.loads, [{ id: ids[0], seconds: 17 }]);
  assert.ok(page.messages.includes('HEARTBEAT|'), 'The document is alive during the playback stall');
  assert.ok(page.messages.includes('RECOVERY|playback timeout 1 video ' + ids[0]));
  page.tick(41000);
  assert.deepEqual(page.loads, [{ id: ids[0], seconds: 17 }]);
  assert.equal(page.status.className, 'error');
  assert.equal(page.messages.filter(message => message.startsWith('PLAYBACK_STALLED|')).length, 0);
  const count = page.loads.length; page.tick(120000);
  assert.equal(page.loads.length, count, 'Fatal error must not run an endless recovery loop');
  page.retry(); assert.equal(page.loads.length, count + 1);
});

test('API initialization retries only once across documents and supports an explicit retry', () => {
  const budget = { attempts: 0 };
  const first = playerPage({ budget }); first.tick(30000); assert.equal(first.reloads, 1);
  const second = playerPage({ budget }); second.tick(30000);
  assert.equal(second.reloads, 0); assert.equal(second.status.className, 'error');
  second.retry(); assert.equal(second.reloads, 1); assert.equal(budget.attempts, 0);
});

test('failed script download uses the same bounded API recovery', () => {
  const page = playerPage(); page.context.apiScript.onerror();
  assert.equal(page.reloads, 1); page.tick(60000); assert.equal(page.reloads, 1);
});

test('cold priming waits for the document to finish before reloading', () => {
  const page = playerPage({ primeDocument: true, readyState: 'interactive' });
  page.ready();
  assert.equal(page.reloads, 0);
  assert.equal(page.native.plays, 0);
  assert.ok(!page.messages.includes('LOADING|video'));
  page.completeDocument();
  page.tick(5000);
  assert.equal(page.reloads, 1);
  assert.equal(page.native.plays, 0);
});

test('cold priming uses the ready iframe if the document load remains pending', () => {
  const page = playerPage({ primeDocument: true, readyState: 'interactive' });
  page.ready();
  page.tick(3000);
  assert.equal(page.reloads, 0);
  assert.equal(page.native.plays, 1);
  assert.equal(page.native.muted, true);
  assert.ok(page.messages.includes('LOADING|video'));
  page.native.emit(1);
  assert.equal(page.status.className, 'hidden');
  page.completeDocument();
  assert.equal(page.reloads, 0);
});

test('a missing READY acknowledgment cannot remain loading forever', () => {
  const page = playerPage({ dropReadyAck: true }); page.ready(); page.tick(10000);
  assert.equal(page.status.className, 'error'); page.retry(); assert.equal(page.reloads, 1);
});

test('a missing recovery acknowledgment also exposes an explicit retry', () => {
  const page = playerPage({ dropRecoveryAck: true });
  page.tick(40000);
  assert.equal(page.status.className, 'error');
  page.retry();
  assert.equal(page.reloads, 1);
});

test('a modal during the READY handshake resumes its deadline on return', () => {
  const page = playerPage({ dropReadyAck: true }); page.ready();
  page.context.coronaSetActive(false); page.tick(90000);
  assert.notEqual(page.status.className, 'error');
  page.context.coronaSetActive(true); page.tick(10000);
  assert.equal(page.status.className, 'error');
});

test('bridge errors and constructor exceptions produce recoverable errors', () => {
  const bridge = playerPage({ bridgeThrows: true }); bridge.context.apiScript.onerror();
  assert.equal(bridge.status.className, 'error');
  const constructor = playerPage({ constructorThrows: true }); constructor.ready();
  assert.equal(constructor.status.className, 'error'); constructor.retry(); assert.equal(constructor.reloads, 1);
});

test('manually selecting another video cancels the old video deadline', () => {
  const page = playerPage(); page.ready(); page.tick(5000);
  page.context.coronaSelectRelative(1); page.tick(15000);
  assert.equal(page.loads.length, 1); assert.equal(page.loads[0].id, ids[1]);
  page.tick(5000); assert.equal(page.loads[1].id, ids[1]);
});

test('a stale PLAYING state cannot stop the watchdog for the newly selected video', () => {
  const page = playerPage({ stalePlaying: true });
  page.ready();
  page.native.emit(1);
  page.native.seconds = 84;
  page.context.coronaSelectRelative(1);
  page.tick(20000);
  assert.deepEqual(page.loads, [{ id: ids[1], seconds: 0 }, { id: ids[1], seconds: 0 }]);
  assert.ok(page.messages.some(message => message.startsWith('PLAYBACK_STALLED|playback timeout 1')));
});

test('a hidden modal suspends load deadlines and resumes them only when visible', () => {
  const page = playerPage(); page.ready(); page.context.coronaSetActive(false); page.tick(90000);
  assert.equal(page.loads.length, 0); assert.notEqual(page.status.className, 'error');
  page.context.coronaSetActive(true); page.tick(20000); assert.equal(page.loads.length, 1);
});

test('PLAYING without any movement of the media clock triggers recovery', () => {
  const page = playerPage({ startSeconds: 0 });
  page.ready();
  page.native.seconds = 0.05;
  page.native.emit(1);
  page.tick(4000);
  page.native.emit(1);
  page.tick(3999);
  assert.equal(page.loads.length, 0);
  page.tick(1);
  assert.deepEqual(page.loads, [{ id: ids[0], seconds: 0 }]);
  assert.ok(page.messages.some(message => message.startsWith('PLAYBACK_STALLED|playback timeout 1')));
  page.native.seconds = 0.05;
  page.native.emit(1);
  page.tick(8100);
  assert.deepEqual(page.loads, [{ id: ids[0], seconds: 0 }]);
  assert.equal(page.status.className, 'error');
  assert.ok(page.messages.some(message => message.startsWith('RECOVERY|playback timeout 2')));
});

test('actual playback progress clears the first-progress deadline', () => {
  const page = playerPage({ startSeconds: 0 });
  page.ready();
  page.native.seconds = 0.05;
  page.native.emit(1);
  page.tick(1000);
  page.native.seconds = 1.2;
  page.tick(15000);
  assert.equal(page.loads.length, 0);
  assert.ok(page.messages.includes('PROGRESS|index=0 time=1.20'));
});

test('a user pause after playback is not mistaken for a load failure', () => {
  const page = playerPage(); page.ready(); page.native.emit(1); page.native.emit(2); page.tick(180000);
  assert.equal(page.loads.length, 0); assert.equal(page.status.className, 'hidden');
});

test('buffer recovery preserves the current position and chosen audible state', () => {
  const page = playerPage(); page.ready(); page.native.emit(1);
  page.native.unMute(); page.native.seconds = 83; page.tick(750); page.native.emit(3);
  page.tick(7999); assert.equal(page.loads.length, 0);
  page.tick(1); assert.deepEqual(page.loads[0], { id: ids[0], seconds: 83 });
  assert.ok(page.messages.some(message => message.startsWith('RECOVERY|playback timeout 1')));
  assert.ok(!page.messages.some(message => message.startsWith('PLAYBACK_STALLED|')));
  assert.equal(page.native.muted, false); assert.equal(page.native.volume, 100);
});

test('rewinding below the restored position retries at the requested time', () => {
  const page = playerPage(); page.ready(); page.native.emit(1);
  page.native.seconds = 19; page.tick(750);
  page.native.emit(3); page.native.seconds = 4;
  page.tick(4000); page.native.emit(3); page.native.emit(1);
  // The new position first becomes visible at the next 750 ms poll.
  page.tick(4749); assert.deepEqual(page.loads, []);
  page.tick(1);
  assert.deepEqual(page.loads, [{ id: ids[0], seconds: 4 }]);
});

test('a forward jump alone is not proof of playback, even without buffering events', () => {
  const page = playerPage({ startSeconds: 0 }); page.ready();
  page.native.seconds = 0; page.native.emit(1);
  page.native.seconds = 474.35; page.tick(750);
  assert.ok(!page.messages.some(message => message.startsWith('PROGRESS|')));
  page.tick(8000);
  assert.deepEqual(page.loads, [{ id: ids[0], seconds: 474 }]);
});

test('a second seek supersedes the first deadline and a video change cancels both', () => {
  const page = playerPage(); page.ready(); page.native.emit(1);
  page.native.seconds = 19; page.tick(750);
  page.native.seconds = 95; page.native.emit(3); page.tick(7000);
  page.native.seconds = 35; page.native.emit(3); page.tick(7000);
  assert.deepEqual(page.loads, []);
  page.context.coronaSelectRelative(1); page.tick(2000);
  assert.deepEqual(page.loads, [{ id: ids[1], seconds: 0 }]);
});

test('normal progress after a seek or a deliberate pause cancels recovery', () => {
  for (const pause of [false, true]) {
    const page = playerPage(); page.ready(); page.native.emit(1);
    page.native.seconds = 19; page.tick(750);
    page.native.seconds = 4; page.native.emit(3); page.tick(750);
    page.native.emit(pause ? 2 : 1);
    if (!pause) { page.native.seconds = 5.2; page.tick(750); }
    page.tick(20000);
    assert.deepEqual(page.loads, []);
  }
});

test('a late PLAYING after buffering gets one clock check before rebuilding the iframe', () => {
  for (const advances of [true, false]) {
    const page = playerPage(); page.ready();
    const old = page.native;
    old.emit(1); old.seconds = 1260.64; old.emit(3); page.seek(1260.64);
    page.tick(3900); old.emit(1); old.seconds = 1260.71;
    page.tick(100);
    assert.deepEqual(page.loads, []);
    if (advances) old.seconds = 1261.8;
    page.tick(1200);
    assert.deepEqual(page.loads, advances ? [] : [{ id: ids[0], seconds: 1260 }]);
  }
});

test('a new seek cancels a late playback confirmation', () => {
  const page = playerPage(); page.ready();
  const old = page.native;
  old.emit(1); old.seconds = 95; old.emit(3); page.seek(95);
  page.tick(3950); old.emit(1); old.seconds = 95.05; page.tick(50);
  old.seconds = 65; old.emit(3); page.seek(65);
  page.tick(3999); assert.deepEqual(page.loads, []);
  page.tick(1); assert.deepEqual(page.loads, [{ id: ids[0], seconds: 65 }]);
});

test('the last native drag wins over stale API time, including on manual retry', () => {
  const page = playerPage(); page.ready(); const old = page.native;
  old.emit(1); old.unMute(); old.volume = 43;
  old.seconds = 567; old.emit(3); page.seek(567.5); page.tick(3000);
  page.seek(65.49); page.tick(3999);
  assert.deepEqual(page.loads, []);
  assert.ok(page.messages.includes('POSITION|0:65:0'));
  page.tick(1);
  assert.equal(old.destroyed, true);
  assert.deepEqual(page.loads, [{id: ids[0], seconds: 65}]);
  assert.equal(page.native.muted, false); assert.equal(page.native.volume, 43);
  old.emit(0); old.setup.events.onError({data: 150}); page.tick(100);
  page.native.seconds = 0;
  page.native.setup.events.onError({data: 5}); page.tick(60000);
  assert.equal(page.status.className, 'error');
  assert.equal(page.loads.length, 1);
  assert.ok(!page.messages.some(m => m.startsWith('FAILED|')));
  page.retry(); page.tick(0);
  assert.deepEqual(page.loads.at(-1), {id: ids[0], seconds: 65});
  page.native.emit(1); page.native.seconds = 66.5; page.tick(8000);
  assert.equal(page.loads.length, 2);
});

test('media error 5 recovers the same video and a manual next remains available', () => {
  const page = playerPage(); page.ready(); page.native.emit(1); page.seek(72.5);
  page.native.setup.events.onError({ data: 5 }); page.tick(100);
  assert.deepEqual(page.loads, [{id: ids[0], seconds: 72}]);
  page.tick(30000); assert.equal(page.status.className, 'error');
  page.context.coronaSelectRelative(1); page.tick(100);
  assert.equal(page.native.id, ids[1]);
  assert.ok(!page.messages.some(m => m.startsWith('FAILED|')));
});

test('a rewind before the replacement starts supersedes its initial position', () => {
  const page = playerPage(); page.ready(); page.native.emit(1);
  page.seek(153); page.native.emit(3); page.tick(4000);
  assert.deepEqual(page.loads, [{id: ids[0], seconds: 153}]);
  page.seek(4);
  page.native.seconds = 4; page.native.emit(1);
  page.native.seconds = 5.2; page.tick(12000);
  assert.equal(page.status.className, 'hidden');
  assert.ok(page.messages.includes('PROGRESS|index=0 time=5.20'));
  assert.equal(page.loads.length, 1);
});

test('exhausted recovery stops playback behind the retry screen', () => {
  const page = playerPage(); page.ready(); page.native.emit(1);
  page.seek(153); page.native.emit(3); page.tick(4000);
  page.native.emit(1); page.tick(10000);
  assert.equal(page.status.className, 'error');
  assert.equal(page.native.state, 2);
});

test('next during an iframe replacement wins over delayed ready and error callbacks', () => {
  const page = playerPage(); page.ready(); page.native.emit(1);
  page.native.setup.events.onError({data: 5});
  const replacing = page.native;
  page.context.coronaSelectRelative(1);
  replacing.setup.events.onError({data: 150});
  page.tick(100); page.native.emit(1);
  assert.equal(page.native.id, ids[1]);
  assert.equal(page.native.seconds, 0);
  assert.ok(!page.messages.some(m => m.startsWith('FAILED|')));
});

test('a stale end during a drag is ignored but a real end advances once', () => {
  const page = playerPage(); page.ready(); page.native.emit(1);
  page.native.getDuration = () => 600;
  page.seek(50); page.native.emit(0);
  assert.equal(page.loads.length, 0);
  page.native.seconds = 600; page.native.emit(0); page.native.emit(0);
  assert.deepEqual(page.loads, [{id: ids[1], seconds: 0}]);
});

test('ignore stray frame messages and respect a paused seek', () => {
  const page = playerPage(); page.ready(); page.native.emit(1);
  page.seek(400, {}); page.seek(200, page.native, 'https://example.org');
  assert.ok(!page.messages.some(m => m.startsWith('SEEK|')));
  page.native.emit(2); page.seek(9); page.tick(15000);
  assert.equal(page.loads.length, 0);
  page.native.seconds = 9; page.native.emit(1);
  page.native.seconds = 10.1; page.tick(12000);
  assert.equal(page.loads.length, 0);
});

test('embedding errors skip promptly without a stale watchdog retrying the forbidden video', () => {
  const page = playerPage(); page.ready(); page.tick(19950);
  page.native.setup.events.onError({ data: 150 }); page.tick(100);
  assert.equal(page.loads.length, 1); assert.equal(page.loads[0].id, ids[1]);
});

test('autoplay policy failure exposes an explicit retry and keeps mute intact', () => {
  const page = playerPage(); page.ready(); page.native.setup.events.onAutoplayBlocked();
  assert.equal(page.status.className, 'error'); page.tick(60000); assert.equal(page.loads.length, 0);
  page.retry(); assert.equal(page.loads.length, 1); assert.equal(page.native.muted, true);
});

test('a load exception does not disable the retry action', () => {
  const page = playerPage(); page.ready(); page.native.throwLoad = true;
  page.context.coronaSelectRelative(1); assert.equal(page.status.className, 'error');
  page.native.throwLoad = false; page.retry(); assert.equal(page.loads.at(-1).id, ids[1]);
});

test('normal and favorite catalogue replacement retain audio and clear transient failures', () => {
  const page = playerPage(); page.ready(); page.native.emit(1); page.native.unMute(); page.tick(250);
  page.context.coronaReplaceVideos([ids[2]]); assert.equal(page.loads.at(-1).id, ids[2]);
  assert.equal(page.native.muted, false);
  page.native.emit(1); page.context.coronaReplaceVideos(ids); assert.equal(page.loads.at(-1).id, ids[0]);
  assert.equal(page.native.muted, false);
});

test('a native unmute immediately after playback survives a carousel change before the first poll', () => {
  const page = playerPage(); page.ready(); page.native.emit(1); page.native.unMute();
  page.context.coronaSelectRelative(1);
  assert.equal(page.native.muted, false);
});
