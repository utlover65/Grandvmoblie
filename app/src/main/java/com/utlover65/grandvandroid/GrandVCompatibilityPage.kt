package com.utlover65.grandvandroid

/** Runs in the player's selected browser, not inside the Android app's WebView. */
internal object GrandVCompatibilityPage {
    val html = """<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>GrandV browser check</title>
<style>
body{margin:0;padding:22px;background:#101820;color:#e7eef5;font:15px system-ui,sans-serif}
main{max-width:760px;margin:auto}h1{letter-spacing:.08em}p{color:#9fb3c8;line-height:1.5}
table{width:100%;border-collapse:collapse;margin:20px 0}td{padding:12px;border-bottom:1px solid #304253}td:last-child{text-align:right;font-weight:600}
.good{color:#57d6a0}.bad{color:#ff8c8c}.warn{color:#ffd27a}.muted{color:#9fb3c8}
button{padding:11px 16px;border:0;border-radius:7px;background:#17677b;color:white;font-weight:700}
code{color:#b1e4ef;overflow-wrap:anywhere}
</style></head><body><main>
<h1>GRAND-V BROWSER CHECK</h1>
<p>This test runs in the browser you opened. It checks browser APIs that commonly matter to the game. It is not a guarantee that the full game build will run.</p>
<button id="run">Run checks again</button><table><tbody id="rows"></tbody></table>
<p id="summary" class="muted">Running checks…</p><p class="muted">For the closest test, run this page and the game in the same browser app/profile. WebAssembly memory64 and the game’s complete compressed-texture set must still be validated by the actual game loader.</p>
<p class="muted">Browser: <code id="ua"></code></p></main>
<script>
const rows=document.getElementById('rows');
function row(name,value,kind,detail=''){const tr=document.createElement('tr');const a=document.createElement('td'),b=document.createElement('td');a.textContent=name;b.textContent=value+(detail?' — '+detail:'');b.className=kind;tr.append(a,b);rows.append(tr)}
async function run(){rows.replaceChildren();document.getElementById('summary').textContent='Checks completed. Interpret these as API availability, not a game pass/fail certificate.';
row('Secure context',window.isSecureContext?'Available':'Not secure',window.isSecureContext?'good':'bad');
row('Cross-origin isolation',String(window.crossOriginIsolated),window.crossOriginIsolated?'good':'bad','required for SharedArrayBuffer');
row('SharedArrayBuffer',typeof SharedArrayBuffer!=='undefined'?'Available':'Unavailable',typeof SharedArrayBuffer!=='undefined'?'good':'bad');
row('WebAssembly',typeof WebAssembly!=='undefined'?'Available':'Unavailable',typeof WebAssembly!=='undefined'?'good':'bad');
row('WebAssembly memory64','Not directly tested','warn','the game loader must verify its module requirements');
row('Hardware threads',String(navigator.hardwareConcurrency||'unknown'),'muted');
let adapter=null;try{if(navigator.gpu)adapter=await navigator.gpu.requestAdapter()}catch(e){}
row('WebGPU',adapter?'Adapter found':'No adapter',adapter?'good':'bad');
if(adapter){const bc=adapter.features?.has('texture-compression-bc')===true;row('WebGPU BC texture compression',bc?'Available':'Unavailable',bc?'good':'bad');const f=Array.from(adapter.features||[]);row('WebGPU features',f.join(', ')||'No optional features','muted')}
let gl=null;try{const c=document.createElement('canvas');gl=c.getContext('webgl2');}catch(e){}
const s3tc=!!gl?.getExtension('WEBGL_compressed_texture_s3tc');row('WebGL2 S3TC / BC textures',s3tc?'Available':'Unavailable',s3tc?'good':'warn','fallback signal only; WebGPU result is separate');
row('User agent',navigator.userAgent,'muted');
}
document.getElementById('run').addEventListener('click',run);document.getElementById('ua').textContent=navigator.userAgent;run();
</script></body></html>"""
}
