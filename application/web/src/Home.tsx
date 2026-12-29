import { useState } from "react";
import { act, useView } from "./engine";
import { AlertIntroduction } from "./Household";
import { t } from "./i18n";
import { archive, createList, deleteList, isAdministrator, itemsOf, lists, renameList, type Item, type Me, type ShoppingList } from "./library";
import { StoreLogo } from "./Stores";
import { day, MAX_NAME, month, plain } from "./texts";
import { AskName, Confirm, Empty, go, goBack, Icon, IconButton, Menu, Page } from "./ui";

export function Home({ me }: { me: Me }) {
  const household = me.household!;
  const { state } = useView();
  const [creating, setCreating] = useState(false);
  const active = lists(state).filter((l) => l.archivedAt === null);
  return (
    <Page title={t("homeTitle", { name: household.name })} note={isAdministrator(me) && t("administrator")} home actions={<>
      <IconButton icon="history" label={t("history")} onClick={() => go("/historique")} />
      <Menu label={t("otherScreens")} actions={[[t("household"), () => go("/foyer")], [t("settings"), () => go("/reglages")]]} />
    </>}>
      {active.length === 0 && <Empty title={t("noList")} hint={t("noListHint")} />}
      <ul className="cards">
        {active.map((list) => <ListCard key={list.id} list={list} items={itemsOf(state, list.id)} />)}
      </ul>
      <button type="button" className="primary floating" onClick={() => setCreating(true)}><Icon name="add" />{t("newList")}</button>
      {creating && <AskName title={t("newList")} action={t("create")} max={MAX_NAME} close={() => setCreating(false)}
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
        <p className="muted">{items.length ? t("progress", { bought, total: items.length }) : t("listNothing")}</p>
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
      <Menu label={t("actionsOn", { name: list.name })} actions={[
        [t("rename"), () => setAsking("rename")],
        [t("archive"), putAway],
        [t("delete"), () => setAsking(items.some((i) => i.purchaseId) ? "keep" : "delete")],
      ]} />
      {asking === "rename" && <AskName title={t("renameList")} action={t("rename")} max={MAX_NAME} start={list.name} close={close}
        named={(name) => void act((s) => renameList(s, list.id, name))} />}
      {asking === "delete" && <Confirm title={t("deleteList", { name: list.name })} text={t("deleteListHint")} action={t("delete")} close={close}
        confirmed={() => { done(); void act((s) => deleteList(s, list.id)); }} />}
      {asking === "keep" && <Confirm title={t("archiveInstead")} action={t("archive")} close={close} confirmed={putAway}
        text={t("archiveInsteadHint", { name: list.name })} />}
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
    <Page title={t("history")} back={goBack}>
      {all.length === 0 ? <Empty title={t("noArchive")} hint={t("noArchiveHint")} /> : <>
        <Search value={search} change={setSearch} hint={t("searchHistory")} />
        <Filters label={t("brand")} names={names(visited.map((s) => s.name))} chosen={brand} choose={setBrand} />
        <Filters label={t("commune")} names={names(visited.map((s) => s.commune))} chosen={commune} choose={setCommune} />
        {found.length === 0 && <Empty title={t("noResult")} hint={t("noResultHint")} />}
        {[...months].map(([name, group]) => (
          <section key={name}>
            <h2 className="section">{name}</h2>
            <ul className="rows">
              {group.map(({ list, items, shops }) => (
                <li key={list.id}>
                  <button type="button" className="row" onClick={() => go(`/liste/${list.id}`)}>
                    <strong>{list.name}</strong>
                    <span className="muted">{t("archivedOn", { date: day(list.archivedAt!) })} · {t("progress", { bought: items.filter((i) => i.purchaseId).length, total: items.length })}</span>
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
