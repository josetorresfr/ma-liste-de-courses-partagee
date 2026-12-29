// Les listes de ce navigateur. Une action change la copie locale et rejoint la file d'envoi en une fois : elle se
// voit aussitôt et n'est jamais perdue (GEN-2, HLG-2). La copie contient ce que dit le serveur, plus les actions en
// attente, rejouées par `apply` après chaque réception. Mêmes règles que Library.kt et operations.py.

import { t, type Language } from "./i18n";

export interface Member { id: string; first_name: string; administrator: boolean }
export interface Household { id: string; name: string; members: Member[] }
export interface Wanted { lists: boolean; items: boolean; purchases: boolean }
export interface Me { id: string; first_name: string; household: Household | null; notifications: Wanted; language: Language | null }

export interface Shop { id: string | null; brand: string | null; name: string; commune: string | null; address: string | null }

export interface ShoppingList {
  id: string; name: string; createdAt: number; archivedAt: number | null; archivedAuto: boolean; deletedAt: number | null;
}

export interface Item {
  id: string; listId: string; name: string; quantity: string | null; note: string | null; createdAt: number; deletedAt: number | null;
  purchaseId: string | null; boughtAt: number | null; buyerId: string | null; buyerName: string | null;
  store: Shop | null; storeManual: boolean;
}

export type Kind = "DOUBLE" | "NOT_DELETED" | "LIST_HAS_PURCHASES" | "LIST_CHANGED";
export interface Notice { target: string; kind: Kind }

/** Un achat dont le magasin reste à trouver. La position ne quitte pas ce navigateur (GEN-7). */
export interface Position { purchaseId: string; itemId: string; lat: number; lon: number; at: number; candidates?: Shop[] }

/** La réponse à « Dans quel magasin êtes-vous ? » (MAG-4) */
export interface Answer { shop: Shop | null; lat: number; lon: number; at: number }

export interface Operation {
  id: string; kind: string; target: string; at: string;
  name?: string; quantity?: string | null; note?: string | null; list_id?: string; purchase?: string | null;
  store?: Shop | null; manual?: boolean; base?: number;
}

export interface Choices {
  location: boolean; locationAccepted: boolean; locationExplained: boolean; alertsExplained: boolean;
  /** Sans choix, celle du navigateur. */
  language?: Language;
}

export interface State {
  me: Me | null;
  lists: Record<string, ShoppingList>;
  items: Record<string, Item>;
  waiting: Operation[];
  notices: Notice[];
  revision: number;
  epoch: string | null;
  positions: Position[];
  answer: Answer | null;
  choices: Choices;
  /** L'identifiant de ce navigateur pour les notifications. */
  device: string;
}

/** Donné une seule fois : tous les onglets partagent la même copie. */
export const empty = (): State => ({
  me: null, lists: {}, items: {}, waiting: [], notices: [], revision: 0, epoch: null, positions: [], answer: null,
  choices: { location: true, locationAccepted: false, locationExplained: false, alertsExplained: false },
  device: crypto.randomUUID(),
});

export const isAdministrator = (me: Me) => me.household?.members.some((m) => m.id === me.id && m.administrator) ?? false;
export const title = (shop: Shop) => [shop.name, shop.commune].filter(Boolean).join(" ");

/** Les listes visibles, de la plus récente à la plus ancienne. */
export const lists = (s: State) => Object.values(s.lists).filter((l) => l.deletedAt === null).sort((a, b) => b.createdAt - a.createdAt);
export const itemsOf = (s: State, list: string) =>
  Object.values(s.items).filter((i) => i.listId === list && i.deletedAt === null).sort((a, b) => a.createdAt - b.createdAt);

// Actions

type More = Omit<Partial<Operation>, "id" | "kind" | "target" | "at">;

function act(s: State, kind: string, target: string, more: More = {}): string {
  const op: Operation = { id: crypto.randomUUID(), kind, target, at: new Date().toISOString(), ...more };
  apply(s, op);
  s.waiting.push(op);
  return op.id;
}

const content = (name: string, quantity: string | null, note: string | null) =>
  ({ name: name.trim(), quantity: quantity?.trim() || null, note: note?.trim() || null });

export function createList(s: State, name: string): string {
  const id = crypto.randomUUID();
  act(s, "list.create", id, { name: name.trim() });
  return id;
}
export const renameList = (s: State, id: string, name: string) => act(s, "list.rename", id, { name: name.trim() });
export const archive = (s: State, id: string) => act(s, "list.archive", id);
export const reopen = (s: State, id: string) => act(s, "list.reopen", id);
export const deleteList = (s: State, id: string) => act(s, "list.delete", id, { base: s.revision });

