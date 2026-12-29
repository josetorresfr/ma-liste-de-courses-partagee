// Ouvre le site sans réseau, et affiche les notifications (NOT-4, NOT-5, NOT-7). La construction remplit FILES.
const FILES = __FILES__;
const CACHE = "courses-__VERSION__";
/** Ces adresses vont toujours au serveur. */
const SERVER = /^\/(api|webapi|auth|oauth2|application)(\/|$)/;

self.addEventListener("install", (event) => {
  event.waitUntil(caches.open(CACHE).then((cache) => cache.addAll(FILES)).then(() => self.skipWaiting()));
});

self.addEventListener("activate", (event) => {
  event.waitUntil((async () => {
    for (const name of await caches.keys()) if (name.startsWith("courses-") && name !== CACHE) await caches.delete(name);
    await self.clients.claim();
  })());
});

self.addEventListener("fetch", (event) => {
  const { request } = event;
  const url = new URL(request.url);
  if (request.method !== "GET" || url.origin !== location.origin || SERVER.test(url.pathname)) return;
  const wanted = request.mode === "navigate" ? "/" : request;
  event.respondWith(caches.match(wanted, { cacheName: CACHE }).then((found) => found ?? fetch(request)));
});

/** La personne connectée dans ce navigateur : voir db.ts. */
const person = () => new Promise((done) => {
  const open = indexedDB.open("courses", 1);
  open.onupgradeneeded = () => open.result.createObjectStore("kv");
  open.onerror = () => done(null);
  open.onsuccess = () => {
    const read = open.result.transaction("kv").objectStore("kv").get("state");
    read.onsuccess = () => done(read.result?.me?.id ?? null);
    read.onerror = () => done(null);
  };
});

/** La page est-elle à cette adresse ? Elle seule le sait : `url` reste celle de son ouverture. */
const shows = (page, path) => new Promise((done) => {
  const { port1, port2 } = new MessageChannel();
  port1.onmessage = ({ data }) => done(data === path);
  setTimeout(() => done(false), 1_000);
  page.postMessage({ where: true }, [port2]);
});

const NAMES = { fr: "Ma liste de courses", en: "My shopping list" };

self.addEventListener("push", (event) => {
  event.waitUntil((async () => {
    const data = event.data?.json();
    // Destiné à la personne précédente, si le serveur n'a pas su qu'elle s'est déconnectée
    if (!data || data.user !== (await person())) return;
    const pages = await self.clients.matchAll({ type: "window" });
    const visible = pages.filter((p) => p.visibilityState === "visible");
    if ((await Promise.all(visible.map((p) => shows(p, `/liste/${data.list}`)))).includes(true)) return;
    const shown = await self.registration.getNotifications({ tag: data.id });
    if (shown.some((n) => Number(n.data.version) >= Number(data.version))) return; // Arrivé dans le désordre
    await self.registration.showNotification(NAMES[data.language] ?? NAMES.fr, {
      body: data.text, tag: data.id, renotify: false, lang: data.language ?? "fr", icon: "/icon-192.png", badge: "/badge.png",
      data: { list: data.list, version: data.version },
    });
  })());
});

self.addEventListener("notificationclick", (event) => {
  event.notification.close();
  const { list } = event.notification.data;
  event.waitUntil((async () => {
    const [page] = await self.clients.matchAll({ type: "window" });
    if (!page) return self.clients.openWindow(`/liste/${list}`);
    page.postMessage({ open: list });
    await page.focus();
  })());
});
