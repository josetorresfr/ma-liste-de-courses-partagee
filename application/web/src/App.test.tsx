import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { beforeEach, expect, test, vi } from "vitest";
import type { Operation } from "./library";

import en from "./locales/en.json";
import fr from "./locales/fr.json";

const MARIE = { id: "marie", first_name: "Marie", notifications: { lists: true, items: true, purchases: true } };
const HOME = { id: "maison", name: "Maison", members: [{ id: "marie", first_name: "Marie", administrator: true }] };

/** Le serveur : accepte tout, et garde ce qu'il reçoit. */
let server: { status: number; down: boolean; household: typeof HOME | null; language: string | null; operations: Operation[]; calls: string[] };

beforeEach(async () => {
  cleanup();
  vi.resetModules();
  indexedDB = new IDBFactory();
  history.replaceState(null, "", "/");
  server = { status: 200, down: false, household: HOME, language: null, operations: [], calls: [] };
  vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
    if (server.down) throw new TypeError("réseau");
    const path = url.replace("/webapi/v1", "");
    server.calls.push(`${init.method} ${path}`);
    if (server.status !== 200) return new Response("{}", { status: server.status });
    if (path === "/me" && init.method === "PATCH") server.language = (JSON.parse(init.body as string) as { language: string }).language;
    if (path === "/me") return Response.json({ ...MARIE, household: server.household, language: server.language });
    if (path === "/household") return (server.household = HOME, Response.json(HOME));
    if (path === "/operations") {
      const { operations } = JSON.parse(init.body as string) as { operations: Operation[] };
      server.operations.push(...operations);
      return Response.json({ results: operations.map(({ id }) => ({ id, code: null })) });
    }
    if (path.startsWith("/changes")) return Response.json({ epoch: "e", reset: false, lists: [], items: [], revision: 1, more: false });
    return Response.json({ code: "NO_DIRECTORY" }, { status: 404 });
  });
});

async function open() {
  const [{ App }, { start }] = await Promise.all([import("./App"), import("./engine")]);
  void start();
  render(<App />);
}
const click = async (name: string | RegExp) => fireEvent.click(await screen.findByRole("button", { name }));
async function shopping() {
  await open();
  await click("Nouvelle liste");
  const dialog = await screen.findByRole("dialog");
  fireEvent.change(within(dialog).getByLabelText("Nom"), { target: { value: "Marché" } });
  fireEvent.click(within(dialog).getByRole("button", { name: "Créer" }));
  await screen.findByText("Liste vide");
}
async function type(name: string) {
  fireEvent.change(screen.getByLabelText("Ajouter un article"), { target: { value: name } });
  await click("Ajouter");
}

test("sans session, le site propose de se connecter", async () => {
  server.status = 401;
  await open();
  await screen.findByRole("button", { name: "Se connecter" });
});

test("une personne sans foyer en crée un", async () => {
  server.household = null;
  await open();
  await click("Créer un foyer");
  fireEvent.change(await screen.findByLabelText("Nom"), { target: { value: "Maison" } });
  await click("Créer");
  await screen.findByText("Aucune liste en cours");
});

test("créer une liste, ajouter, acheter : tout part vers le serveur", async () => {
  await shopping();
  await type("Lait");
  await type("Pain");
  fireEvent.click(await screen.findByRole("checkbox", { name: /Lait/ }));
  await screen.findByText("Achetés (1)");
  expect(screen.getByRole("checkbox", { name: /Lait/ }).getAttribute("aria-checked")).toBe("true");
  await waitFor(() => expect(server.operations.map((o) => o.kind)).toEqual(["list.create", "item.add", "item.add", "item.buy"]));
  await screen.findByText("Magasin non précisé");
});

test("un article déjà présent propose d'augmenter la quantité (ART-3)", async () => {
  await shopping();
  await type("Lait");
  await screen.findByRole("checkbox", { name: "Lait" });
  await type("lait");
  await click("Mettre la quantité à 2");
  await screen.findByRole("checkbox", { name: "Lait · 2" });
});

test("un article supprimé se rétablit (ART-6)", async () => {
  await shopping();
  await type("Lait");
  await click("Modifier Lait");
  await click("Supprimer");
  await screen.findByText("Liste vide");
  await click("Rétablir");
  await screen.findByRole("checkbox", { name: "Lait" });
});

