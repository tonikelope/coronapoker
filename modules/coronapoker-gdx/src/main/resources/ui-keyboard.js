/* Copyright (C) 2026 tonikelope; GPLv3 or later. */
'use strict';

// Editing and navigation for the three local libGDX views. Printable characters
// and clipboard actions are delivered by JCEF itself.
window.coronaKey = function (key, down, repeat, ctrlKey, metaKey, shiftKey, altKey) {
  const target = document.activeElement || document.body;
  const event = new KeyboardEvent(down ? 'keydown' : 'keyup', {
    key, code: key.length === 1 ? 'Key' + key.toUpperCase() : key,
    repeat, ctrlKey, metaKey, shiftKey, altKey, bubbles: true, cancelable: true
  });
  if (!target.dispatchEvent(event) || !down || altKey) return;
  const shortcut = ctrlKey || metaKey;
  if (key === 'Tab' && !shortcut) {
    const items = [...document.querySelectorAll('input,textarea,button,select,a[href],[tabindex]')]
      .filter(el => el.tabIndex >= 0 && !el.disabled && !el.closest('[inert]') && el.checkVisibility());
    if (!items.length) return;
    const i = items.indexOf(target);
    items[(i < 0 ? (shiftKey ? items.length - 1 : 0)
      : (i + (shiftKey ? -1 : 1) + items.length) % items.length)].focus();
    return;
  }
  if (key === 'Enter') {
    if (target.matches('button,a[href],input[type=submit]')) target.click();
    else if (target instanceof HTMLInputElement && target.form) target.form.requestSubmit();
    return;
  }
  if ((target instanceof HTMLInputElement || target instanceof HTMLTextAreaElement)
      && target.selectionStart !== null && !target.readOnly) {
    const value = target.value;
    const backward = target.selectionDirection === 'backward';
    const start = target.selectionStart, end = target.selectionEnd;
    const anchor = backward ? end : start, cursor = backward ? start : end;
    const left = key === 'ArrowLeft' || key === 'Backspace' || key === 'Home';
    const remove = key === 'Backspace' || key === 'Delete';
    if (!remove && !['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(key)) return;
    let next = left ? 0 : value.length;
    if (key !== 'Home' && key !== 'End') {
      if (start !== end && (remove || !shiftKey)) next = left ? start : end;
      else {
        const segments = new Intl.Segmenter(document.documentElement.lang || undefined,
          {granularity: shortcut ? 'word' : 'grapheme'}).segment(value);
        for (const part of segments) {
          if (shortcut && !part.isWordLike) continue;
          if (left && part.index < cursor) next = part.index;
          if (!left && part.index + part.segment.length > cursor) {
            next = part.index + part.segment.length;
            break;
          }
        }
      }
    }
    if (remove) {
      const first = Math.min(start, next), last = Math.max(end, next);
      if (first === last) return;
      const inputType = 'delete' + (shortcut ? 'Word' : 'Content') + (left ? 'Backward' : 'Forward');
      if (!target.dispatchEvent(new InputEvent('beforeinput', {inputType, bubbles: true, cancelable: true}))) return;
      target.setRangeText('', first, last, 'end');
      target.dispatchEvent(new InputEvent('input', {inputType, bubbles: true}));
    } else if (shiftKey) {
      target.setSelectionRange(Math.min(anchor, next), Math.max(anchor, next), next < anchor ? 'backward' : 'forward');
    } else target.setSelectionRange(next, next);
    return;
  }
  const scroller = target.closest('#viewerContainer, [role=region]') ||
    document.getElementById('viewerContainer') || document.scrollingElement;
  const page = scroller.clientHeight * 0.9;
  const delta = {ArrowDown: 40, ArrowUp: -40, PageDown: page, PageUp: -page,
    Home: -scroller.scrollHeight, End: scroller.scrollHeight}[key];
  if (delta) scroller.scrollBy(0, delta);
};
