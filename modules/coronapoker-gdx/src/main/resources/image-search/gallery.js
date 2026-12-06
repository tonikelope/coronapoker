(() => {
  'use strict';

  const {locale, labels} = window.coronaCopy;
  const number = new Intl.NumberFormat(locale);
  const format = (pattern, ...values) => pattern.replace(/\{(\d+)\}/g, (_, index) => values[index]);
  const copy = {
    ...labels,
    receive: on => format(labels.receive, on ? labels.yes : labels.no),
    confirmPurge: size => format(labels.confirmPurge, size),
    cachePurged: size => format(labels.cachePurged, size),
    removeSearch: term => format(labels.removeSearch, term),
    retryAfter: seconds => format(labels.retryAfter, number.format(seconds))
  };

  document.documentElement.lang = locale;
  const el = id => document.getElementById(id);
  const input = el('query');
  const submit = el('submit');
  const results = el('results');
  const localResults = el('local-results');
  const localTab = el('local-tab');
  const clearSearch = el('clear-search');
  const searchView = el('search-view');
  const historyTabs = el('search-history');
  const purgeCache = el('purge-search-cache');
  const purgeConfirm = el('search-cache-confirm');
  const purgeConfirmButton = el('confirm-search-cache');
  const purgeStatus = el('search-cache-status');
  const sizeFormat = new Intl.NumberFormat(locale, {maximumFractionDigits: 2});
  const searchPositions = new Map();
  let searchTabs = [];
  let searching = false;
  let loadingMore = null;
  let providerWaitUntil = 0;
  let providerWaitTimer = null;
  let searchSequence = 0;
  let viewVersion = -1;
  let searchResult = null;
  let searchLoadError = null;
  let gallery;
  let drawnRevision;
  let refreshSequence = 0;
  let purgeSizeRequest = 0;
  let purgeStatusTimer;

  function query(request) {
    return new Promise((resolve, reject) => window.cefQuery({
      request, onSuccess: resolve, onFailure: (code, reason) => reject({code, reason})
    }));
  }

  function providerMessage(error) {
    const wait = error?.code === 429 ? error.reason?.match(/^(unusual-traffic|rate-limit|retry-after):(\d+)$/) : null;
    if (wait) pauseProvider(Number(wait[2]));
    if (wait?.[1] === 'unusual-traffic' || error?.reason === 'unusual-traffic') {
      return [copy.unusual, copy.unusualDetail];
    }
    if (error?.code === 429) return [copy.limited, copy.limitedDetail];
    if (error?.code === 412) return [copy.consent, copy.consentDetail];
    return null;
  }

  function providerWait() {
    return Math.max(0, Math.ceil((providerWaitUntil - Date.now()) / 1000));
  }

  function pauseProvider(seconds) {
    if (!Number.isFinite(seconds) || seconds <= 0) return;
    providerWaitUntil = Math.max(providerWaitUntil, Date.now() + seconds * 1000);
    if (providerWaitTimer === null) providerWaitTimer = setInterval(updateSearchControls, 1000);
    updateSearchControls();
  }

  function showSearch(show) {
    localTab.setAttribute('aria-pressed', !show);
    el('search-tab').setAttribute('aria-pressed', show);
    el('local').hidden = show;
    el('local-controls').hidden = show;
    el('search-controls').hidden = !show;
    searchView.hidden = !show;
    el('clear-confirm').hidden = true;
    closePurgeConfirmation();
    if (show) {
      input.focus();
      refreshSavedResults();
      requestAnimationFrame(loadIfNearEnd);
    } else refreshLocalGallery();
  }

  function searchStatus(title, detail = '') {
    el('status-title').textContent = title;
    el('status-detail').textContent = detail;
    el('status').hidden = false;
    results.hidden = true;
    el('search-more-status').hidden = true;
  }

  function closePurgeConfirmation() {
    purgeSizeRequest++;
    purgeConfirm.hidden = true;
    purgeCache.hidden = false;
  }

  function formatCacheSize(bytes) {
    if (bytes > 0 && bytes < 10_000) return '<' + sizeFormat.format(0.01) + ' MB';
    return sizeFormat.format(bytes / 1_000_000) + ' MB';
  }

  function setPurgeStatus(message, dismiss = false) {
    clearTimeout(purgeStatusTimer);
    purgeStatus.textContent = message;
    if (dismiss) {
      purgeStatusTimer = setTimeout(() => { purgeStatus.textContent = ''; }, 4_000);
    }
  }

  function imagePreview() {
    const frame = document.createElement('div');
    const send = document.createElement('button');
    const preview = document.createElement('div');
    const image = document.createElement('img');
    frame.className = 'media-frame';
    send.type = 'button';
    send.className = 'media-send';
    send.setAttribute('aria-label', copy.sendImage);
    preview.className = 'preview';
    image.alt = '';
    image.decoding = 'async';
    image.addEventListener('error', () => image.remove(), {once: true});
    const fallback = el('local-empty').querySelector('svg').cloneNode(true);
    preview.append(fallback, image);
    send.append(preview);
    frame.append(send);
    return {frame, send, preview, image};
  }

  function imageStatus(preview) {
    const status = document.createElement('span');
    status.className = 'image-status';
    status.setAttribute('role', 'status');
    status.hidden = true;
    preview.append(status);
    return status;
  }

  function fitImage(image, frame, ratioProperty = '--preview-ratio') {
    image.addEventListener('load', () => {
      frame.style.setProperty(ratioProperty, image.naturalWidth / image.naturalHeight);
    }, {once: true});
  }

  const searchPreviews = new IntersectionObserver((entries, observer) => {
    for (const entry of entries) {
      if (!entry.isIntersecting || !entry.target.isConnected) continue;
      observer.unobserve(entry.target);
      const image = entry.target.querySelector('img[data-thumbnail]');
      if (!image) continue;
      image.src = image.dataset.thumbnail;
      delete image.dataset.thumbnail;
    }
  }, {root: el('content')});

  const searchAnimations = new IntersectionObserver(entries => {
    for (const entry of entries) {
      entry.target.showAnimation(entry.target.isConnected && entry.isIntersecting &&
        entry.intersectionRatio > .05);
    }
  }, {root: el('content'), threshold: .05});

  const pendingAnimations = new Set();
  const maxConcurrentAnimations = 2;
  let activeAnimations = 0;

  function loadVisibleAnimations() {
    while (!searchView.hidden && activeAnimations < maxConcurrentAnimations && pendingAnimations.size) {
      const start = pendingAnimations.values().next().value;
      pendingAnimations.delete(start);
      start();
    }
  }

  function animatedPreview(card, frame, preview, batch, index) {
    const motion = document.createElement('img');
    motion.className = 'motion';
    motion.alt = '';
    motion.decoding = 'async';
    motion.hidden = true;
    fitImage(motion, frame, '--animation-ratio');
    preview.append(motion);
    let visible = false;
    let ready = false;
    let failed = false;
    let loading = false;
    let timer;
    const start = () => {
      if (!card.isConnected || !visible) return;
      loading = true;
      activeAnimations++;
      motion.src = 'search-preview/' + batch + '/' + index;
    };
    const finish = success => {
      if (!loading) return;
      loading = false;
      activeAnimations--;
      ready = success;
      failed = !success;
      motion.hidden = !ready || !visible;
      loadVisibleAnimations();
    };
    motion.addEventListener('load', () => finish(true));
    motion.addEventListener('error', () => finish(false));
    card.showAnimation = next => {
      visible = next;
      clearTimeout(timer);
      if (!next) {
        motion.hidden = true;
        pendingAnimations.delete(start);
      } else if (!failed) {
        // Wait for the row to settle and let started downloads finish for reuse.
        timer = setTimeout(() => {
          if (!card.isConnected || !visible) return;
          if (ready) motion.hidden = false;
          else if (!loading) {
            pendingAnimations.add(start);
            loadVisibleAnimations();
          }
        }, 150);
      }
    };
    card.disposeAnimation = () => {
      clearTimeout(timer);
      pendingAnimations.delete(start);
      if (loading) {
        loading = false;
        activeAnimations--;
        motion.removeAttribute('src');
      }
    };
  }

  function favoriteLabel(button, label) {
    button.dataset.tooltip = label;
    button.setAttribute('aria-label', label);
  }

  function setSaved(card, saved) {
    const button = card.querySelector('.save-image');
    card.classList.toggle('saved', saved);
    button.disabled = saved;
    button.setAttribute('aria-pressed', saved);
    favoriteLabel(button, saved ? copy.saved : copy.add);
  }

  async function refreshSavedResults() {
    const current = searchResult;
    if (!current?.images.length) return;
    try {
      const states = JSON.parse(await query('saved\t' + current.batch));
      if (searchResult !== current) return;
      states.forEach((saved, index) => {
        if (current.images[index]) current.images[index].saved = saved;
      });
      updateVisibleSavedCards();
    } catch {
      // The query can finish after the result grid has been replaced.
    }
  }

  function updateVisibleSavedCards() {
    searchCards.forEach((card, index) => {
      const saved = searchResult?.images[index]?.saved;
      if (saved !== undefined && !card.classList.contains('saving') && !card.classList.contains('sending') &&
          card.classList.contains('saved') !== saved) setSaved(card, saved);
    });
  }

  function searchCard(result, batch, index) {
    const card = document.createElement('article');
    const {frame, send, preview, image} = imagePreview();
    const button = document.createElement('button');
    const status = imageStatus(preview);
    const key = '\t' + batch + '\t' + index;
    card.className = 'media-tile search-card';
    button.type = 'button';
    button.className = 'media-action save-image icon-button';
    button.append(el('favorite-star').content.cloneNode(true));
    frame.append(button);
    card.append(frame);
    setSaved(card, result.saved);
    fitImage(image, frame);
    image.dataset.thumbnail = result.thumbnail;
    if (result.animated) animatedPreview(card, frame, preview, batch, index);
    button.addEventListener('click', async () => {
      button.disabled = true;
      send.disabled = true;
      card.classList.remove('failed');
      card.classList.add('saving');
      favoriteLabel(button, copy.saving);
      try {
        await query('save' + key);
        result.saved = true;
        if (searchResult?.batch === batch && searchResult.images[index]?.thumbnail === result.thumbnail) {
          searchResult.images[index].saved = true;
          updateVisibleSavedCards();
        }
        setSaved(card, true);
      } catch {
        card.classList.add('failed');
        button.setAttribute('aria-label', copy.failed);
        button.dataset.tooltip = copy.saveError;
        button.disabled = false;
      } finally {
        card.classList.remove('saving');
        send.disabled = false;
      }
    });
    send.addEventListener('click', async () => {
      const wasDisabled = button.disabled;
      status.hidden = true;
      send.disabled = true;
      button.disabled = true;
      card.classList.add('sending');
      try {
        await query('send-result' + key);
      } catch {
        status.textContent = copy.sendFailed;
        status.hidden = false;
      } finally {
        card.classList.remove('sending');
        send.disabled = false;
        button.disabled = wasDisabled;
      }
    });
    return card;
  }

  function localCard(revision, index, observer) {
    const item = document.createElement('div');
    const remove = document.createElement('button');
    const {frame, send, preview, image} = imagePreview();
    const status = imageStatus(preview);
    const key = '\t' + revision + '\t' + index;
    item.className = 'media-tile';
    send.classList.add('local-card');
    remove.type = 'button';
    remove.className = 'media-action remove-image icon-button danger';
    remove.setAttribute('aria-label', copy.removeImage);
    remove.dataset.tooltip = copy.removeImage;
    remove.append(clearSearch.querySelector('svg').cloneNode(true));
    frame.append(remove);
    item.append(frame);
    send.disabled = true;
    fitImage(image, frame);
    image.addEventListener('load', () => { send.disabled = false; }, {once: true});
    image.addEventListener('error', () => {
      status.textContent = copy.unavailable;
      status.hidden = false;
    }, {once: true});
    item.loadPreview = () => {
      image.src = 'preview/' + revision + '/' + index;
    };
    observer.observe(item);
    send.addEventListener('click', async () => {
      send.disabled = true;
      status.hidden = true;
      try {
        await query('send' + key);
      } catch {
        status.textContent = copy.sendFailed;
        status.hidden = false;
      } finally {
        send.disabled = false;
      }
    });
    remove.addEventListener('click', async () => {
      remove.disabled = true;
      try {
        await query('remove' + key);
        refreshLocalGallery();
      } catch {
        status.textContent = copy.removeFailed;
        status.hidden = false;
        remove.disabled = false;
      }
    });
    return item;
  }

  function virtualCardGrid(viewport, grid, createCard, detachCard) {
    const cards = new Map();
    let identity, count = 0, first = -1, last = -1, frame = 0;

    function spacer(height) {
      const node = document.createElement('div');
      node.className = 'grid-spacer';
      node.setAttribute('aria-hidden', 'true');
      node.style.height = height + 'px';
      return node;
    }

    function draw() {
      if (!grid.getClientRects().length) return;
      const style = getComputedStyle(grid);
      const measured = style.gridTemplateColumns.split(' ');
      const columns = measured.length;
      const height = parseFloat(measured[0]) / parseFloat(style.getPropertyValue('--tile-ratio'));
      if (!(height > 0)) return;
      const gap = parseFloat(style.rowGap);
      const stride = height + gap;
      const rows = Math.ceil(count / columns);
      const offset = grid.getBoundingClientRect().top - viewport.getBoundingClientRect().top
        + viewport.scrollTop + parseFloat(style.paddingTop);
      const startRow = Math.max(0, Math.min(rows, Math.floor((viewport.scrollTop - offset) / stride)) - 2);
      const endRow = Math.min(rows, Math.ceil((viewport.scrollTop - offset + viewport.clientHeight) / stride) + 2);
      const start = startRow * columns;
      const end = Math.min(count, endRow * columns);
      const leading = startRow * stride - gap;
      const trailing = (rows - endRow) * stride - gap;
      // Changing window width moves the spacers even if the same cards happen to be visible.
      const windowKey = start + ':' + end + ':' + leading + ':' + trailing;
      if (first === start && last === windowKey) return;
      first = start;
      last = windowKey;

      for (const [index, card] of cards) {
        if (index >= start && index < end) continue;
        detachCard(card);
        cards.delete(index);
      }
      const nodes = [];
      if (leading > 0) nodes.push(spacer(leading));
      for (let index = start; index < end; index++) {
        let card = cards.get(index);
        if (!card) {
          card = createCard(index);
          cards.set(index, card);
        }
        nodes.push(card);
      }
      if (trailing > 0) nodes.push(spacer(trailing));
      grid.replaceChildren(...nodes);
    }

    function redraw() {
      if (frame) return;
      frame = requestAnimationFrame(() => { frame = 0; draw(); });
    }

    viewport.addEventListener('scroll', redraw, {passive:true});
    new ResizeObserver(redraw).observe(viewport);
    return {
      show(nextIdentity, nextCount) {
        if (identity !== nextIdentity) {
          for (const card of cards.values()) detachCard(card);
          cards.clear();
          grid.replaceChildren();
          first = last = -1;
        }
        identity = nextIdentity;
        count = nextCount;
        draw();
      },
      forEach(visitor) { cards.forEach(visitor); }
    };
  }

  const localContent = el('local-content');
  const previewObserver = new IntersectionObserver((entries, observer) => {
    for (const entry of entries) {
      if (!entry.isIntersecting) continue;
      observer.unobserve(entry.target);
      entry.target.loadPreview();
    }
  }, {root: localContent});
  const localCards = virtualCardGrid(localContent, localResults,
    index => localCard(gallery.revision, index, previewObserver),
    card => previewObserver.unobserve(card));
  const content = el('content');
  const searchCards = virtualCardGrid(content, results, index => {
    const card = searchCard(searchResult.images[index], searchResult.batch, index);
    if (card.querySelector('img[data-thumbnail]')) searchPreviews.observe(card);
    if (card.showAnimation) searchAnimations.observe(card);
    return card;
  }, card => {
    searchPreviews.unobserve(card);
    searchAnimations.unobserve(card);
    card.disposeAnimation?.();
  });

  function drawLocal() {
    drawnRevision = gallery.revision;
    drawReceiveSwitch(gallery.autoReceive);
    el('clear').disabled = !gallery.size;
    el('local-empty').hidden = !!gallery.size;
    localResults.hidden = !gallery.size;
    localCards.show(gallery.revision, gallery.size);
  }

  async function refreshLocalGallery() {
    const sequence = ++refreshSequence;
    try {
      const next = JSON.parse(await query('gallery'));
      if (sequence !== refreshSequence) return;
      gallery = next;
      localTab.textContent = `${copy.local} (${number.format(next.size)})`;
      if (el('local').hidden) return;
      if (drawnRevision !== next.revision) drawLocal();
      else {
        drawReceiveSwitch(next.autoReceive);
      }
    } catch {
      // Closing the dialog also cancels outstanding queries.
    }
  }
  window.refreshLocalGallery = refreshLocalGallery;

  function drawReceiveSwitch(enabled) {
    el('receive-label').textContent = copy.receive(enabled);
    el('receive').setAttribute('aria-checked', enabled);
  }

  function drawSearchTabs(tabs, active, changed) {
    if (tabs.length !== searchTabs.length || tabs.some((tab, index) => tab.batch !== searchTabs[index].batch)) {
      historyTabs.replaceChildren(...tabs.map(tab => {
        const item = document.createElement('div');
        const title = document.createElement('button');
        const remove = document.createElement('button');
        item.className = 'history-tab';
        item.dataset.batch = tab.batch;
        title.type = remove.type = 'button';
        title.className = 'history-title';
        title.dataset.tooltip = title.textContent = tab.term;
        title.addEventListener('click', () => {
          searchSequence++;
          readSearchView('search-select\t' + tab.batch, true);
        });
        remove.className = 'history-remove icon-button danger';
        remove.dataset.tooltip = copy.removeSearch(tab.term);
        remove.setAttribute('aria-label', remove.dataset.tooltip);
        const cross = clearSearch.querySelector('svg').cloneNode(true);
        cross.setAttribute('aria-hidden', 'true');
        remove.append(cross);
        remove.addEventListener('click', () => {
          const deletingActive = searchResult?.batch === tab.batch;
          if (deletingActive) searchSequence++;
          readSearchView('search-delete\t' + tab.batch, deletingActive);
        });
        item.append(title, remove);
        return item;
      }));
    }
    searchTabs = tabs;
    historyTabs.hidden = !tabs.length;
    for (const tab of historyTabs.children) {
      const selected = Number(tab.dataset.batch) === active;
      tab.firstElementChild.setAttribute('aria-pressed', selected);
      if (selected && changed) tab.scrollIntoView({block: 'nearest', inline: 'nearest'});
    }
  }

  function applySearchView(view, restoreInput) {
    pauseProvider(view.retryAfter);
    if (view.version < viewVersion) return;
    viewVersion = view.version;
    const oldBatch = searchResult?.batch;
    const next = view.result ?? null;
    const batchChanged = oldBatch !== next?.batch;
    if (batchChanged && oldBatch !== undefined) searchPositions.set(oldBatch, content.scrollTop);
    if (batchChanged) searchLoadError = null;
    searchResult = next;
    if (restoreInput) {
      input.value = searchResult?.term ?? '';
      clearSearch.hidden = !input.value;
    }
    const open = new Set(view.tabs.map(tab => tab.batch));
    for (const batch of searchPositions.keys()) {
      if (!open.has(batch)) searchPositions.delete(batch);
    }
    drawSearchTabs(view.tabs, searchResult?.batch, batchChanged);
    if (searchResult?.images.length) {
      el('status').hidden = true;
      results.hidden = false;
      searchCards.show(searchResult.batch, searchResult.images.length);
      updateVisibleSavedCards();
      if (batchChanged) content.scrollTop = searchPositions.get(searchResult.batch) ?? 0;
      updateSearchProgress();
      requestAnimationFrame(loadIfNearEnd);
    } else {
      searchCards.show(null, 0);
      if (!searchResult) searchStatus(copy.initial);
      else if (searchResult.hasMore) searchStatus(copy.error, copy.errorDetail);
      else searchStatus(copy.empty, copy.emptyDetail);
    }
  }

  async function readSearchView(action, restoreInput = false) {
    try {
      applySearchView(JSON.parse(await query(action)), restoreInput);
    } catch {
      // A tab or the gallery may have closed before the local request finished.
    }
  }

  function updateSearchProgress() {
    const status = el('search-more-status');
    const loading = searchResult != null && loadingMore === searchResult.batch;
    status.hidden = !loading && !searchLoadError;
    el('search-more-message').textContent = loading ? copy.loadingMore : (searchLoadError ?? '');
    const retry = el('search-more-retry');
    retry.hidden = loading || !searchLoadError;
    retry.disabled = providerWait() > 0;
  }

  function loadIfNearEnd() {
    if (searchView.hidden || results.hidden || searchLoadError) return;
    if (content.scrollHeight - content.scrollTop - content.clientHeight < 120) loadMoreResults();
  }

  function updateSearchControls() {
    const seconds = providerWait();
    submit.disabled = searching || loadingMore !== null || seconds > 0;
    el('instructions').hidden = seconds > 0;
    el('provider-wait').hidden = seconds === 0;
    const message = seconds > 0 ? copy.retryAfter(seconds) : '';
    if (el('provider-wait').textContent !== message) el('provider-wait').textContent = message;
    if (seconds === 0 && providerWaitTimer !== null) {
      clearInterval(providerWaitTimer);
      providerWaitTimer = null;
    }
    updateSearchProgress();
    if (!seconds) requestAnimationFrame(loadIfNearEnd);
  }

  async function loadMoreResults() {
    const current = searchResult;
    if (!current?.hasMore || searching || loadingMore !== null || providerWait() > 0) return;
    loadingMore = current.batch;
    searchLoadError = null;
    updateSearchControls();
    try {
      const view = JSON.parse(await query('search-more\t' + current.batch));
      applySearchView(view, false);
    } catch (error) {
      const message = providerMessage(error);
      if (searchResult?.batch === current.batch) searchLoadError = message?.[0] ?? copy.moreError;
    } finally {
      loadingMore = null;
      updateSearchControls();
    }
  }

  el('search').addEventListener('submit', async event => {
    event.preventDefault();
    const term = input.value.trim();
    if (!term || searching || loadingMore !== null || providerWait() > 0) return;
    const sequence = ++searchSequence;
    searching = true;
    updateSearchControls();
    searchStatus(copy.loading);
    try {
      const view = JSON.parse(await query('search\t' + term));
      applySearchView(view, sequence === searchSequence && input.value.trim() === term);
    } catch (error) {
      const message = providerMessage(error);
      if (sequence === searchSequence) searchStatus(...(message ?? [copy.error, copy.errorDetail]));
    } finally {
      searching = false;
      updateSearchControls();
    }
  });

  for (const [id, label] of Object.entries({
    'local-tab': copy.local, 'search-tab': copy.finder, clear: copy.clear,
    'clear-question': copy.question, 'confirm-clear': copy.clear, 'cancel-clear': copy.cancel,
    'purge-search-cache': copy.purgeCache, 'search-cache-question': copy.purgeQuestion,
    'confirm-search-cache': copy.cacheSizing, 'cancel-search-cache': copy.cancel,
    'search-more-retry': copy.next,
    'local-title': copy.localEmpty,
    'local-help': copy.localHelp, instructions: copy.instructions, submit: copy.search
  })) el(id).textContent = label;
  input.placeholder = copy.query;
  input.setAttribute('aria-label', copy.query);
  clearSearch.dataset.tooltip = copy.clearSearch;
  clearSearch.setAttribute('aria-label', copy.clearSearch);
  historyTabs.setAttribute('aria-label', copy.history);
  input.addEventListener('input', () => {
    clearSearch.hidden = !input.value;
  });
  clearSearch.addEventListener('click', () => {
    input.value = '';
    clearSearch.hidden = true;
    input.focus();
  });
  localTab.addEventListener('click', () => showSearch(false));
  el('search-tab').addEventListener('click', () => showSearch(true));
  content.addEventListener('scroll', loadIfNearEnd, {passive:true});
  new ResizeObserver(loadIfNearEnd).observe(content);
  el('search-more-retry').addEventListener('click', loadMoreResults);
  purgeCache.addEventListener('click', async () => {
    const request = ++purgeSizeRequest;
    setPurgeStatus('');
    purgeConfirmButton.textContent = copy.cacheSizing;
    purgeConfirmButton.disabled = true;
    purgeCache.hidden = true;
    purgeConfirm.hidden = false;
    el('cancel-search-cache').focus();
    try {
      const bytes = Number(await query('image-cache-size'));
      if (request !== purgeSizeRequest) return;
      if (!bytes) {
        closePurgeConfirmation();
        setPurgeStatus(copy.cacheEmpty, true);
        purgeCache.focus();
        return;
      }
      purgeConfirmButton.textContent = copy.confirmPurge(formatCacheSize(bytes));
      purgeConfirmButton.disabled = false;
    } catch {
      if (request !== purgeSizeRequest) return;
      closePurgeConfirmation();
      setPurgeStatus(copy.cacheSizeFailed);
      purgeCache.focus();
    }
  });
  el('cancel-search-cache').addEventListener('click', () => {
    closePurgeConfirmation();
    purgeCache.focus();
  });
  purgeConfirmButton.addEventListener('click', async () => {
    closePurgeConfirmation();
    purgeCache.disabled = true;
    try {
      const bytes = Number(await query('purge-image-cache'));
      setPurgeStatus(bytes ? copy.cachePurged(formatCacheSize(bytes)) : copy.cacheEmpty, true);
    } catch {
      setPurgeStatus(copy.cacheFailed);
    } finally {
      purgeCache.disabled = false;
      if (!searchView.hidden) purgeCache.focus();
    }
  });
  el('receive').addEventListener('click', () => query('receive').catch(() => {}));
  el('clear').addEventListener('click', () => { el('clear-confirm').hidden = false; });
  el('cancel-clear').addEventListener('click', () => { el('clear-confirm').hidden = true; });
  el('confirm-clear').addEventListener('click', async () => {
    el('clear-confirm').hidden = true;
    await query('clear');
  });
  searchStatus(copy.initial);
  query('ready').then(() => {
    refreshLocalGallery();
    return readSearchView('search-state', !input.value);
  }).catch(() => searchStatus(copy.error, copy.errorDetail));
})();