test("le dernier achat classe la liste, et cela s'annule (HIS-6)", async () => {
  await shopping();
  await type("Lait");
  fireEvent.click(await screen.findByRole("checkbox", { name: "Lait" }));
  await screen.findByText(/la liste rejoint l'historique/);
  await click("Annuler");
  await click("Archiver la liste");
  await screen.findByText("Aucune liste en cours");
  await click("Historique");
  await screen.findByText(/1 sur 1/);
});

test("hors ligne, rien n'est perdu, même après une fermeture (HLG-1, HLG-2)", async () => {
  await shopping();
  await waitFor(() => expect(server.operations).toHaveLength(1));
  server.down = true;
  await type("Lait");
  await screen.findByText("Hors ligne · 1 modification en attente");
  cleanup();
  vi.resetModules();
  await open();
  await screen.findByRole("checkbox", { name: "Lait" });
  server.down = false;
  window.dispatchEvent(new Event("online"));
  const { synchronise } = await import("./engine");
  await synchronise();
  expect(server.operations.map((o) => o.kind)).toEqual(["list.create", "item.add"]);
});

test("une liste qui contient un achat s'archive au lieu de se supprimer (LIS-5)", async () => {
  await shopping();
  await type("Lait");
  await type("Pain");
  fireEvent.click(await screen.findByRole("checkbox", { name: "Lait" }));
  await screen.findByText("Achetés (1)");
  await click("Actions sur Marché");
  fireEvent.click(await screen.findByRole("menuitem", { name: "Supprimer" }));
  await screen.findByText("Archiver plutôt ?");
});

test("les deux langues ont les mêmes textes, aucun n'est vide", () => {
  expect(Object.keys(en)).toEqual(Object.keys(fr));
  expect([...Object.values(fr), ...Object.values(en)].filter((text) => !text.trim())).toEqual([]);
  const places = (texts: object) => Object.values(texts).map((text: string) => (text.match(/{{\w+}}/g) ?? []).sort());
  expect(places(en)).toEqual(places(fr));
});

test("la langue du navigateur est suivie ; sinon, le français", async () => {
  const { browserLanguage } = await import("./i18n");
  expect(["en-GB,fr", "de,fr-CA", "de,en", "de"].map((tags) => browserLanguage(tags.split(",")))).toEqual(["en", "fr", "en", "fr"]);
});

test("la langue se choisit avant la connexion", async () => {
  server.status = 401;
  await open();
  await click("English");
  await screen.findByRole("button", { name: "Sign in" });
  expect(document.documentElement.lang).toBe("en");
});

test("la langue choisie est gardée avec le compte, et s'affiche tout de suite", async () => {
  await open();
  await click("Autres écrans");
  screen.getByRole("heading", { name: "Ma liste de courses - Foyer Maison" });
  fireEvent.click(await screen.findByRole("menuitem", { name: "Réglages" }));
  await click("English");
  await screen.findByRole("heading", { name: "Settings" });
  await waitFor(() => expect(server.language).toBe("en"));
  expect(document.title).toBe("Settings – My shopping list");
});

test("la langue du compte passe avant celle du navigateur", async () => {
  server.language = "en";
  await open();
  await screen.findByText("No current list");
});

test("l'accueil et les réglages disent qui est administrateur", async () => {
  await open();
  await screen.findByText("Administrateur");
  await click("Autres écrans");
  fireEvent.click(await screen.findByRole("menuitem", { name: "Réglages" }));
  await screen.findByText("Administrateur du foyer Maison");
});

test("un simple membre ne voit pas la mention d'administrateur", async () => {
  server.household = { ...HOME, members: [{ id: "marie", first_name: "Marie", administrator: false }, { id: "paul", first_name: "Paul", administrator: true }] };
  await open();
  await click("Autres écrans");
  expect(screen.queryByText(/Administrateur/)).toBeNull();
  fireEvent.click(await screen.findByRole("menuitem", { name: "Réglages" }));
  await screen.findByRole("heading", { name: "Réglages" });
  expect(screen.queryByText(/Administrateur/)).toBeNull();
});

test("un code d'invitation se saisit en 4 chiffres, espaces compris", async () => {
  server.household = null;
  await open();
  const field = await screen.findByLabelText<HTMLInputElement>("Code d'invitation");
  const join = screen.getByRole<HTMLButtonElement>("button", { name: "Rejoindre le foyer" });
  fireEvent.change(field, { target: { value: "04 2" } });
  expect(join.disabled).toBe(true);
  fireEvent.change(field, { target: { value: "04 27" } });
  expect(field.value).toBe("0427");
  fireEvent.click(join);
  await waitFor(() => expect(server.calls).toContain("POST /household/join"));
});
