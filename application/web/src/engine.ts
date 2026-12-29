// Ce que fait l'application, sans les écrans : garder, synchroniser, écouter, situer un achat, prévenir.

import { useSyncExternalStore } from "react";
import { ApiError, call, Offline, request, SignedOut } from "./api";
import { change, read, write } from "./db";
import { browserLanguage, language, setLanguage, type Language } from "./i18n";
import { empty, know, received, sent, type Changes, type Item, type Me, type Result, type Shop, type State } from "./library";
import * as library from "./library";
import * as places from "./places";
import { DAY, MINUTE, PRECISE, type Directory, type DirectoryJson, type Fix } from "./places";

export interface View {
  ready: boolean;
  /** `false` : le serveur demande une connexion. */
  signedIn: boolean;
  offline: boolean;
  state: State;
  directory: Directory | null;
  /** Les achats dont le magasin est en cours de recherche. */
  searching: ReadonlySet<string>;
  /** Au premier achat, avant la demande du navigateur (MAG-10). */
  explaining: boolean;
  /** La clé du serveur pour les notifications, s'il en envoie aux navigateurs. */
  pushKey: string | null;
  permission: NotificationPermission | null;
}

const canPush = "serviceWorker" in navigator && "PushManager" in globalThis && "Notification" in globalThis;
const permission = () => (canPush ? Notification.permission : null);

let view: View = {
  ready: false, signedIn: true, offline: false, state: empty(), directory: null, searching: new Set(), explaining: false,
  pushKey: null, permission: permission(),
};
const listeners = new Set<() => void>();
const tabs = new BroadcastChannel("courses");

function show(next: Partial<View>) {
  view = { ...view, ...next };
  setLanguage(view.state.choices.language ?? browserLanguage());
  for (const listener of listeners) listener();
}

export const useView = () => useSyncExternalStore((listener) => (listeners.add(listener), () => listeners.delete(listener)), () => view);
export const current = () => view;

/** Garde un changement, l'affiche ici et dans les autres onglets. */
async function keep<R>(edit: (state: State) => R): Promise<R> {
  const { state, result } = await change(edit);
  show({ state });
  tabs.postMessage("state");
  return result;
}

/** Une action de la personne : enregistrée et affichée tout de suite, envoyée dès que possible. */
export async function act<R>(edit: (state: State) => R): Promise<R> {
  const result = await keep(edit);
  void synchronise();
  return result;
}

// Synchronisation

let running: Promise<void> | null = null;
let again = false;

/** Envoie ce qui attend, puis reçoit ce qui a changé. Un seul onglet à la fois. */
export function synchronise(): Promise<void> {
  if (running) {
    again = true;
    return running;
  }
  running = (async () => {
    do {
      again = false;
      try {
        await navigator.locks.request("sync", exchange);
        show({ offline: false, signedIn: true });
      } catch (e) {
        if (e instanceof SignedOut) show({ signedIn: false, offline: false });
        else if (e instanceof Offline) show({ offline: true });
        // Le foyer a pu changer entre deux appels : la prochaine fois le dira
        else if (!(e instanceof ApiError)) throw e;
        return;
      }
    } while (again);
    // À part : un long téléchargement ne doit pas retarder les listes
    void quietly(refreshStores);
    void quietly(registerBrowser);
  })().finally(() => { running = null; });
  return running;
}

async function exchange() {
  const me = await call<Me>("GET", "/me");
  let state = await keep((s) => (know(s, me), s));
  if (!me.household) return;
  while (state.waiting.length) {
    const batch = state.waiting.slice(0, 100);
    const { results } = await call<{ results: Result[] }>("POST", "/operations", { operations: batch });
    if (!batch.every((op) => results.some((r) => r.id === op.id))) throw new Offline();
    state = await keep((s) => (sent(s, batch, results), s));
  }
  for (let more = true; more; ) {
    // Relu dans la base, pas à l'écran : un autre onglet a pu avancer
    const { revision, epoch } = state;
    const page = await call<Changes>("GET", `/changes?since=${revision}${epoch ? `&epoch=${epoch}` : ""}`);
    [more, state] = await keep((s) => [received(s, page), s]);
  }
}

/** Sans gravité si cela échoue : la prochaine synchronisation réessaiera. */
async function quietly(action: () => Promise<unknown>) {
  try {
    await action();
  } catch (e) {
    if (!(e instanceof Offline || e instanceof ApiError || e instanceof SignedOut)) console.warn(e);
  }
}

