import { beforeEach, expect, test } from "vitest";
import { add, buy, createList, empty, know, type State } from "./library";
import { choose, elsewhere, previous, question, readDirectory, reply, resolve, sameTrip, suggestions, type Directory } from "./places";

// 0,001° de latitude fait 111 mètres
const directory = readDirectory("1", { format: 1, online: false, stores: [
  ["lidl", "Q151954", "Lidl", "Livry-Gargan", null, 48.92, 2.53, 20],
  ["bio", "Q3337081", "Naturéo", "Livry-Gargan", "1 rue A", 48.95, 2.53, 20],
  ["frais", "Q3114675", "Grand Frais", "Livry-Gargan", null, 48.951, 2.53, 20],
] });
const online: Directory = { ...directory, online: true };

let s: State;
let list: string;
beforeEach(() => {
  s = empty();
  know(s, { id: "marie", first_name: "Marie", household: null, notifications: { lists: true, items: true, purchases: true }, language: null });
  list = createList(s, "Marché");
});
function bought(name: string, lat: number, at = Date.now()) {
  const itemId = add(s, list, name);
  return { purchaseId: buy(s, itemId), itemId, lat, lon: 2.53, at };
}
const store = (id: string) => s.items[id]!.store?.name;

test("un seul magasin proche est retenu, sans garder la position (MAG-3, GEN-7)", () => {
  const p = bought("Lait", 48.921);
  resolve(s, directory, p);
  expect(store(p.itemId)).toBe("Lidl");
  expect(s.positions).toEqual([]);
  expect(JSON.stringify(s.waiting)).not.toContain("48.921");
});

test("deux magasins voisins : la question est posée une fois, et vaut pour la suite (MAG-4)", () => {
  const [first, second] = [bought("Lait", 48.9505), bought("Pain", 48.9505)];
  resolve(s, directory, first);
  resolve(s, directory, second);
  const asked = question(s, directory)!;
  expect(asked.shops.map((x) => x.name).sort()).toEqual(["Grand Frais", "Naturéo"]);
  reply(s, asked.position, directory.places[2]!.shop);
  expect([first, second].map((p) => store(p.itemId))).toEqual(["Grand Frais", "Grand Frais"]);
  expect(question(s, directory)).toBeNull();
  const third = bought("Sel", 48.9502);
  resolve(s, directory, third);
  expect(store(third.itemId)).toBe("Grand Frais");
  const later = bought("Riz", 48.9502, Date.now() + 3 * 3_600_000);
  resolve(s, directory, later);
  expect(question(s, directory)?.position.itemId).toBe(later.itemId);
});

test("loin de tout, la position est oubliée, sauf si le serveur connaît d'autres régions (REC-3)", () => {
  const p = bought("Lait", 43.6);
  resolve(s, directory, p);
  expect(s.positions).toEqual([]);
  resolve(s, online, p);
  expect(s.positions).toHaveLength(1);
  expect(elsewhere(online, p)).toBe(true);
  resolve(s, online, p, [directory.places[0]!.shop]);
  expect(store(p.itemId)).toBe("Lidl");
  expect(s.positions).toEqual([]);
});

test("avant la réception du répertoire, la position attend", () => {
  const p = bought("Lait", 48.92);
  resolve(s, null, p);
  expect(s.positions).toHaveLength(1);
  resolve(s, directory, p);
  expect(store(p.itemId)).toBe("Lidl");
});

test("sans position, le magasin du dernier achat récent est repris (MAG-5)", () => {
  const first = bought("Lait", 48.92);
  resolve(s, directory, first);
  const second = bought("Pain", 0);
  previous(s, second.itemId, second.purchaseId, Date.now());
  expect(store(second.itemId)).toBe("Lidl");
  const third = bought("Sel", 0);
  previous(s, third.itemId, third.purchaseId, Date.now() + 40 * 60_000);
  expect(store(third.itemId)).toBeUndefined();
});

test("un magasin saisi à la main s'étend à la course, et guide l'achat suivant (MAG-7)", () => {
  const [first, second] = [bought("Lait", 0), bought("Pain", 0)];
  const same = sameTrip(s.items[first.itemId]!, Object.values(s.items));
  expect(same.map((i) => i.name)).toEqual(["Pain"]);
  const typed = { id: null, brand: null, name: "lidl", commune: "Gagny", address: null };
  choose(s, directory, [s.items[first.itemId]!, ...same], typed, { lat: 48.9505, lon: 2.53, at: Date.now() });
  expect(s.items[second.itemId]!.store).toMatchObject({ name: "lidl", brand: "Q151954", commune: "Gagny" });
  const next = bought("Sel", 48.9505);
  resolve(s, directory, next);
  expect(s.items[next.itemId]!.store?.commune).toBe("Gagny");
});

test("la recherche suit les mots, sans accents ; sans mot, les plus proches", () => {
  expect(suggestions(directory, "natureo livry", null).map((x) => x.id)).toEqual(["bio"]);
  expect(suggestions(directory, "livry", null)).toHaveLength(3);
  expect(suggestions(directory, "", null)).toEqual([]);
  expect(suggestions(directory, "", { lat: 48.9501, lon: 2.53, at: Date.now() }).map((x) => x.id)).toEqual(["bio", "frais"]);
});