export function add(s: State, list: string, name: string): string {
  const id = crypto.randomUUID();
  act(s, "item.add", id, { list_id: list, ...content(name, null, null) });
  return id;
}
export const edit = (s: State, id: string, name: string, quantity: string | null, note: string | null) =>
  act(s, "item.edit", id, content(name, quantity, note));
/** Renvoie le numéro de l'achat. */
export const buy = (s: State, id: string) => act(s, "item.buy", id);
export function unbuy(s: State, item: Item) {
  act(s, "item.unbuy", item.id, { purchase: item.purchaseId });
  forget(s, item.purchaseId); // ART-5
}
export const remove = (s: State, item: Item) => act(s, "item.delete", item.id, { purchase: item.purchaseId });
export const restore = (s: State, id: string) => act(s, "item.restore", id);

/** Le magasin d'un achat, reconnu ou choisi à la main. Sans effet si l'achat a été annulé entre-temps. */
export function place(s: State, item: string, purchase: string, store: Shop | null, manual: boolean) {
  forget(s, purchase);
  if (s.items[item]?.purchaseId === purchase) act(s, "item.store", item, { purchase, store, manual });
}

export function forget(s: State, purchase: string | null) {
  s.positions = s.positions.filter((p) => p.purchaseId !== purchase);
}

export function dismiss(s: State, notice: Notice) {
  s.notices = s.notices.filter((n) => n.target !== notice.target || n.kind !== notice.kind);
}

function notice(s: State, target: string, kind: Kind) {
  dismiss(s, { target, kind });
  s.notices.push({ target, kind });
}

const NOT_BOUGHT = { purchaseId: null, boughtAt: null, buyerId: null, buyerName: null, store: null, storeManual: false };

/** L'effet d'une action, avec les règles du serveur. */
export function apply(s: State, op: Operation) {
  const at = Date.parse(op.at);
  if (op.kind === "list.create") {
    s.lists[op.target] ??= { id: op.target, name: op.name!, createdAt: at, archivedAt: null, archivedAuto: false, deletedAt: null };
    return;
  }
  if (op.kind === "item.add") {
    if (s.items[op.target]) return;
    const { name, quantity, note } = op;
    s.items[op.target] = {
      id: op.target, listId: op.list_id!, name: name!, quantity: quantity ?? null, note: note ?? null, createdAt: at, deletedAt: null, ...NOT_BOUGHT,
    };
    revive(s, op.list_id!);
    return settle(s, op.list_id!, false, at);
  }
  const list = s.lists[op.target];
  if (op.kind.startsWith("list.")) {
    if (!list) return;
    if (op.kind === "list.rename") list.name = op.name!;
    if (op.kind === "list.archive") Object.assign(list, { archivedAt: list.archivedAt ?? at, archivedAuto: false });
    if (op.kind === "list.reopen") Object.assign(list, { archivedAt: null, archivedAuto: false });
    if (op.kind === "list.delete") list.deletedAt = at;
    return;
  }
  const item = s.items[op.target];
  if (!item) return;
  let finishing = false;
  switch (op.kind) {
    case "item.edit":
      Object.assign(item, { name: op.name, quantity: op.quantity, note: op.note });
      break;
    case "item.buy":
      // Un achat déjà connu est rejoué : la liste reçue entre-temps n'est peut-être plus classée
      finishing = !item.purchaseId || item.purchaseId === op.id;
      if (item.purchaseId !== op.id && item.boughtAt !== null && item.boughtAt <= at) return;
      revive(s, item.listId);
      Object.assign(item, NOT_BOUGHT, {
        purchaseId: op.id, boughtAt: at, buyerId: s.me?.id ?? null, buyerName: s.me?.first_name ?? null, deletedAt: null,
      });
      break;
    case "item.unbuy":
      if (item.purchaseId !== op.purchase) return;
      Object.assign(item, NOT_BOUGHT);
      break;
    case "item.store":
      if (item.purchaseId !== op.purchase || (item.storeManual && !op.manual)) return;
      Object.assign(item, { store: op.store, storeManual: op.manual });
      break;
    case "item.delete":
      if (item.purchaseId && item.purchaseId !== op.purchase) return;
      finishing = !item.purchaseId && item.deletedAt === null;
      item.deletedAt = at;
      break;
    case "item.restore":
      revive(s, item.listId);
      item.deletedAt = null;
      break;
    default:
      return;
  }
  settle(s, item.listId, finishing, at);
}

/** Classe la liste dont tout est acheté (LIS-4), et la rouvre si un article est de nouveau à acheter (LIS-8). */
function settle(s: State, id: string, finishing: boolean, at: number) {
  const list = s.lists[id];
  if (!list) return;
  const items = itemsOf(s, id);
  if (items.some((i) => !i.purchaseId)) {
    if (list.archivedAuto) Object.assign(list, { archivedAt: null, archivedAuto: false });
  } else if (finishing && items.length && list.archivedAt === null && list.deletedAt === null) {
    Object.assign(list, { archivedAt: at, archivedAuto: true });
  }
}

