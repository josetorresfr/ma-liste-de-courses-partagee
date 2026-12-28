// La copie locale : une base du navigateur (IndexedDB), partagée par les onglets et par le service worker (sw.js).

import { empty, type State } from "./library";

const memory = new Map<string, unknown>();
let opened: Promise<IDBDatabase | null> | undefined;

/** Sans base, par exemple dans certaines fenêtres privées, tout reste en mémoire. */
const open = () => (opened ??= new Promise((done) => {
  try {
    const request = indexedDB.open("courses", 1);
    request.onupgradeneeded = () => request.result.createObjectStore("kv");
    request.onsuccess = () => done(request.result);
    request.onerror = () => done(null);
  } catch {
    done(null);
  }
}));

/** Lit, laisse `edit` modifier, puis garde le tout sans qu'un autre onglet s'intercale. */
async function update<V, R>(key: string, edit: (value: V | undefined) => { value: V; result: R }): Promise<R> {
  const db = await open();
  if (!db) {
    const { value, result } = edit(structuredClone(memory.get(key)) as V | undefined);
    memory.set(key, value);
    return result;
  }
  return new Promise((done, failed) => {
    const transaction = db.transaction("kv", "readwrite");
    const store = transaction.objectStore("kv");
    const request = store.get(key);
    let result: R;
    request.onsuccess = () => {
      try {
        const next = edit(request.result as V | undefined);
        result = next.result;
        store.put(next.value, key);
      } catch (e) {
        transaction.abort();
        failed(e);
      }
    };
    transaction.oncomplete = () => done(result);
    transaction.onerror = transaction.onabort = () => failed(transaction.error);
  });
}

/** Change l'état, et renvoie aussi le nouveau. */
export const change = <R>(edit: (state: State) => R) =>
  update<State, { state: State; result: R }>("state", (old) => {
    const state = old ?? empty();
    const result = edit(state);
    return { value: state, result: { state, result } };
  });

export async function read<V>(key: string): Promise<V | undefined> {
  const db = await open();
  if (!db) return memory.get(key) as V | undefined;
  return new Promise((done, failed) => {
    const request = db.transaction("kv").objectStore("kv").get(key);
    request.onsuccess = () => done(request.result as V | undefined);
    request.onerror = () => failed(request.error);
  });
}

export const write = <V>(key: string, value: V) => update<V, void>(key, () => ({ value, result: undefined }));
