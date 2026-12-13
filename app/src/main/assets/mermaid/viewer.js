// Glue between the app and the bundled mermaid.min.js. The app calls renderDiagram(code) with the
// diagram source as a JSON-escaped string literal (never concatenated into HTML). The result is
// reported through document.title ("mermaid:ok" or "mermaid:error"); there is no JS bridge.
(function () {
  'use strict';
  var counter = 0;
  mermaid.initialize({ startOnLoad: false, securityLevel: 'strict', theme: 'default' });
  window.renderDiagram = async function (code) {
    var out = document.getElementById('out');
    var id = 'diagram' + (++counter);
    document.title = 'mermaid:pending';
    out.textContent = '';
    try {
      var result = await mermaid.render(id, String(code));
      out.innerHTML = result.svg;
      document.title = 'mermaid:ok';
    } catch (e) {
      var leftover = document.getElementById('d' + id);
      if (leftover) leftover.remove();
      document.title = 'mermaid:error';
    }
  };
  document.title = 'mermaid:ready';
})();
