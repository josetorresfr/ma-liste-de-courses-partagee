import { useEffect, useState } from "react";
import { listen, online, signIn, signOut, synchronise, useView } from "./engine";
import { History, Home } from "./Home";
import { HouseholdPage, Settings } from "./Household";
import { ListPage } from "./List";
import { MAX_NAME } from "./texts";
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
    return <Page title="Liste" back={() => go("/", true)}>
      <Empty title="Liste introuvable" hint={offline ? "Elle apparaîtra au retour du réseau." : "Elle a peut-être été supprimée."} />
    </Page>;
  }
  return <Home household={me.household!} />;
}

function Welcome() {
  const { state } = useView();
  return (
    <main className="centered">
      <img className="app-icon" src="/icon-192.png" alt="" />
      <h1>Ma liste de courses</h1>
      <p className="muted">{state.me ? "Votre session est terminée. Connectez-vous à nouveau : vos modifications en attente sont gardées."
        : "Les listes de votre foyer, à jour partout."}</p>
      <button type="button" className="primary" onClick={signIn}>Se connecter</button>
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
      <p>{offline ? "Le serveur ne répond pas. Vérifiez votre connexion Internet." : "Chargement de vos listes…"}</p>
      {offline && <button type="button" className="primary" onClick={() => void synchronise()}>Réessayer</button>}
    </main>
  );
  return (
    <main className="centered">
      <h1>Bienvenue {me.first_name}</h1>
      <p>Saisissez le code reçu d'un membre de votre foyer.</p>
      <form onSubmit={(e) => {
        e.preventDefault();
        if (code.trim()) void work(() => online("POST", "/household/join", { code: code.trim() }));
      }}>
        <Field label="Code d'invitation" value={code} change={setCode} max={40} />
        {error}
        <button className="primary" disabled={!code.trim() || busy}>Rejoindre le foyer</button>
      </form>
      <hr />
      <p>Vous êtes la première personne de votre foyer ?</p>
      <button type="button" className="outlined" disabled={busy} onClick={() => setNaming(true)}>Créer un foyer</button>
      <button type="button" className="text" disabled={busy} onClick={() => void work(signOut)}>Se déconnecter</button>
      {naming && <AskName title="Créer un foyer" action="Créer" max={MAX_NAME} close={() => setNaming(false)}
        named={(name) => void work(() => online("POST", "/household", { name }))} />}
    </main>
  );
}
