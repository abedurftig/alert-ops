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

  // The session expired or the IdP redirect could not be followed by XHR: reload to log in again.
  document.body.addEventListener('htmx:response:error', (event) => {
    const status = event.detail.ctx.response.status;
    if (status === 401) {
      window.location.reload();
    }
  });

  // Whole table rows in the aggregation view link to the group detail.
  document.body.addEventListener('click', (event) => {
    const row = event.target.closest('tr[data-href]');
    if (row && !event.target.closest('a, button, input, select')) {
      window.location.href = row.dataset.href;
    }
  });
})();

// Used in hx-trigger filters: don't refresh a region while the user types into it.
function notEditing() {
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
