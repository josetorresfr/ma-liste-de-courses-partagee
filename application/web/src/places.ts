// Trouve le magasin de chaque achat, dans le répertoire gardé par ce navigateur. La position n'est gardée que si le
// magasin reste à trouver, et ne part vers le serveur que hors du répertoire (GEN-7). Mêmes règles que Places.kt.

import { forget, place, type Item, type Position, type Shop, type State } from "./library";
import { plain, sameDay } from "./texts";

export const MINUTE = 60_000;
export const DAY = 24 * 60 * MINUTE;
/** Au-delà de cette marge d'erreur en mètres, la position ne désigne pas un magasin. */
export const PRECISE = 100;
/** Rayon de recherche (MAG-3). */
export const NEAR = 150;
/** Sans magasin connu dans ce rayon, l'appareil est sans doute hors du répertoire (REC-3). */
const FAR = 5_000;

export interface Fix { lat: number; lon: number; at: number }
export interface Place { shop: Shop; lat: number; lon: number; radius: number; search: string }
export interface Directory { version: string; online: boolean; places: Place[] }

type Row = [string, string | null, string, string | null, string | null, number, number, number];
export interface DirectoryJson { format: number; online: boolean; stores: Row[] }

export const readDirectory = (version: string, json: DirectoryJson): Directory => ({
  version, online: json.online,
  places: json.stores.map(([id, brand, name, commune, address, lat, lon, radius]) => ({
    shop: { id, brand, name, commune, address }, lat, lon, radius, search: plain([name, commune].filter(Boolean).join(" ")),
  })),
});

/** Assez exact pour quelques kilomètres. */
export const meters = (lat1: number, lon1: number, lat2: number, lon2: number) =>
  Math.hypot((lon2 - lon1) * Math.cos((((lat1 + lat2) / 2) * Math.PI) / 180), lat2 - lat1) * 111_195;

/** Du plus proche au plus loin, en comptant depuis les murs. */
export const around = (directory: Directory | null, lat: number, lon: number, distance: number): Shop[] =>
  (directory?.places ?? []).map((p) => [meters(lat, lon, p.lat, p.lon) - p.radius, p.shop] as const)
    .filter(([far]) => far <= distance).sort((a, b) => a[0] - b[0]).map(([, shop]) => shop);

const shopsNear = (directory: Directory | null, p: Position) => p.candidates ?? around(directory, p.lat, p.lon, NEAR);

function wait(s: State, position: Position) {
  forget(s, position.purchaseId);
  s.positions.push(position);
}

/** Associe le magasin, garde la position, ou l'oublie. `found` : la réponse du serveur, hors du répertoire. */
export function resolve(s: State, directory: Directory | null, position: Position, found?: Shop[]) {
  const { answer } = s;
  const { itemId, purchaseId, lat, lon, at } = position;
  if (answer && at - answer.at < 120 * MINUTE && meters(answer.lat, answer.lon, lat, lon) <= NEAR) {
    return answer.shop ? place(s, itemId, purchaseId, answer.shop, false) : forget(s, purchaseId);
  }
  const shops = found ?? shopsNear(directory, position);
  if (shops.length === 1) place(s, itemId, purchaseId, shops[0]!, false);
  else if (shops.length > 1) wait(s, found ? { ...position, candidates: found } : position);
  else if (found || (directory && !elsewhere(directory, position))) forget(s, purchaseId);
  else wait(s, position); // Demandé au serveur à la prochaine synchronisation, ou répertoire pas encore reçu
}

/** Hors des régions du répertoire, alors que le serveur en connaît d'autres. */
export const elsewhere = (directory: Directory, p: Position) => directory.online && !around(directory, p.lat, p.lon, FAR).length;

/** Sans position utile, le magasin de mon dernier achat, s'il est récent (MAG-5). */
export function previous(s: State, itemId: string, purchase: string, at: number) {
  const mine = Object.values(s.items).filter((i) => i.buyerId === s.me?.id && i.store && i.id !== itemId && i.boughtAt! >= at - 30 * MINUTE);
  const last = mine.sort((a, b) => b.boughtAt! - a.boughtAt!)[0];
  if (last) place(s, itemId, purchase, last.store, false);
}

/** « Dans quel magasin êtes-vous ? » (MAG-4) */
export function question(s: State, directory: Directory | null): { position: Position; shops: Shop[] } | null {
  for (const position of [...s.positions].sort((a, b) => b.at - a.at)) {
    if (s.items[position.itemId]?.purchaseId !== position.purchaseId) continue;
    const shops = shopsNear(directory, position).slice(0, 6);
    if (shops.length > 1) return { position, shops };
  }
  return null;
}

/** `shop` vide : aucun des magasins proposés. La réponse vaut 2 heures dans le même rayon. */
export function reply(s: State, here: Position, shop: Shop | null, now = Date.now()) {
  s.answer = { shop, lat: here.lat, lon: here.lon, at: now };
  for (const p of s.positions) {
    if (meters(here.lat, here.lon, p.lat, p.lon) > NEAR) continue;
    if (shop) place(s, p.itemId, p.purchaseId, shop, true);
    else forget(s, p.purchaseId);
  }
}

/** Choix à la main, étendu si demandé aux articles de la même course (MAG-7). */
export function choose(s: State, directory: Directory | null, items: Item[], shop: Shop | null, last: Fix | null, now = Date.now()) {
  const named = shop && directory?.places.find((p) => p.shop.brand && p.shop.name.toLowerCase() === shop.name.toLowerCase());
  const known = shop && { ...shop, brand: shop.brand ?? (named ? named.shop.brand : null) };
  for (const item of items) if (item.purchaseId) place(s, item.id, item.purchaseId, known, true);
  // Le prochain achat au même endroit suit ce choix, au lieu de répéter l'erreur
  const recent = items.some((i) => i.buyerId === s.me?.id && now - i.boughtAt! < 120 * MINUTE);
  if (known && recent && last && now - last.at < 120 * MINUTE) s.answer = { shop: known, lat: last.lat, lon: last.lon, at: now };
}

/** Des magasins à proposer : proches d'abord, ou ceux qui portent ces mots. */
export function suggestions(directory: Directory | null, typed: string, last: Fix | null, now = Date.now()): Shop[] {
  const words = plain(typed).split(" ").filter(Boolean);
  if (!words.length) return last && now - last.at < 30 * MINUTE ? around(directory, last.lat, last.lon, 500).slice(0, 8) : [];
  const text = ({ shop }: Place) => `${shop.name} ${shop.commune ?? ""}`;
  return (directory?.places ?? []).filter((p) => words.every((w) => p.search.includes(w)))
    .sort((a, b) => Number(!a.shop.brand) - Number(!b.shop.brand) || text(a).localeCompare(text(b), "fr")).slice(0, 40).map((p) => p.shop);
}

/** Les articles de la même liste achetés par la même personne le même jour (MAG-7). */
export const sameTrip = (item: Item, all: Item[]) =>
  all.filter((i) => i.id !== item.id && i.listId === item.listId && i.boughtAt !== null && i.buyerId === item.buyerId && sameDay(i.boughtAt, item.boughtAt!));
