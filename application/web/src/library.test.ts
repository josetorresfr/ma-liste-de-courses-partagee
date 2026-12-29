import { beforeEach, expect, test } from "vitest";
import { setLanguage, t } from "./i18n";
import {
  add, archive, buy, createList, deleteList, edit, empty, itemsOf, know, noticeText, place, received, remove, reopen, restore, sent, unbuy,
  type Changes, type Me, type State,
} from "./library";
import { dictated, moment, oneMore, plain } from "./texts";

const me = (id = "marie", household: string | null = "maison"): Me => ({
  id, first_name: "Marie", notifications: { lists: true, items: true, purchases: true }, language: null,
  household: household ? { id: household, name: "Maison", members: [{ id, first_name: "Marie", administrator: true }] } : null,
});
const page = (more: Partial<Changes>): Changes => ({ epoch: "e", reset: false, lists: [], items: [], revision: 5, more: false, ...more });
const LIDL = { id: "w1", brand: "Q151954", name: "Lidl", commune: "Livry-Gargan", address: null };

let s: State;
let list: string;
let milk: string;
beforeEach(() => {
  s = empty();
  know(s, me());
  list = createList(s, " Marché ");
  milk = add(s, list, "Lait");
});
const item = (id = milk) => s.items[id]!;
/** Comme le serveur : l'article tel qu'il est ici, avec quelques différences. */
const json = (more: object = {}) => ({
  id: milk, list_id: list, name: "Lait", quantity: null, note: null, created_at: "2026-01-01T10:00:00Z", deleted_at: null,
  purchase_id: null, bought_at: null, buyer_id: null, buyer_name: null, store: null, store_manual: false, ...more,
});

test("une action se voit aussitôt et attend son envoi", () => {
  expect(s.lists[list]!.name).toBe("Marché");
  expect(s.waiting.map((o) => o.kind)).toEqual(["list.create", "item.add"]);
  edit(s, milk, " Lait ", " 2 ", " ");
  expect(item()).toMatchObject({ name: "Lait", quantity: "2", note: null });
});

test("tout acheter classe la liste, un article de plus la rouvre (LIS-4, LIS-8)", () => {
  buy(s, milk);
  expect(item().buyerName).toBe("Marie");
  expect(s.lists[list]).toMatchObject({ archivedAuto: true });
  unbuy(s, item());
  expect(s.lists[list]!.archivedAt).toBeNull();
  buy(s, milk);
  reopen(s, list);
  expect(s.lists[list]!.archivedAt).toBeNull();
  add(s, list, "Pain");
  archive(s, list);
  add(s, list, "Sel");
  expect(s.lists[list]!.archivedAt, "archivée à la main : elle le reste").not.toBeNull();
});

test("supprimer le dernier article à acheter classe la liste, mais jamais une liste vide", () => {
  remove(s, item());
  expect(s.lists[list]!.archivedAt).toBeNull();
  restore(s, milk);
  const bread = add(s, list, "Pain");
  buy(s, milk);
  remove(s, item(bread));
  expect(s.lists[list]!.archivedAuto).toBe(true);
});

test("un magasin suit son achat, et un choix à la main l'emporte (CNF-7)", () => {
  const purchase = buy(s, milk);
  place(s, milk, "autre achat", LIDL, false);
  expect(item().store).toBeNull();
  place(s, milk, purchase, LIDL, true);
  place(s, milk, purchase, null, false);
  expect(item().store).toEqual(LIDL);
  unbuy(s, item());
  expect(item()).toMatchObject({ store: null, storeManual: false });
});

test("ce qui attend n'est jamais écrasé par ce qui arrive", () => {
  sent(s, s.waiting, s.waiting.map(({ id }) => ({ id, code: null })));
  edit(s, milk, "Lait entier", null, null);
  const purchase = buy(s, milk);
  expect(received(s, page({ items: [json()] }))).toBe(false);
  expect(item()).toMatchObject({ name: "Lait entier", purchaseId: purchase });
  expect(s.lists[list]!.archivedAuto).toBe(true);
});

test("le second acheteur est averti du doublon (CNF-1)", () => {
  buy(s, milk);
  const batch = s.waiting;
  sent(s, batch, batch.map(({ id, kind }) => ({ id, code: kind === "item.buy" ? "ALREADY_BOUGHT" : null })));
  received(s, page({ items: [json({ purchase_id: "p", bought_at: "2026-01-01T11:00:00Z", buyer_id: "paul", buyer_name: "Paul" })] }));
  expect(s.notices).toEqual([{ target: milk, kind: "DOUBLE" }]);
  expect(noticeText(s, s.notices[0]!)).toBe("Paul avait déjà acheté « Lait » : vous l'avez peut-être en double.");
});

test("une suppression refusée fait revenir la liste, avec une explication (LIS-5)", () => {
  sent(s, s.waiting, s.waiting.map(({ id }) => ({ id, code: null })));
  s.revision = 4;
  deleteList(s, list);
  expect(s.waiting[0]).toMatchObject({ kind: "list.delete", base: 4 });
  sent(s, s.waiting, [{ id: s.waiting[0]!.id, code: "LIST_CHANGED" }]);
  received(s, page({ lists: [{ id: list, name: "Marché", created_at: "2026-01-01T10:00:00Z", archived_at: null, archived_auto: false, deleted_at: null }] }));
  expect(s.lists[list]!.deletedAt).toBeNull();
  expect(noticeText(s, s.notices[0]!)).toContain("un article vient d'y être ajouté");
});

test("après une restauration du serveur, tout est repris sans perdre ce qui attend", () => {
  expect(received(s, page({ reset: true, revision: 0, epoch: "f" }))).toBe(true);
  expect(s).toMatchObject({ revision: 0, epoch: "f" });
  expect(itemsOf(s, list).map((i) => i.name)).toEqual(["Lait"]);
});

test("un autre foyer ou une autre personne ne voit rien de l'ancien (FOY-4)", () => {
  const { device } = s;
  s.choices.location = false;
  know(s, me("marie", null));
  expect(s).toMatchObject({ lists: {}, items: {}, waiting: [], device, choices: { location: false } });
});

test("les textes suivent les règles de l'application", () => {
  expect(plain("  Œufs   ÉLEVÉS ")).toBe("oeufs eleves");
  expect(dictated(" lait demi-écrémé. ")).toBe("Lait demi-écrémé");
  expect([null, "2 L", "un peu", "12"].map(oneMore)).toEqual(["2", "3 L", "un peu + 1", "13"]);
  const at = (text: string) => new Date(text).getTime();
  expect(moment(at("2026-12-28T14:32"), at("2026-12-28T20:00"))).toBe("14:32");
  expect(moment(at("2026-12-24T09:05"), at("2026-12-28T20:00"))).toBe("24 décembre à 09:05");
  expect(moment(at("2025-12-24T09:05"), at("2026-12-28T20:00"))).toBe("24 décembre 2025 à 09:05");
});

test("les dates et les messages suivent la langue", () => {
  const at = (text: string) => new Date(text).getTime();
  setLanguage("en");
  try {
    expect(moment(at("2026-12-24T09:05"), at("2026-12-28T20:00"))).toBe("24 December at 09:05");
    expect(t("offlineWaiting", { count: 1 })).toBe("Offline · 1 pending change");
    expect(t("offlineWaiting", { count: 2 })).toBe("Offline · 2 pending changes");
  } finally {
    setLanguage("fr");
  }
});
