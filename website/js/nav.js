// Loaded in <head> on every page, before first paint.
// .js: the home page's reveals start hidden only when scripts run. If site.js never boots
// (blocked, failed to load), .js comes off again after 4 s so no text stays invisible.
// .no-vt: browsers without cross-document view transitions get a quick fade-in instead
// (@view-transition in css/site.css does the morph where it exists).
(function () {
  var html = document.documentElement;
  html.classList.add('js');
  setTimeout(function () { if (!html.classList.contains('motion')) html.classList.remove('js'); }, 4000);
  if (!('onpageswap' in window)) html.classList.add('no-vt');
})();
