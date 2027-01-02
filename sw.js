const C='juplay-v102',F=['./','index.html','assets/manifest.webmanifest','assets/icon-192.png','assets/icon-512.png','assets/icon-180.png'];
self.addEventListener('message',e=>{if(e.data&&e.data.type==='SKIP_WAITING')self.skipWaiting()});
self.addEventListener('install',e=>e.waitUntil(
 caches.open(C).then(c=>Promise.all(F.map(u=>fetch(u,{cache:'reload'}).then(r=>{if(r.ok)return c.put(u,r)}).catch(()=>{}))))
 .then(()=>self.skipWaiting())));
self.addEventListener('activate',e=>e.waitUntil(
 caches.keys().then(ks=>Promise.all(ks.filter(k=>k.startsWith('juplay-')&&k!==C).map(k=>caches.delete(k))))
 .then(()=>clients.claim())));
self.addEventListener('fetch',e=>{
 if(e.request.method!=='GET')return;
 const u=new URL(e.request.url);
 if(u.origin!==location.origin)return;
 const path=u.pathname;
 const isShell=e.request.mode==='navigate'||path.endsWith('/')||path.endsWith('/index.html');
 const isVersion=path.endsWith('/version.json');
 const isSW=path.endsWith('/sw.js');
 if(isVersion||isSW){e.respondWith(fetch(e.request,{cache:'no-store'}));return}
 if(isShell){
  e.respondWith(fetch(e.request,{cache:'no-store'}).then(r=>{
   if(r.ok){const cp=r.clone();caches.open(C).then(c=>c.put('index.html',cp))}
   return r}).catch(()=>caches.match('index.html',{ignoreSearch:true})));
  return}
 e.respondWith(caches.match(e.request,{ignoreSearch:true}).then(hit=>{
  const net=fetch(e.request).then(r=>{
   if(r.ok){const cp=r.clone();caches.open(C).then(c=>c.put(e.request,cp))}
   return r}).catch(()=>hit);
  return hit||net}))});
