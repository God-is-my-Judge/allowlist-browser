// Full-screen YouTube only. Leave the player's own play/pause, track actions, caption
// rendering, scrubbing, gestures and control visibility in charge.
'use strict';

function youtubePlayer() {
  const HIDDEN = 'data-allowlist-track';
  const JUMP = 'data-allowlist-jump';
  const CAPTION = '--allowlist-caption-top';
  const BAR = '--allowlist-time-top';
  const MIDDLE = '--allowlist-play-top';
  let root, video, place, back, forward, pending;
  let captions = [];
  const jumps = new Map();

  function drop(side) {
    const old = jumps.get(side);
    if (!old) return;
    old.original?.removeAttribute(HIDDEN);
    old.button.remove();
    jumps.delete(side);
  }

  function jumpButton(seconds, mobile) {
    const button = document.createElement('button');
    button.type = 'button';
    button.setAttribute(JUMP, String(seconds));
    button.setAttribute('aria-label', (seconds < 0 ? 'Back ' : 'Forward ') + Math.abs(seconds) + ' seconds');
    if (!mobile) button.className = 'ytp-button';
    const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('aria-hidden', 'true');
    const arrow = document.createElementNS(svg.namespaceURI, 'path');
    arrow.setAttribute('d', 'M6 4.5L12 .5V8.5Z M11 3.5H12A9.75 9.75 0 1 1 3.3 9L5.1 9.9A7.75 7.75 0 1 0 12 5.5H11Z');
    if (seconds > 0) arrow.setAttribute('transform', 'translate(24 0) scale(-1 1)');
    svg.appendChild(arrow);
    const number = document.createElementNS(svg.namespaceURI, 'text');
    number.setAttribute('x', '12');
    number.setAttribute('y', '16.7');
    number.setAttribute('text-anchor', 'middle');
    number.textContent = String(Math.abs(seconds));
    svg.appendChild(number);
    button.appendChild(svg);
    button.addEventListener('click', event => {
      event.preventDefault();
      event.stopPropagation();
      if (!event.isTrusted || !video || !root?.contains(button) || !seekable()) return;
      video.currentTime = Math.max(0, Math.min(video.duration, video.currentTime + seconds));
    });
    return button;
  }

  function playingAd() {
    const ad = '.ad-showing, .ad-interrupting';
    return root.matches(ad) || root.querySelector(ad);
  }

  function seekable() {
    return Number.isFinite(video.duration) && video.duration > 0 && !video.ended &&
      !playingAd() && !root.matches('.ytp-live') && !root.querySelector('.html5-video-player.ytp-live');
  }

  // A zero preference asks for the real Previous/Next action. On the first video YouTube
  // often leaves a disabled previous button in place. Use the same fallback as Android.
  function sideButton(side, original, row, mobile, preference) {
    const available = original && !original.disabled && !original.hidden &&
      original.getAttribute('aria-disabled') !== 'true' && !original.classList.contains('icon-disable');
    const seconds = preference || (side === 'back' ? -15 : 30);
    const old = jumps.get(side);
    if (!preference && available) { drop(side); return; }
    if (old && old.original === original && old.seconds === seconds && row.contains(old.button)) return;
    drop(side);
    const button = jumpButton(seconds, mobile);
    if (original) {
      original.after(button);
      original.setAttribute(HIDDEN, '');
    } else if (side === 'back') row.prepend(button);
    else if (mobile) row.appendChild(button);
    else row.querySelector('.ytp-play-button')?.after(button);
    jumps.set(side, { original, button, seconds });
  }

  function buttons() {
    const mobile = root.querySelector('.player-controls-middle-core-buttons');
    const row = mobile || root.querySelector('.ytp-left-controls');
    const play = row?.querySelector('.player-control-play-pause-icon, .ytp-play-button');
    if (!play || !seekable()) { drop('back'); drop('forward'); return; }
    let previous, next;
    if (mobile) {
      // The labels are localized, and either button can be absent.
      for (const button of row.querySelectorAll('.player-middle-controls-prev-next-button')) {
        if (button.compareDocumentPosition(play) & Node.DOCUMENT_POSITION_FOLLOWING) previous = button;
        else next = button;
      }
    } else {
      previous = row.querySelector('.ytp-prev-button');
      next = row.querySelector('.ytp-next-button');
    }
    sideButton('back', previous, row, mobile, back);
    sideButton('forward', next, row, mobile, forward);
  }

  function offset(element, name, value) {
    const px = value == null ? '' : Math.round(value) + 'px';
    if (element.style.getPropertyValue(name) === px) return;
    if (px) element.style.setProperty(name, px);
    else element.style.removeProperty(name);
  }

  // In portrait, the picture occupies only part of the full-height video element. Use
  // intrinsic dimensions and the same object-position as fill.css, even after a seek.
  function layout() {
    const { width, height } = root.getBoundingClientRect();
    const wide = place && height > width && video.videoWidth > video.videoHeight && video.videoHeight > 0 && !playingAd();
    const container = wide && root.querySelector('.ytp-caption-window-container');
    const windows = container ? [...container.querySelectorAll('.caption-window')] : [];
    for (const caption of captions) if (!windows.includes(caption)) {
      offset(caption, CAPTION, null);
      resize.unobserve(caption);
    }
    for (const caption of windows) if (!captions.includes(caption)) resize.observe(caption);
    captions = windows;
    const sizes = windows.map(el => el.getBoundingClientRect().height);
    const textHeight = sizes.reduce((a, b) => a + b, 0);
    const plan = wide && youtubePlacement(width, height, video.videoWidth / video.videoHeight, place, textHeight);
    let y = plan ? plan.caption - (container?.getBoundingClientRect().top || 0) : 0;
    windows.forEach((caption, i) => {
      offset(caption, CAPTION, plan ? y : null);
      y += sizes[i];
    });
    offset(root, BAR, plan ? plan.bar : null);
    offset(root, MIDDLE, plan ? plan.middle : null);
  }

  function render() {
    pending = null;
    if (!root) return;
    buttons();
    layout();
  }

  function schedule() {
    if (root && !pending) pending = requestAnimationFrame(render);
  }

  // YouTube replaces controls and caption windows in place, including on a new track.
  const changes = new MutationObserver(schedule);
  const resize = new ResizeObserver(schedule);

  function clear() {
    changes.disconnect();
    resize.disconnect();
    if (pending) cancelAnimationFrame(pending);
    pending = null;
    drop('back');
    drop('forward');
    for (const caption of captions) offset(caption, CAPTION, null);
    captions = [];
    offset(root, BAR, null);
    offset(root, MIDDLE, null);
    for (const type of ['durationchange', 'ended', 'seeking']) video.removeEventListener(type, schedule);
  }

  function update(current, at, rewind, advance) {
    const full = current && document.fullscreenElement;
    if (root !== full || current !== video) {
      if (root) clear();
      root = full;
      video = current;
      if (root) {
        resize.observe(root);
        changes.observe(root, { subtree: true, childList: true, attributeFilter: ['class', 'disabled', 'aria-disabled', 'hidden'] });
        for (const type of ['durationchange', 'ended', 'seeking']) video.addEventListener(type, schedule);
      }
    }
    place = at;
    back = rewind;
    forward = advance;
    schedule();
  }
  return { update };
}

// Reserve a stable space for typical captions between cues, so the seek target doesn't
// jump around while the user is dragging it. Keep the native bottom layout on short screens.
function youtubePlacement(width, height, aspect, place, textHeight) {
  const picture = width / aspect;
  const bottom = place === 'top' ? picture : (height + picture) / 2;
  const caption = bottom + 4;
  if (caption + textHeight > height - 8) return null;
  const controls = caption + Math.max(64, textHeight + 4);
  const bar = controls + 88 <= height - 64 ? controls : null;
  const end = bar == null ? caption + textHeight : bar + 88;
  let middle = null;
  if (place === 'top' && end > height / 2 - 36 && caption < height / 2 + 36) {
    middle = end + 72 < height - 64 ? end + 40 : picture / 2;
  }
  return { caption, bar, middle };
}
