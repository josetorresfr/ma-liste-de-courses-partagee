import { useState } from "react";
import { act, chooseStore, suggestions, useView } from "./engine";
import { Search } from "./Home";
import { title, type Item, type Shop } from "./library";
import { reply, sameTrip, type question } from "./places";
import { Dialog, Field, Page } from "./ui";

const files = import.meta.glob<string>("../../android/app/src/main/assets/logos/*.webp", { eager: true, query: "?url", import: "default" });
/** Le logo de chaque enseigne, par identifiant. En ajouter un dans l'application Android suffit. */
const LOGOS = new Map(Object.entries(files).map(([path, url]) => [path.split("/").at(-1)!.replace(".webp", ""), url]));
const logo = (shop: Shop) => (shop.brand ? LOGOS.get(shop.brand) : undefined);

/** Toujours sur fond blanc : lisible aussi avec le thème sombre (GEN-10). Sans logo, l'initiale (MAG-9). */
export const StoreLogo = ({ shop, large }: { shop: Shop; large?: boolean }) => {
  const url = logo(shop);
  const size = large ? " large" : "";
  return url ? <img className={`logo${size}`} src={url} alt={shop.name} />
    : <span className={`initial${size}`} role="img" aria-label={shop.name}>{shop.name.charAt(0).toUpperCase()}</span>;
};

/** Le logo suivi de la commune. L'initiale seule ne dirait pas l'enseigne : son nom s'écrit alors aussi. */
export const StoreMark = ({ shop }: { shop: Shop }) => <><StoreLogo shop={shop} /><span>{logo(shop) ? shop.commune : title(shop)}</span></>;

const StoreRow = ({ shop, pick }: { shop: Shop; pick: () => void }) => (
  <button type="button" className="row shop" onClick={pick}>
    <span className="mark"><StoreLogo shop={shop} large /></span>
    <span className="words"><span>{title(shop)}</span>{shop.address && <span className="muted">{shop.address}</span>}</span>
  </button>
);
const StoreRows = ({ shops, pick }: { shops: Shop[]; pick: (shop: Shop) => void }) => (
  <ul className="rows">{shops.map((shop, n) => <li key={shop.id ?? n}><StoreRow shop={shop} pick={() => pick(shop)} /></li>)}</ul>
);

/** Nom complet et adresse (MAG-9), avec la correction (MAG-7). */
export const StoreDialog = ({ item, close, change }: { item: Item; close: () => void; change: () => void }) => (
  <Dialog title={item.store ? title(item.store) : "Magasin non précisé"} close={close} actions={<>
    <button type="button" className="text" onClick={close}>Fermer</button>
    <button type="button" className="text" onClick={change}>{item.store ? "Changer" : "Choisir le magasin"}</button>
  </>}>
    {item.store ? <>
      <StoreLogo shop={item.store} large />
      <p>{item.store.address ?? "Adresse inconnue"}</p>
      <p className="muted">{item.storeManual ? "Choisi à la main" : "Reconnu par la position"}</p>
    </> : <p>« {item.name} » a été acheté sans magasin reconnu.</p>}
  </Dialog>
);

/** Dans quel magasin êtes-vous ? (MAG-4) */
export function QuestionDialog({ asked }: { asked: NonNullable<ReturnType<typeof question>> }) {
  const answer = (shop: Shop | null) => void act((s) => reply(s, asked.position, shop));
  return (
    <Dialog title="Dans quel magasin êtes-vous ?" firm close={() => answer(null)}
      actions={<button type="button" className="text" onClick={() => answer(null)}>Aucun de ceux-là</button>}>
      <StoreRows shops={asked.shops} pick={answer} />
    </Dialog>
  );
}

/** Un écran à part entière, à la place de la liste. */
export function StorePicker({ item, close }: { item: Item; close: () => void }) {
  const all = Object.values(useView().state.items).filter((i) => i.deletedAt === null);
  const same = sameTrip(item, all);
  const [typed, setTyped] = useState("");
  const [extend, setExtend] = useState(() => same.some((i) => !i.store));
  const [writing, setWriting] = useState(false);
  const [commune, setCommune] = useState("");
  const found = suggestions(typed);
  function choose(shop: Shop | null) {
    close();
    void chooseStore(extend ? [...same, item] : [item], shop);
  }
  // Sans recherche : à proximité, puis les magasins où le foyer est déjà allé
  const visited = all.filter((i) => i.store).sort((a, b) => b.boughtAt! - a.boughtAt!).map((i) => [title(i.store!), i.store!] as const).reverse();
  const known = typed.trim() ? [] : [...new Map(visited).values()].reverse().slice(0, 20);
  const others = same.length === 1 ? "à l'autre article acheté" : `aux ${same.length} autres articles achetés`;
  return (
    <Page title={`Magasin de « ${item.name} »`} back={close}>
      {same.length > 0 && <label className="check"><input type="checkbox" checked={extend} onChange={(e) => setExtend(e.target.checked)} />
        Appliquer aussi {others} par {item.buyerName ?? "la même personne"} ce jour-là</label>}
      {writing ? (
        <form className="form" onSubmit={(e) => {
          e.preventDefault();
          if (typed.trim() && commune.trim()) choose({ id: null, brand: null, name: typed.trim(), commune: commune.trim(), address: null });
        }}>
          <Field label="Nom du magasin" value={typed} change={setTyped} max={80} />
          <Field label="Commune" value={commune} change={setCommune} max={80} />
          <button className="primary" disabled={!typed.trim() || !commune.trim()}>Enregistrer</button>
          <button type="button" className="text" onClick={() => setWriting(false)}>Chercher dans le répertoire</button>
        </form>
      ) : <>
        <Search value={typed} change={setTyped} hint="Enseigne ou commune" />
        {!typed.trim() && found.length > 0 && <h2 className="section">À proximité</h2>}
        <StoreRows shops={found} pick={choose} />
        {known.length > 0 && <><h2 className="section">Vos magasins</h2><StoreRows shops={known} pick={choose} /></>}
        <div className="more">
          <button type="button" className="text" onClick={() => setWriting(true)}>Saisir un autre magasin</button>
          {item.store && <button type="button" className="text" onClick={() => choose(null)}>Magasin non précisé</button>}
        </div>
      </>}
    </Page>
  );
}
