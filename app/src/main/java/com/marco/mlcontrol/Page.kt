package com.marco.mlcontrol

// Pagina per il browser. Niente simbolo del dollaro: in Kotlin aprirebbe un'interpolazione.
const val PAGE = """<!DOCTYPE html>
<html lang="it"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>MLControl</title>
<style>
:root{color-scheme:light dark;--card:#eef1f6}
@media(prefers-color-scheme:dark){:root{--card:#1d2128}}
body{font-family:system-ui,sans-serif;max-width:900px;margin:auto;padding:16px}
#grid{columns:2 320px;column-gap:12px}
.card{background:var(--card);border-radius:24px;padding:14px 18px;margin-bottom:12px;break-inside:avoid}
h2{font-size:1rem;margin:0 0 8px}
.row{display:flex;justify-content:space-between;gap:12px;padding:4px 0}
.row span:last-child{text-align:right;overflow-wrap:anywhere}
.long{display:block;padding:4px 0}
button,input,a.b{font:inherit;padding:10px 18px;border-radius:20px;border:1px solid #888;background:none;color:inherit;text-decoration:none;cursor:pointer}
nav{display:flex;flex-wrap:wrap;gap:8px;margin-bottom:12px}
[hidden]{display:none}
</style></head><body>
<h1>MLControl</h1>
<form id="login" hidden><p>Scrivi la chiave mostrata sul telefono.</p>
<input id="key" autocomplete="off" autocapitalize="none"> <button>Entra</button></form>
<p id="status"></p>
<div id="app" hidden>
<nav><button id="ring">Fai suonare</button><button id="stop">Ferma</button>
<a class="b" id="map" target="_blank" rel="noreferrer" hidden>Apri la mappa</a><button id="out">Esci</button></nav>
<div id="grid"></div></div>
<script>
var el=function(i){return document.getElementById(i)};
var key='';try{key=localStorage.getItem('key')||''}catch(e){}
function save(v){key=v;try{localStorage.setItem('key',v)}catch(e){}}
function card(title,rows){
  var c=document.createElement('div');c.className='card';
  var h=document.createElement('h2');h.textContent=title;c.appendChild(h);
  rows.forEach(function(r){
    var d=document.createElement('div');d.className=r[1].length>60?'long':'row';
    if(d.className==='row'){var a=document.createElement('span');a.textContent=r[0];d.appendChild(a)}
    var b=document.createElement('span');b.textContent=r[1];d.appendChild(b);c.appendChild(d)});
  return c}
function show(logged){el('app').hidden=!logged;el('login').hidden=logged}
function load(){
  if(!key){show(false);return}
  fetch('/api/info',{headers:{'X-Key':key}}).then(function(r){
    if(r.status===401){save('');show(false);el('status').textContent='Chiave errata';return}
    if(!r.ok)throw new Error();
    return r.json().then(function(d){
      show(true);el('status').textContent='Aggiornato alle '+new Date().toLocaleTimeString('it-IT');
      var g=el('grid');g.textContent='';
      var alerts=d.alerts.slice().reverse().slice(0,10).map(function(a){
        return [new Date(a.time).toLocaleString('it-IT'),a.text]});
      if(alerts.length)g.appendChild(card('Avvisi',alerts));
      d.sections.forEach(function(s){g.appendChild(card(s.title,s.rows))});
      el('map').hidden=!d.map;if(d.map)el('map').href=d.map})
  }).catch(function(){el('status').textContent='Telefono non raggiungibile'})}
function post(p){fetch(p,{method:'POST',headers:{'X-Key':key}})}
el('login').onsubmit=function(e){e.preventDefault();save(el('key').value.trim());el('status').textContent='';load()};
el('ring').onclick=function(){post('/api/ring')};
el('stop').onclick=function(){post('/api/stop')};
el('out').onclick=function(){save('');el('status').textContent='';show(false)};
load();setInterval(load,10000);
</script></body></html>
"""
