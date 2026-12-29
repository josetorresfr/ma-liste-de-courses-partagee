import { useEffect, useRef, useState } from "react";
import { act, allowLocation, buy, current, useView, viewed } from "./engine";
import { useDictation } from "./Dictation";
import { ListMenu } from "./Home";
import { t } from "./i18n";
import { add, archive, edit, itemsOf, remove, reopen, restore, title, unbuy, type Item, type ShoppingList } from "./library";
import { question } from "./places";
import { QuestionDialog, StoreDialog, StoreMark, StorePicker } from "./Stores";
import { day, MAX_ITEM, MAX_NOTE, MAX_QUANTITY, moment, oneMore, plain } from "./texts";
import { Dialog, Empty, Field, go, goBack, Icon, IconButton, Page, say } from "./ui";

export function ListPage({ list }: { list: ShoppingList }) {
  const { state, directory, searching, explaining } = useView();
  const items = itemsOf(state, list.id);
  const toBuy = items.filter((i) => !i.purchaseId);
  const bought = items.filter((i) => i.purchaseId).sort((a, b) => b.boughtAt! - a.boughtAt!);
  const archived = list.archivedAt !== null;
  const [editing, setEditing] = useState<string | null>(null);
  const [same, setSame] = useState<string | null>(null);
  const [store, setStore] = useState<string | null>(null);
  const [choosing, setChoosing] = useState<string | null>(null);
  const find = (id: string | null, isBought = false) => items.find((i) => i.id === id && (!isBought || i.purchaseId));

  useEffect(() => { void viewed(list.id); }, [list.id, state.revision]);

  // La liste vient d'être classée sous nos yeux, par notre achat ou par celui d'un autre (HIS-6)
  const before = useRef(archived);
  useEffect(() => {
    if (archived && !before.current && list.archivedAuto) {
      say({ text: t("allBoughtArchived"), action: t("undo"), run: () => void act((s) => reopen(s, list.id)), time: 10_000 });
    }
    before.current = archived;
  }, [archived, list.archivedAuto, list.id]);

  function typed(text: string) {
    const name = text.trim();
    // Relu à chaque ajout : la dictée peut finir après un changement
    const known = itemsOf(current().state, list.id).some((i) => !i.purchaseId && plain(i.name) === plain(name));
    if (known) setSame(name);
    else void act((s) => add(s, list.id, name));
  }

  function erase(item: Item) {
    void act((s) => remove(s, item));
    say({ text: t("itemDeleted", { name: item.name }), action: t("restore"), run: () => void act((s) => restore(s, item.id)) }); // ART-6
  }

  const chosen = find(choosing, true);
  if (chosen) return <StorePicker item={chosen} close={() => setChoosing(null)} />;

  const names = toBuy.map((i) => plain(i.name));
  const row = (item: Item) => (
    <ItemRow key={item.id} item={item} fixed={archived} searching={searching.has(item.purchaseId ?? "")}
      twin={!item.purchaseId && names.filter((n) => n === plain(item.name)).length > 1}
      toggle={() => void (item.purchaseId ? act((s) => unbuy(s, item)) : buy(item))}
      edit={() => setEditing(item.id)} store={() => setStore(item.id)} />
  );
  const edited = find(editing);
  const placed = find(store, true);
  const twin = same !== null && toBuy.find((i) => plain(i.name) === plain(same));
  const asked = !explaining && question(state, directory);
  return (
    <Page title={list.name} back={goBack} actions={!archived && <ListMenu list={list} items={items} done={() => go("/", true)} />}>
      {archived && <div className="banner"><p>{t("archivedOn", { date: day(list.archivedAt!) })}</p>
        <button type="button" className="text" onClick={() => void act((s) => reopen(s, list.id))}>{t("reopen")}</button></div>}
      {!archived && items.length > 0 && toBuy.length === 0 && <div className="banner"><p>{t("allBought")}</p>
        <button type="button" className="text" onClick={() => { go("/", true); void act((s) => archive(s, list.id)); }}>{t("archiveList")}</button></div>}
      {items.length === 0 && <Empty title={t("emptyList")} hint={t(archived ? "emptyListArchived" : "emptyListHint")} />}
      {toBuy.length > 0 && <section><h2 className="section">{t("toBuy", { number: toBuy.length })}</h2><ul className="rows">{toBuy.map(row)}</ul></section>}
      {bought.length > 0 && <section><h2 className="section">{t("bought", { number: bought.length })}</h2><ul className="rows">{bought.map(row)}</ul></section>}
      {!archived && <AddBar add={typed} />}

      {edited && <EditItem item={edited} close={() => setEditing(null)} erase={() => erase(edited)} store={() => setChoosing(edited.id)} />}
      {placed && <StoreDialog item={placed} close={() => setStore(null)} change={() => { setStore(null); setChoosing(placed.id); }} />}
      {explaining && <LocationIntroduction />}
      {asked && <QuestionDialog key={asked.position.purchaseId} asked={asked} />}
      {twin && <Dialog title={t("alreadyListed", { name: twin.name })} close={() => setSame(null)} actions={<>
        <button type="button" className="text" onClick={() => { setSame(null); void act((s) => add(s, list.id, same)); }}>{t("addAnyway")}</button>
        <button type="button" className="text" onClick={() => { setSame(null); void act((s) => edit(s, twin.id, twin.name, oneMore(twin.quantity), twin.note)); }}>
          {t("setQuantity", { quantity: oneMore(twin.quantity) })}
        </button>
      </>}><p>{twin.quantity ? t("currentQuantity", { quantity: twin.quantity }) : t("noQuantity")}</p></Dialog>}
    </Page>
  );
}

