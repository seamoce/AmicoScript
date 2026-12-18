/* Demo switcher: tabs toggle panes; only the visible video keeps playing. */
(function () {
  function init(root) {
    var tabs = root.querySelectorAll('.demo-tab');
    var panes = root.querySelectorAll('.demo-pane');
    function select(name) {
      tabs.forEach(function (t) { t.setAttribute('aria-selected', String(t.dataset.demo === name)); });
      panes.forEach(function (p) {
        var on = p.dataset.demo === name;
        p.classList.toggle('is-active', on);
        var v = p.querySelector('video');
        if (v) { if (on) { v.play().catch(function(){}); } else { v.pause(); } }
      });
      root.dataset.active = name;
    }
    tabs.forEach(function (t) { t.addEventListener('click', function () { select(t.dataset.demo); }); });
    select((location.hash.match(/demo=(\w+)/) || [])[1] || 'desktop');
  }
  document.addEventListener('DOMContentLoaded', function () {
    document.querySelectorAll('[data-demo-switcher]').forEach(init);
  });
})();
