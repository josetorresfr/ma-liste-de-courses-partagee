import { useState } from "react";
import { act, useView } from "./engine";
import { AlertIntroduction } from "./Household";
import { archive, createList, deleteList, itemsOf, lists, renameList, type Household, type Item, type ShoppingList } from "./library";
import { StoreLogo } from "./Stores";
import { day, MAX_NAME, month, plain } from "./texts";
import { AskName, Confirm, Empty, go, goBack, Icon, IconButton, Menu, Page } from "./ui";

export function Home({ household }: { household: Household }) {
  const { state } = useView();
  const [creating, setCreating] = useState(false);
  const active = lists(state).filter((l) => l.archivedAt === null);
  return (
    <Page title={household.name} actions={<>
      <IconButton icon="history" label="Historique" onClick={() => go("/historique")} />
      <Menu label="Autres écrans" actions={[["Foyer", () => go("/foyer")], ["Réglages", () => go("/reglages")]]} />
    </>}>
      {active.length === 0 && <Empty title="Aucune liste en cours" hint="Créez-en une : tout le foyer la verra aussitôt." />}
      <ul className="cards">
        {active.map((list) => <ListCard key={list.id} list={list} items={itemsOf(state, list.id)} />)}
      </ul>
      <button type="button" className="primary floating" onClick={() => setCreating(true)}><Icon name="add" />Nouvelle liste</button>
      {creating && <AskName title="Nouvelle liste" action="Créer" max={MAX_NAME} close={() => setCreating(false)}
        named={(name) => void act((s) => createList(s, name)).then((id) => go(`/liste/${id}`))} />}
      {!creating && <AlertIntroduction />}
    </Page>
  );
}

function ListCard({ list, items }: { list: ShoppingList; items: Item[] }) {
  const bought = items.filter((i) => i.purchaseId).length;
  return (
    <li className="card">
      <a href={`/liste/${list.id}`} onClick={(e) => {
        if (e.metaKey || e.ctrlKey || e.shiftKey) return;
        e.preventDefault();
        go(`/liste/${list.id}`);
      }}>
        <h2>{list.name}</h2>
        <p className="muted">{items.length ? `${bought} sur ${items.length}` : "Vide"}</p>
        {items.length > 0 && <progress value={bought} max={items.length} aria-hidden="true" />}
      </a>
      <ListMenu list={list} items={items} />
    </li>
  );
}

/** Renommer, archiver ou supprimer. Une liste qui contient un achat ne se supprime pas (LIS-5). */
export function ListMenu({ list, items, done = () => {} }: { list: ShoppingList; items: Item[]; done?: () => void }) {
  const [asking, setAsking] = useState<"rename" | "delete" | "keep" | null>(null);
  const close = () => setAsking(null);
  const putAway = () => {
    done();
    void act((s) => archive(s, list.id));
  };
  return (
    <>
      <Menu label={`Actions sur ${list.name}`} actions={[
        ["Renommer", () => setAsking("rename")],
        ["Archiver", putAway],
        ["Supprimer", () => setAsking(items.some((i) => i.purchaseId) ? "keep" : "delete")],
      ]} />
      {asking === "rename" && <AskName title="Renommer la liste" action="Renommer" max={MAX_NAME} start={list.name} close={close}
        named={(name) => void act((s) => renameList(s, list.id, name))} />}
      {asking === "delete" && <Confirm title={`Supprimer « ${list.name} » ?`} text="Elle disparaîtra pour tout le foyer." action="Supprimer" close={close}
        confirmed={() => { done(); void act((s) => deleteList(s, list.id)); }} />}
      {asking === "keep" && <Confirm title="Archiver plutôt ?" action="Archiver" close={close} confirmed={putAway}
        text={`« ${list.name} » contient un achat : elle ne peut pas être supprimée, mais elle peut rejoindre l'historique.`} />}
    </>
  );
}

/** Les listes archivées, de la plus récente à la plus ancienne, par mois (HIS-2, HIS-4). */
export function History() {
  const { state } = useView();
  const [search, setSearch] = useState("");
  const [brand, setBrand] = useState<string | null>(null);
  const [commune, setCommune] = useState<string | null>(null);
  const all = lists(state).filter((l) => l.archivedAt !== null).sort((a, b) => b.archivedAt! - a.archivedAt!)
    .map((list) => {
      const items = itemsOf(state, list.id);
      return { list, items, shops: items.flatMap((i) => i.store ?? []) };
    });
  const names = (values: (string | null)[]) => [...new Set(values.filter((v) => v !== null))].sort((a, b) => a.localeCompare(b, "fr"));
  const visited = all.flatMap((a) => a.shops);
  const wanted = plain(search);
  const found = all
    .filter(({ shops }) => (!brand && !commune) || shops.some((s) => (!brand || s.name === brand) && (!commune || s.commune === commune)))
    .filter(({ list, items }) => plain(list.name).includes(wanted) || items.some((i) => plain(i.name).includes(wanted)));
  const months = Map.groupBy(found, ({ list }) => month(list.archivedAt!));
  return (
    <Page title="Historique" back={goBack}>
      {all.length === 0 ? <Empty title="Aucune liste archivée" hint="Une liste rejoint l'historique quand tout y est acheté, ou quand vous l'archivez." /> : <>
        <Search value={search} change={setSearch} hint="Liste ou article" />
        <Filters label="Enseigne" names={names(visited.map((s) => s.name))} chosen={brand} choose={setBrand} />
        <Filters label="Commune" names={names(visited.map((s) => s.commune))} chosen={commune} choose={setCommune} />
        {found.length === 0 && <Empty title="Aucun résultat" hint="Essayez un autre mot ou un autre magasin." />}
        {[...months].map(([name, group]) => (
          <section key={name}>
            <h2 className="section">{name}</h2>
            <ul className="rows">
              {group.map(({ list, items, shops }) => (
                <li key={list.id}>
                  <button type="button" className="row" onClick={() => go(`/liste/${list.id}`)}>
                    <strong>{list.name}</strong>
                    <span className="muted">Archivée le {day(list.archivedAt!)} · {items.filter((i) => i.purchaseId).length} sur {items.length}</span>
                    {shops.length > 0 && <span className="logos">
                      {[...new Map(shops.map((s) => [s.brand ?? s.name, s])).values()].map((s) => <StoreLogo key={s.brand ?? s.name} shop={s} />)}
                    </span>}
                  </button>
                </li>
              ))}
            </ul>
          </section>
        ))}
      </>}
    </Page>
  );
}

export const Search = ({ value, change, hint }: { value: string; change: (text: string) => void; hint: string }) => (
  <label className="search"><Icon name="search" />
    <input type="search" value={value} placeholder={hint} aria-label={hint} maxLength={80} onChange={(e) => change(e.target.value)} />
  </label>
);

/** Une ligne de choix ; un second appui l'annule. Avec un seul choix, filtrer ne sert à rien. */
function Filters({ label, names, chosen, choose }: { label: string; names: string[]; chosen: string | null; choose: (name: string | null) => void }) {
  if (names.length < 2 && !chosen) return null;
  return (
    <div className="filters" role="group" aria-label={label}>
      {names.map((name) => (
        <button type="button" key={name} aria-pressed={name === chosen} onClick={() => choose(name === chosen ? null : name)}>{name}</button>
      ))}
    </div>
  );
}
