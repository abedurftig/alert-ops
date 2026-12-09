// Small helpers for the HTMX-driven UI.

(function () {
  const csrfToken = document.querySelector('meta[name="csrf-token"]');
  const csrfHeader = document.querySelector('meta[name="csrf-header"]');

  // Send the CSRF token with every HTMX request (Spring Security checks it on non-GET requests).
  document.body.addEventListener('htmx:config:request', (event) => {
    if (csrfToken && csrfHeader) {
      event.detail.ctx.request.headers[csrfHeader.content] = csrfToken.content;
    }
  });

  // The session expired (or the IdP redirect could not be followed by XHR): show a notice and
  // stop polling. Don't reload automatically: a script-initiated navigation into the login
  // redirect, e.g. right after the machine wakes up and the IdP is not reachable yet, can end
  // in an empty response that Safari saves as an "Unknown" download.
  document.body.addEventListener('htmx:response:error', (event) => {
    if (event.detail.ctx.response.status === 401) {
      const notice = document.getElementById('session-expired');
      if (notice) {
        // Log in again on the current URL, so the label filter is kept.
        notice.querySelector('a').href = window.location.href;
        notice.hidden = false;
      }
    }
  });

  // Server not reachable (no response at all, e.g. stopped or restarting): show a notice but keep
  // polling, and hide it again as soon as any request gets a response.
  const unreachable = document.getElementById('server-unreachable');
  document.body.addEventListener('htmx:error', (event) => {
    if (unreachable && event.detail.ctx && !event.detail.ctx.response) {
      unreachable.hidden = false;
    }
  });
  document.body.addEventListener('htmx:after:request', () => {
    if (unreachable) {
      unreachable.hidden = true;
    }
  });

  // Color theme switcher: "system" follows the OS, "light"/"dark" override it (saved per browser).
  const themeSelect = document.getElementById('theme-select');
  if (themeSelect) {
    const root = document.documentElement;
    themeSelect.value = root.dataset.theme || 'system';
    themeSelect.addEventListener('change', () => {
      const theme = themeSelect.value;
      try {
        if (theme === 'system') localStorage.removeItem('theme');
        else localStorage.setItem('theme', theme);
      } catch (e) { /* storage unavailable: apply for this page only */ }
      if (theme === 'system') delete root.dataset.theme;
      else root.dataset.theme = theme;
    });
  }

  // Nav links to Active / Aggregations keep the current label filter (read from the URL at
  // click time, so it is correct after hx-push-url changed the address).
  const FILTER_PARAMS = ['cluster', 'namespace', 'filter'];
  document.body.addEventListener('click', (event) => {
    const link = event.target.closest('a[data-keep-filter]');
    if (!link) {
      return;
    }
    const current = new URLSearchParams(window.location.search);
    const target = new URL(link.href, window.location.href);
    FILTER_PARAMS.forEach((name) => {
      const value = current.get(name);
      if (value) {
        target.searchParams.set(name, value);
      }
      else {
        target.searchParams.delete(name);
      }
    });
    link.href = target.toString();
  });

  // Tooltips for [data-tooltip].float-tip: one fixed-position element on <body>, so tables in
  // scrolling wrappers (overflow: auto) cannot clip it or grow scrollbars.
  const tip = document.createElement('div');
  tip.className = 'float-tooltip';
  tip.setAttribute('role', 'tooltip');
  tip.hidden = true;
  document.body.appendChild(tip);
  let tipTimer;
  const showTip = (el) => {
    clearTimeout(tipTimer);
    tipTimer = setTimeout(() => {
      tip.textContent = el.dataset.tooltip;
      tip.hidden = false;
      const r = el.getBoundingClientRect();
      const margin = 8;
      let left = Math.min(r.left, window.innerWidth - tip.offsetWidth - margin);
      let top = r.bottom + 6;
      if (top + tip.offsetHeight > window.innerHeight - margin) {
        top = r.top - tip.offsetHeight - 6;
      }
      tip.style.left = Math.max(margin, left) + 'px';
      tip.style.top = Math.max(margin, top) + 'px';
    }, 200);
  };
  const hideTip = () => {
    clearTimeout(tipTimer);
    tip.hidden = true;
  };
  ['mouseover', 'focusin'].forEach((type) => document.body.addEventListener(type, (event) => {
    const el = event.target.closest && event.target.closest('.float-tip[data-tooltip]');
    if (el) showTip(el);
  }));
  ['mouseout', 'focusout'].forEach((type) => document.body.addEventListener(type, (event) => {
    const el = event.target.closest && event.target.closest('.float-tip[data-tooltip]');
    if (el && !(event.relatedTarget && el.contains(event.relatedTarget))) hideTip();
  }));
  window.addEventListener('scroll', hideTip, { passive: true, capture: true });
  document.body.addEventListener('htmx:before:swap', hideTip);

  // Whole table rows in the aggregation view link to the group detail.
  document.body.addEventListener('click', (event) => {
    const row = event.target.closest('tr[data-href]');
    if (row && !event.target.closest('a, button, input, select')) {
      window.location.href = row.dataset.href;
    }
  });
})();

// Used in hx-trigger filters for polling (global, as htmx evaluates filters in global scope):
// stop once the session-expired notice is shown, skip while the tab is in the background, and
// don't refresh a region while the user types into it.
function canRefresh() {
  const notice = document.getElementById('session-expired');
  if ((notice && !notice.hidden) || document.hidden) {
    return false;
  }
  const active = document.activeElement;
  return !(active && active.closest && active.closest('form') && active.matches('input, select, textarea'));
}

// Next free index for a new matcher row in the rule editor.
function nextMatcherIndex() {
  let max = -1;
  document.querySelectorAll('.matcher-row').forEach((row) => {
    max = Math.max(max, parseInt(row.dataset.index, 10));
  });
  return max + 1;
}
