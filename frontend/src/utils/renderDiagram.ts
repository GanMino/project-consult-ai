/// <reference types="vite/client" />
import mermaidAsset from 'mermaid/dist/mermaid.min.js?url';

// Lay out model-generated diagrams in an isolated document. Only the final image leaves the frame.
export function renderDiagram(source: string, signal: AbortSignal): Promise<string> {
  return new Promise((resolve, reject) => {
    const frame = document.createElement('iframe');
    frame.setAttribute('sandbox', 'allow-scripts');
    frame.setAttribute('aria-hidden', 'true');
    frame.tabIndex = -1;
    frame.style.cssText = 'position:fixed;left:-12000px;top:0;width:960px;height:600px;visibility:hidden;border:0';
    const nonce = Array.from(crypto.getRandomValues(new Uint32Array(4)), n => n.toString(16)).join('');
    const timer = window.setTimeout(fail, 20000);
    function cleanup() {
      clearTimeout(timer);
      window.removeEventListener('message', receive);
      signal.removeEventListener('abort', fail);
      frame.remove();
    }
    function fail() {
      cleanup();
      reject(new Error('无法渲染图示'));
    }
    function receive(event: MessageEvent) {
      if (event.source !== frame.contentWindow || event.data?.id !== nonce) return;
      const svg = event.data.svg;
      if (typeof svg !== 'string' || !svg.startsWith('<svg')) return fail();
      cleanup();
      resolve('data:image/svg+xml;charset=utf-8,' + encodeURIComponent(svg));
    }
    if (signal.aborted) return fail();
    signal.addEventListener('abort', fail, { once: true });
    window.addEventListener('message', receive);
    const escaped = source.replace(/&/g, '&amp;').replace(/</g, '&lt;');
    const asset = new URL(mermaidAsset, location.href).href.replace(/"/g, '&quot;');
    frame.srcdoc = `<!doctype html><meta charset="utf-8">
      <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'nonce-${nonce}'; style-src 'unsafe-inline'; img-src data:; base-uri 'none'">
      <pre hidden id="source">${escaped}</pre><main id="output"></main>
      <script nonce="${nonce}" src="${asset}"></script>
      <script nonce="${nonce}">
        (async () => {
          try {
            mermaid.initialize({startOnLoad:false,securityLevel:'strict',htmlLabels:false,theme:'neutral',suppressErrorRendering:true});
            const result = await mermaid.render('diagram',document.querySelector('#source').textContent,document.querySelector('#output'));
            const doc = new DOMParser().parseFromString(result.svg,'image/svg+xml');
            const svg = doc.documentElement;
            const box = svg.viewBox.baseVal;
            if (box.width && box.height) {
              svg.setAttribute('width',String(Math.ceil(box.width)));
              svg.setAttribute('height',String(Math.ceil(box.height)));
            }
            parent.postMessage({id:'${nonce}',svg:new XMLSerializer().serializeToString(svg)},'*');
          } catch { parent.postMessage({id:'${nonce}'},'*'); }
        })();
      </script>`;
    document.body.append(frame);
  });
}