/** Toute la largeur valide l'article (ART-4). L'état se lit aussi sans la couleur (GEN-6). */
function ItemRow({ item, fixed, searching, twin, toggle, edit, store }: {
  item: Item; fixed: boolean; searching: boolean; twin: boolean; toggle: () => void; edit: () => void; store: () => void;
}) {
  const bought = item.purchaseId !== null;
  const text = <>
    <Icon name={bought ? "done" : "circle"} />
    <span className="words">
      <span className="name">{[item.name, item.quantity].filter(Boolean).join(" · ")}</span>
      {item.note && <span className="muted">{item.note}</span>}
      {twin && <span className="muted">{t("possibleDouble")}</span>}
      {bought && <span className="muted">{item.buyerName ?? t("formerMember")}, {moment(item.boughtAt!)}</span>}
    </span>
  </>;
  return (
    <li className={bought ? "item bought" : "item"}>
      <div className="grow">
        {fixed ? <div className="toggle">{text}</div>
          : <button type="button" className="toggle" role="checkbox" aria-checked={bought} onClick={toggle}>{text}</button>}
        {bought && <button type="button" className="store" onClick={store} aria-label={item.store ? t("storeLabel", { store: title(item.store) }) : undefined}>
          {item.store ? <StoreMark shop={item.store} /> : t(searching ? "storeSearching" : "storeUnknown")}
        </button>}
      </div>
      {!fixed && <IconButton icon="edit" label={t("editNamed", { name: item.name })} onClick={edit} />}
    </li>
  );
}

/** Reste ouverte après chaque ajout, pour en saisir plusieurs à la suite (ART-2). L'article peut aussi être dicté (ART-7). */
function AddBar({ add }: { add: (name: string) => void }) {
  const [name, setName] = useState("");
  const input = useRef<HTMLInputElement>(null);
  const { available, listening, ready, partial, toggle } = useDictation(add, (text) => say({ text }));
  return (
    <form className="add" onSubmit={(e) => {
      e.preventDefault();
      if (!name.trim() || listening) return;
      add(name);
      setName("");
      input.current?.focus();
    }}>
      {/* Un texte commencé au clavier revient après l'écoute */}
      <input ref={input} value={listening ? partial : name} readOnly={listening} maxLength={MAX_ITEM} aria-label={t("addItem")} autoComplete="off" enterKeyHint="next"
        placeholder={t(ready ? "listening" : listening ? "oneMoment" : "addItem")} onChange={(e) => setName(e.target.value)} />
      {available && <button type="button" className="mic" aria-pressed={listening} aria-label={t(listening ? "stopListening" : "dictate")}
        title={t(listening ? "stopListening" : "dictate")} onClick={toggle}><Icon name="mic" /></button>}
      <button className="primary" aria-label={t("add")} title={t("add")} disabled={!name.trim() || listening}><Icon name="add" /></button>
    </form>
  );
}

function EditItem({ item, close, erase, store }: { item: Item; close: () => void; erase: () => void; store: () => void }) {
  const [name, setName] = useState(item.name);
  const [quantity, setQuantity] = useState(item.quantity ?? "");
  const [note, setNote] = useState(item.note ?? "");
  function save() {
    if (!name.trim()) return;
    close();
    void act((s) => edit(s, item.id, name, quantity, note));
  }
  return (
    <Dialog title={t("editItem")} close={close} submit={save} actions={<>
      <button type="button" className="text danger first" onClick={() => { close(); erase(); }}>{t("delete")}</button>
      <button type="button" className="text" onClick={close}>{t("cancel")}</button>
      <button className="text" disabled={!name.trim()}>{t("save")}</button>
    </>}>
      <Field label={t("name")} value={name} change={setName} max={MAX_ITEM} />
      <Field label={t("quantity")} value={quantity} change={setQuantity} max={MAX_QUANTITY} />
      <Field label={t("note")} value={note} change={setNote} max={MAX_NOTE} />
      {item.purchaseId && <button type="button" className="text" onClick={() => { close(); store(); }}>{t(item.store ? "storeChangeLong" : "storeChoose")}</button>}
    </Dialog>
  );
}

/** Au premier achat, avant la demande du navigateur (MAG-10). */
const LocationIntroduction = () => (
  <Dialog title={t("locationTitle")} firm close={() => void allowLocation(false)} actions={<>
    <button type="button" className="text" onClick={() => void allowLocation(false)}>{t("noThanks")}</button>
    <button type="button" className="text" onClick={() => void allowLocation(true)}>{t("continue")}</button>
  </>}>
    <p>{t("locationText")}</p>
  </Dialog>
);