/** Écran ouvert : écoute le serveur, et revient dès que le réseau le permet (GEN-1). */
export function listen(): () => void {
  let source: EventSource | null = null;
  let timer = 0;
  let wait = 2_000;
  function connect() {
    clearTimeout(timer);
    source?.close();
    source = new EventSource("/webapi/v1/events");
    source.onmessage = () => {
      wait = 2_000;
      void synchronise();
    };
    source.onerror = () => {
      // Fin normale du flux, avec le jeton : le navigateur revient de lui-même. Sinon, on espace les essais
      if (source?.readyState !== EventSource.CLOSED) return void synchronise();
      timer = window.setTimeout(connect, wait);
      wait = Math.min(wait * 2, 30_000);
      void synchronise();
    };
  }
  const back = () => {
    wait = 2_000;
    connect();
  };
  // Un onglet caché n'a rien à afficher : il se met à jour en revenant
  const seen = () => (document.hidden ? (clearTimeout(timer), source?.close()) : back());
  const lost = () => show({ offline: true }); // Le bandeau apparaît tout de suite (HLG-1)
  if (!document.hidden) connect();
  document.addEventListener("visibilitychange", seen);
  window.addEventListener("online", back);
  window.addEventListener("offline", lost);
  return () => {
    clearTimeout(timer);
    source?.close();
    document.removeEventListener("visibilitychange", seen);
    window.removeEventListener("online", back);
    window.removeEventListener("offline", lost);
  };
}

/** Une demande qui a besoin du serveur tout de suite : la gestion du foyer (HLG-4). */
export async function online<T>(method: string, path: string, body?: unknown): Promise<T> {
  const answer = await call<T>(method, path, body);
  await synchronise();
  return answer;
}

/** Affichée tout de suite, puis gardée avec le compte s'il y en a un d'ouvert. */
export async function speak(wanted: Language) {
  await keep((s) => { s.choices.language = wanted; });
  if (view.signedIn && view.state.me) await online("PATCH", "/me", { language: wanted });
}

const reload = async () => {
  const state = (await read<State>("state")) ?? empty();
  const left = view.state.me && !state.me;
  show({ state });
  if (left) void synchronise(); // Déconnecté dans un autre onglet
};

export async function start() {
  tabs.onmessage = () => void reload();
  // L'état est créé avant tout : l'identifiant de ce navigateur ne change plus
  const { state } = await change(() => null);
  show({ ready: true, state, directory: (await read<Directory>("directory")) ?? null });
  void synchronise();
}

// Magasins

let last: Fix | null = null;
let finding: Promise<unknown> = Promise.resolve();
/** L'un après l'autre : six achats à la suite ne demandent qu'une position. */
const inTurn = <R>(action: () => Promise<R>): Promise<R> => {
  const turn = finding.then(action);
  finding = turn.catch(() => {});
  return turn;
};

const locate = () => new Promise<GeolocationPosition | null>((done) => {
  navigator.geolocation.getCurrentPosition(done, (e) => {
    if (e.code === e.PERMISSION_DENIED) void keep((s) => { s.choices.locationAccepted = false; });
    done(null);
  }, { enableHighAccuracy: true, maximumAge: 2 * MINUTE, timeout: 10_000 });
});

export const canLocate = "geolocation" in navigator;

/** L'achat est enregistré et affiché tout de suite ; son magasin suit quand il est connu (MAG-2). */
export async function buy(item: Item) {
  const purchase = await act((s) => library.buy(s, item.id));
  const { choices } = view.state;
  if (canLocate && choices.location && !choices.locationAccepted && !choices.locationExplained) show({ explaining: true });
  await situate(item.id, purchase);
}

async function situate(item: string, purchase: string) {
  const { location, locationAccepted } = view.state.choices;
  // Localisation refusée ou coupée : le magasin se choisit à la main, sans reprise du précédent (MAG-10, MAG-11)
  if (!canLocate || !location || !locationAccepted) return;
  show({ searching: new Set([...view.searching, purchase]) });
  try {
    await inTurn(async () => {
      const at = Date.now();
      if (!last || at - last.at >= 2 * MINUTE) {
        const found = await locate();
        last = found && found.coords.accuracy <= PRECISE ? { lat: found.coords.latitude, lon: found.coords.longitude, at } : null;
      }
      const fix = last;
      if (fix) await act((s) => places.resolve(s, view.directory, { purchaseId: purchase, itemId: item, lat: fix.lat, lon: fix.lon, at }));
      else if (view.state.choices.locationAccepted) await act((s) => places.previous(s, item, purchase, at));
    });
  } finally {
    show({ searching: new Set([...view.searching].filter((p) => p !== purchase)) });
  }
}

/** La réponse à l'explication, ou le bouton des réglages. Les achats tout juste faits en profitent. */
export async function allowLocation(accepted: boolean) {
  show({ explaining: false });
  await keep((s) => { Object.assign(s.choices, { locationExplained: true, locationAccepted: accepted }); });
  if (!accepted) return;
  const { me, items } = view.state;
  const recent = Object.values(items).filter((i) => i.buyerId === me?.id && !i.store && !i.storeManual && i.boughtAt! >= Date.now() - 5 * MINUTE);
  if (recent.length) for (const item of recent) await situate(item.id, item.purchaseId!);
  else await locate();
}