function revive(s: State, id: string) {
  const list = s.lists[id];
  if (list) list.deletedAt = null;
}

// Synchronisation

interface ListJson { id: string; name: string; created_at: string; archived_at: string | null; archived_auto: boolean; deleted_at: string | null }
interface ItemJson {
  id: string; list_id: string; name: string; quantity: string | null; note: string | null; created_at: string; deleted_at: string | null;
  purchase_id: string | null; bought_at: string | null; buyer_id: string | null; buyer_name: string | null; store: Shop | null; store_manual: boolean;
}
export interface Changes { epoch: string; reset: boolean; lists: ListJson[]; items: ItemJson[]; revision: number; more: boolean }
export interface Result { id: string; code: string | null }

const time = (text: string | null) => (text === null ? null : Date.parse(text));

function clearContent(s: State) {
  Object.assign(s, { lists: {}, items: {}, revision: 0 });
}

/** Tout effacer : déconnexion, autre personne, ou foyer quitté (FOY-4). Les réglages du navigateur restent. */
export const clear = (s: State) => Object.assign(s, { ...empty(), choices: s.choices, device: s.device });

/** Garde ce que le serveur dit de la personne. Un autre foyer, ou plus de foyer : rien n'est gardé de l'ancien. */
export function know(s: State, me: Me) {
  if (s.me && (s.me.id !== me.id || s.me.household?.id !== me.household?.id)) clear(s);
  s.me = me;
  // Gardée après la déconnexion : la personne suivante ne lit peut-être que celle-là
  if (me.language) s.choices.language = me.language;
}

/** Les actions envoyées, et ce que le serveur en a fait. */
export function sent(s: State, batch: Operation[], results: Result[]) {
  const codes = new Map(results.map((r) => [r.id, r.code]));
  for (const op of batch) {
    const code = codes.get(op.id);
    if (code === "INVALID" || code === "NOT_FOUND") clearContent(s); // Le serveur dira l'état réel
    else if (code === "ALREADY_BOUGHT") notice(s, op.target, op.kind === "item.buy" ? "DOUBLE" : "NOT_DELETED");
    else if (code === "LIST_HAS_PURCHASES" || code === "LIST_CHANGED") notice(s, op.target, code);
  }
  s.waiting = s.waiting.filter((op) => !codes.has(op.id));
}

/** Une page de changements. Renvoie vrai s'il en reste. */
export function received(s: State, page: Changes): boolean {
  if (page.reset) clearContent(s);
  else {
    for (const l of page.lists) {
      s.lists[l.id] = {
        id: l.id, name: l.name, createdAt: time(l.created_at)!, archivedAt: time(l.archived_at), archivedAuto: l.archived_auto, deletedAt: time(l.deleted_at),
      };
    }
    for (const i of page.items) {
      const old = s.items[i.id];
      const boughtAt = time(i.bought_at);
      // Mon achat a cédé la place à un achat plus ancien (CNF-1)
      const mine = old?.purchaseId && old.buyerId === s.me?.id;
      if (mine && i.buyer_id !== s.me?.id && boughtAt !== null && boughtAt <= old.boughtAt!) notice(s, i.id, "DOUBLE");
      s.items[i.id] = {
        id: i.id, listId: i.list_id, name: i.name, quantity: i.quantity, note: i.note, createdAt: time(i.created_at)!, deletedAt: time(i.deleted_at),
        purchaseId: i.purchase_id, boughtAt, buyerId: i.buyer_id, buyerName: i.buyer_name, store: i.store, storeManual: i.store_manual,
      };
    }
    s.revision = page.revision;
  }
  s.epoch = page.epoch;
  // Ce qui attend encore n'est jamais écrasé par ce qui arrive
  if (!page.more) for (const op of s.waiting) apply(s, op);
  return page.reset || page.more;
}

/** Ce que le serveur n'a pas pu faire (CNF-1, CNF-2, LIS-5), en clair. */
export function noticeText(s: State, { target, kind }: Notice): string | null {
  const item = s.items[target];
  const list = s.lists[target];
  if (kind === "DOUBLE" || kind === "NOT_DELETED") {
    if (!item) return null;
    const { name, buyerName: buyer } = item;
    if (kind === "DOUBLE") return buyer ? t("noticeDouble", { buyer, name }) : t("noticeDoubleSomeone", { name });
    return buyer ? t("noticeNotDeleted", { buyer, name }) : t("noticeNotDeletedSomeone", { name });
  }
  if (!list) return null;
  return t(kind === "LIST_CHANGED" ? "noticeListChanged" : "noticeListPurchases", { name: list.name });
}
