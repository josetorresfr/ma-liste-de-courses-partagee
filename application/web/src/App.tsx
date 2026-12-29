import { useEffect, useState } from "react";
import { listen, online, signIn, signOut, synchronise, useView } from "./engine";
import { History, Home } from "./Home";
import { HouseholdPage, LanguageChoice, Settings } from "./Household";
import { t } from "./i18n";
import { ListPage } from "./List";
import { CODE_LENGTH, MAX_NAME } from "./texts";
import { AskName, Empty, Field, go, Page, Toaster, usePath, useWork } from "./ui";

export function App() {
  const { ready, signedIn, state } = useView();
  const inside = ready && signedIn && Boolean(state.me?.household);
  useEffect(() => (inside ? listen() : undefined), [inside]);
  useEffect(() => {
    const asked = (e: MessageEvent) => {
      if (e.data?.open) go(`/liste/${e.data.open}`); // Une notification touchée demande sa liste (NOT-5)
      if (e.data?.where) e.ports[0]?.postMessage(location.pathname); // Rien à notifier sur la liste affichée (NOT-7)
    };
    navigator.serviceWorker?.addEventListener("message", asked);
    return () => navigator.serviceWorker?.removeEventListener("message", asked);
  }, []);
  if (!ready) return null;
  return <>{!signedIn ? <Welcome /> : inside ? <Screens /> : <Join />}<Toaster /></>;
}

function Screens() {
  const path = usePath();
  const { state, offline } = useView();
  const me = state.me!;
  if (path === "/historique") return <History />;
  if (path === "/foyer") return <HouseholdPage me={me} />;
  if (path === "/reglages") return <Settings me={me} />;
  if (path.startsWith("/liste/")) {
    const list = state.lists[path.slice("/liste/".length)];
    if (list && list.deletedAt === null) return <ListPage key={list.id} list={list} />;
    return <Page title={t("list")} back={() => go("/", true)}>
      <Empty title={t("listMissing")} hint={t(offline ? "listMissingOffline" : "listMissingDeleted")} />
    </Page>;
  }
  return <Home me={me} />;
}

function Welcome() {
  const { state } = useView();
  const name = t("appName");
  useEffect(() => { document.title = name; }, [name]);
  return (
    <main className="centered">
      <img className="app-icon" src="/icon-192.png" alt="" />
      <h1>{name}</h1>
      <p className="muted">{t(state.me ? "sessionEnded" : "tagline")}</p>
      <button type="button" className="primary" onClick={signIn}>{t("signIn")}</button>
      <LanguageChoice />
    </main>
  );
}

/** Créer un foyer ou en rejoindre un (FOY-1). */
function Join() {
  const { state: { me }, offline } = useView();
  const { busy, error, work } = useWork();
  const [code, setCode] = useState("");
  const [naming, setNaming] = useState(false);
  // Première ouverture : le serveur n'a pas encore répondu
  if (!me) return (
    <main className="centered" role="status">
      <p>{t(offline ? "errorOffline" : "loading")}</p>
      {offline && <button type="button" className="primary" onClick={() => void synchronise()}>{t("retry")}</button>}
    </main>
  );
  return (
    <main className="centered">
      <h1>{t("welcome", { name: me.first_name })}</h1>
      <p>{t("enterCode")}</p>
      <form onSubmit={(e) => {
        e.preventDefault();
        if (code.length === CODE_LENGTH) void work(() => online("POST", "/household/join", { code }));
      }}>
        <Field label={t("invitationCode")} value={code} digits max={40} change={(text) => setCode(text.replace(/\D/g, "").slice(0, CODE_LENGTH))} />
        {error}
        <button className="primary" disabled={code.length !== CODE_LENGTH || busy}>{t("joinHousehold")}</button>
      </form>
      <hr />
      <p>{t("firstPerson")}</p>
      <button type="button" className="outlined" disabled={busy} onClick={() => setNaming(true)}>{t("createHousehold")}</button>
      <button type="button" className="text" disabled={busy} onClick={() => void work(signOut)}>{t("signOut")}</button>
      {naming && <AskName title={t("createHousehold")} action={t("create")} max={MAX_NAME} close={() => setNaming(false)}
        named={(name) => void work(() => online("POST", "/household", { name }))} />}
    </main>
  );
}
