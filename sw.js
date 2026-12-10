'use strict';

const cacheName = 'nota-lunas-v4';
const assets = [
  './index.html', './style.css?v=4', './app.js?v=4', './qr.js',
  './app.webmanifest?v=3', './icon-192.png?v=3', './icon-512.png?v=3'
];

self.addEventListener('install', (event) => {
  event.waitUntil(caches.open(cacheName).then((cache) => cache.addAll(assets)));
});
self.addEventListener('activate', (event) => {
  event.waitUntil(caches.keys().then((keys) => Promise.all(keys
    .filter((key) => key.startsWith('nota-lunas-') && key !== cacheName)
    .map((key) => caches.delete(key)))));
});
self.addEventListener('fetch', (event) => {
  const request = event.request;
  if (request.method !== 'GET' || new URL(request.url).origin !== self.location.origin) return;
  if (request.mode === 'navigate') {
    event.respondWith(fetch(request).catch(() => caches.match('./index.html')));
    return;
  }
  if (assets.some((asset) => new URL(asset, self.registration.scope).href === request.url)) {
    event.respondWith(caches.match(request).then((cached) => cached || fetch(request)));
  }
});
