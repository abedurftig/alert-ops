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