export const wantLocation = (wanted: boolean) => keep((s) => { s.choices.location = wanted; });
export const chooseStore = (items: Item[], shop: Shop | null) => act((s) => places.choose(s, view.directory, items, shop, last));
export const suggestions = (typed: string) => places.suggestions(view.directory, typed, last);

/** Le répertoire, une fois par jour au plus, puis les achats qui attendaient leur magasin. */
async function refreshStores() {
  if (!view.state.me?.household) return;
  const checked = (await read<number>("directory_checked")) ?? 0;
  if (Date.now() - checked > DAY || Date.now() < checked || !view.directory) {
    const known = view.directory?.version;
    const answer = await request("GET", "/stores/directory", undefined, known ? { "If-None-Match": `"${known}"` } : {});
    if (answer.status !== 304) {
      const json = (await answer.json()) as DirectoryJson;
      const version = answer.headers.get("ETag")?.replace(/^W\/|"/g, "") ?? "";
      if (json.format === 1) {
        const directory = places.readDirectory(version, json);
        await write("directory", directory);
        show({ directory });
      }
    }
    await write("directory_checked", Date.now());
  }
  const { directory } = view;
  if (!directory || !view.state.positions.length) return;
  await inTurn(async () => {
    for (const position of view.state.positions) {
      const old = position.at < Date.now() - 30 * DAY;
      const far = !old && !position.candidates && places.elsewhere(directory, position);
      const found = far ? (await call<{ stores: Shop[] }>("POST", "/stores/nearby", { lat: position.lat, lon: position.lon })).stores : undefined;
      if (old) await keep((s) => library.forget(s, position.purchaseId));
      // Une position qui attend une réponse de la personne reste telle quelle
      else if (far || !position.candidates) await keep((s) => places.resolve(s, directory, position, found));
    }
  });
  if (view.state.waiting.length) void synchronise();
}

// Notifications

const bytes = (key: string) => Uint8Array.from(atob(key.replaceAll("-", "+").replaceAll("_", "/")), (c) => c.charCodeAt(0));
let registered = "";

/** Donne au serveur l'adresse de ce navigateur, si les notifications sont permises. */
async function registerBrowser() {
  const { me, device } = view.state;
  if (!canPush || !me) return;
  const pushKey = view.pushKey ?? (await call<{ web_push_key: string | null }>("GET", "/server")).web_push_key;
  show({ pushKey, permission: permission() });
  if (!pushKey || Notification.permission !== "granted") return;
  const { pushManager } = await navigator.serviceWorker.ready;
  let subscription = await pushManager.getSubscription();
  const key = subscription?.options.applicationServerKey;
  // Le serveur a changé de clé : l'ancien abonnement ne sert plus
  if (subscription && key && String(new Uint8Array(key)) !== String(bytes(pushKey))) {
    await subscription.unsubscribe();
    subscription = null;
  }
  subscription ??= await pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: bytes(pushKey) });
  // Le serveur écrit les notifications dans la langue du compte ou, sans choix, dans celle de ce navigateur
  const registration = `${me.id} ${language()} ${subscription.endpoint}`;
  if (registered === registration) return;
  const { p256dh, auth } = subscription.toJSON().keys!;
  await call("PUT", `/devices/${device}`, { token: subscription.endpoint, p256dh, auth, language: language() });
  registered = registration;
}

export async function allowAlerts(accepted: boolean) {
  // Demandé d'abord : certains navigateurs exigent que ce soit la suite directe de l'appui
  if (accepted) await Notification.requestPermission();
  show({ permission: permission() });
  await keep((s) => { s.choices.alertsExplained = true; });
  await quietly(registerBrowser);
}

/** Ce qui concerne la liste affichée est vu : ses notifications disparaissent. */
export async function viewed(list: string) {
  if (!canPush) return;
  const registration = await navigator.serviceWorker.getRegistration();
  for (const shown of (await registration?.getNotifications()) ?? []) if (shown.data?.list === list) shown.close();
}

// Session

export const signIn = () => location.assign(`/oauth2/start?rd=${encodeURIComponent(location.pathname)}`);

/** Demande du réseau : sans lui, le cookie de connexion resterait. */
export async function signOut() {
  try {
    await call("DELETE", `/devices/${view.state.device}`);
  } catch (e) {
    if (!(e instanceof SignedOut)) throw e;
  }
  registered = "";
  const worker = canPush ? await navigator.serviceWorker.getRegistration() : undefined;
  await (await worker?.pushManager.getSubscription())?.unsubscribe();
  await keep(library.clear);
  location.assign("/oauth2/sign_out?rd=/");
}

export async function deleteAccount() {
  await call("DELETE", "/me");
  await keep(library.clear);
  location.assign("/oauth2/sign_out?rd=/");
}
